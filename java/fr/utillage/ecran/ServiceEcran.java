package fr.utillage.ecran;

import android.annotation.TargetApi;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.TextView;

import java.nio.ByteBuffer;

/**
 * Tout le téléphone : autres applis, notifications et messages compris. Android demande l'accord à chaque fois.
 *
 * Service de premier plan « mediaProjection », obligatoire depuis Android 10, et démarré AVANT de prendre la projection.
 * Tant que l'écran est montré : une notification avec « Arrêter », et un bouton « Arrêter » posé par-dessus les
 * autres applis. Sans ce bouton (autorisation refusée), le mode ne démarre pas : c'est une règle de sécurité du module.
 */
public class ServiceEcran extends Service {
    interface Suivi { void ouvert(); void fini(String raison, boolean parUtilisateur); }

    private static final String CANAL = "ecran_entier", ARRETER = "fr.utillage.ecran.ARRETER_ENTIER";
    private static final int NOTIF = 47111;
    private static volatile ServiceEcran courant;
    private static volatile Suivi suivi;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private MediaProjection.Callback rappel;
    private VirtualDisplay affichage;
    private ImageReader lecteur;
    private int largeur, hauteur;
    private Bitmap brut;            // la dernière image, avec les octets de bourrage en bout de ligne
    private boolean uneImage;
    private TextView bouton;
    private boolean fini;

    /** Le service en cours de projection, ou null. */
    static ServiceEcran courant() { ServiceEcran s = courant; return s != null && s.affichage != null ? s : null; }

    static void lancer(Context c, int resultat, Intent accord, Suivi s) {
        suivi = s;
        Intent i = new Intent(c, ServiceEcran.class).putExtra("resultat", resultat).putExtra("accord", accord);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    static void arreter() {
        final ServiceEcran s = courant;
        if (s != null) s.ui.post(new Runnable() { public void run() { s.finir("", false); } });
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int drapeaux, int id) {
        if (i != null && ARRETER.equals(i.getAction())) { finir("Arrêté depuis la notification.", true); return START_NOT_STICKY; }
        courant = this;
        try {
            premierPlan();
            if (i == null || projection != null) return START_NOT_STICKY;
            Intent accord = i.getParcelableExtra("accord");
            MediaProjectionManager m = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            projection = m.getMediaProjection(i.getIntExtra("resultat", 0), accord);
            if (projection == null) throw new IllegalStateException("accord refusé");
            // Android ou l'utilisateur (pastille de la barre d'état, verrouillage) peut tout arrêter
            rappel = new MediaProjection.Callback() { @Override public void onStop() { finir("Android a arrêté l'écran complet.", false); } };
            projection.registerCallback(rappel, ui);
            poserBouton();
            Point t = taille(); ouvrir(t.x, t.y, 960);
            Suivi s = suivi; if (s != null) s.ouvert();
        } catch (Exception e) {
            finir("Android a refusé l'écran complet : " + e.getClass().getSimpleName(), false);
        }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() { finir("Android a fermé l'écran complet.", false); super.onDestroy(); }

    /** Coupe tout, une seule fois. Toujours sur le fil principal. */
    private void finir(String raison, boolean parUtilisateur) {
        if (fini) return;
        fini = true;
        synchronized (this) {
            if (affichage != null) affichage.release();
            affichage = null;
            if (lecteur != null) lecteur.close();
            lecteur = null;
            if (brut != null) { brut.eraseColor(0); brut.recycle(); }
            brut = null; uneImage = false;
        }
        if (projection != null) {
            try { projection.unregisterCallback(rappel); projection.stop(); } catch (RuntimeException e) { /* déjà arrêtée */ }
        }
        projection = null;
        if (bouton != null) try { fenetres().removeViewImmediate(bouton); } catch (RuntimeException e) { /* déjà retiré */ }
        bouton = null;
        if (courant == this) courant = null;
        Suivi s = suivi; suivi = null;
        if (s != null) s.fini(raison, parUtilisateur);
        stopForeground(true);
        stopSelf();
    }

    // ---------- l'image ----------

    /** Taille réelle de l'écran, barres comprises, dans le sens où il est tenu. */
    Point taille() {
        DisplayMetrics d = new DisplayMetrics();
        ((DisplayManager) getSystemService(DISPLAY_SERVICE)).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(d);
        return new Point(d.widthPixels, d.heightPixels);
    }

    private static int pair(double v) { return Math.max(2, (int) Math.round(v)) & ~1; }

    private void ouvrir(int W, int H, int cote) {
        double k = Math.min(1, cote / (double) Math.max(W, H));
        int w = pair(W * k), h = pair(H * k), dpi = getResources().getDisplayMetrics().densityDpi;
        ImageReader l = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
        // Android 14 : un seul affichage par accord. Quand la taille change, on le garde et on change sa surface.
        if (affichage == null) affichage = projection.createVirtualDisplay("ecran-distant", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, l.getSurface(), null, ui);
        else { affichage.resize(w, h, dpi); affichage.setSurface(l.getSurface()); }
        ImageReader ancien = lecteur; lecteur = l; largeur = w; hauteur = h; uneImage = false;
        if (ancien != null) ancien.close();
    }

    /** Recopie la dernière image de l'écran dans b. Faux tant qu'aucune n'est arrivée à cette taille. */
    synchronized boolean photographier(Bitmap b) {
        if (affichage == null) return false;
        if (b.getWidth() != largeur || b.getHeight() != hauteur) { ouvrir(b.getWidth(), b.getHeight(), Math.max(b.getWidth(), b.getHeight())); return false; }
        Image i = null;
        try {
            i = lecteur.acquireLatestImage();   // null : l'écran n'a pas bougé
            if (i != null) {
                Image.Plane p = i.getPlanes()[0]; int large = p.getRowStride() / p.getPixelStride();
                if (brut == null || brut.getWidth() != large || brut.getHeight() != hauteur) {
                    if (brut != null) brut.recycle();
                    brut = Bitmap.createBitmap(large, hauteur, Bitmap.Config.ARGB_8888);
                }
                ByteBuffer o = p.getBuffer(); o.rewind();
                if (o.remaining() < brut.getByteCount()) {   // certains téléphones ne remplissent pas la dernière ligne
                    ByteBuffer z = ByteBuffer.allocate(brut.getByteCount()); z.put(o); z.rewind(); o = z;
                }
                brut.copyPixelsFromBuffer(o); uneImage = true;
            }
        } catch (IllegalStateException e) { return false; } finally { if (i != null) i.close(); }
        if (!uneImage) return false;
        Canvas c = new Canvas(b); Rect r = new Rect(0, 0, largeur, hauteur); c.drawBitmap(brut, r, r, null);
        return true;
    }

    // ---------- prévenir et couper ----------

    static boolean boutonPermis(Context c) { return Build.VERSION.SDK_INT < 23 || android.provider.Settings.canDrawOverlays(c); }

    private WindowManager fenetres() { return (WindowManager) getSystemService(WINDOW_SERVICE); }

    /** Le bouton « Arrêter », visible partout. Il se déplace au doigt ; un toucher coupe tout, sans confirmation. */
    private void poserBouton() {
        if (!boutonPermis(this)) throw new SecurityException("bouton Arrêter interdit");
        final float d = getResources().getDisplayMetrics().density;
        final TextView v = new TextView(this);
        v.setText("■  Arrêter"); v.setTextColor(0xFFFFFFFF); v.setTextSize(15); v.setGravity(Gravity.CENTER);
        v.setMinHeight((int) (48 * d)); v.setPadding((int) (18 * d), 0, (int) (18 * d), 0);
        v.setContentDescription("Arrêter de montrer le téléphone");
        GradientDrawable f = new GradientDrawable(); f.setColor(0xFFCF0F3C); f.setCornerRadius(24 * d); f.setStroke((int) (2 * d), 0xFFFFFFFF); v.setBackground(f);
        final WindowManager.LayoutParams p = new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : ancienType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        Point t = taille(); p.x = t.x - (int) (140 * d); p.y = (int) (t.y * .62);
        final int seuil = ViewConfiguration.get(this).getScaledTouchSlop();
        v.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { finir("Arrêté depuis le bouton.", true); } });
        v.setOnTouchListener(new View.OnTouchListener() {
            float x0, y0; int px, py; boolean glisse;
            @Override public boolean onTouch(View x, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: x0 = e.getRawX(); y0 = e.getRawY(); px = p.x; py = p.y; glisse = false; return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!glisse && Math.hypot(e.getRawX() - x0, e.getRawY() - y0) < seuil) return true;
                        glisse = true; Point t = taille();
                        p.x = Math.max(0, Math.min(t.x - x.getWidth(), px + (int) (e.getRawX() - x0))); p.y = Math.max(0, Math.min(t.y - x.getHeight(), py + (int) (e.getRawY() - y0)));
                        try { fenetres().updateViewLayout(x, p); } catch (RuntimeException r) { /* déjà retiré */ }
                        return true;
                    case MotionEvent.ACTION_UP: if (!glisse) x.performClick(); return true;
                    default: return true;
                }
            }
        });
        fenetres().addView(v, p); bouton = v;
    }

    @SuppressWarnings("deprecation") private static int ancienType() { return WindowManager.LayoutParams.TYPE_PHONE; }

    /** L'écran a tourné : le bouton reste dans l'image. */
    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (bouton == null) return;
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) bouton.getLayoutParams(); Point t = taille();
        p.x = Math.max(0, Math.min(t.x - bouton.getWidth(), p.x)); p.y = Math.max(0, Math.min(t.y - bouton.getHeight(), p.y));
        try { fenetres().updateViewLayout(bouton, p); } catch (RuntimeException e) { /* déjà retiré */ }
    }

    private void premierPlan() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANAL) == null)
            nm.createNotificationChannel(new NotificationChannel(CANAL, "Écran complet montré", NotificationManager.IMPORTANCE_LOW));
        int fl = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        Intent retour = getPackageManager().getLaunchIntentForPackage(getPackageName());
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CANAL) : new Notification.Builder(this);
        b.setContentTitle("Tout ton écran est visible sur l'ordinateur").setContentText("Notifications et messages compris.").setOngoing(true).setShowWhen(false)
         .addAction(new Notification.Action.Builder(null, "Arrêter", PendingIntent.getService(this, 3, new Intent(this, ServiceEcran.class).setAction(ARRETER), fl)).build());
        if (retour != null) b.setContentIntent(PendingIntent.getActivity(this, 4, retour, fl));
        poserIcone(b);
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION); else startForeground(NOTIF, b.build());
    }

    static void poserIcone(Notification.Builder b) { if (Build.VERSION.SDK_INT >= 23) icone(b); else b.setSmallIcon(android.R.drawable.ic_menu_view); }

    /** Un téléphone et un écran, dessinés ici : le module n'a pas de ressources à faire recopier. Icône fixe, jamais animée. */
    @TargetApi(23) private static void icone(Notification.Builder n) {
        Bitmap b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888); Canvas c = new Canvas(b); Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(8); p.setStrokeJoin(Paint.Join.ROUND); p.setStrokeCap(Paint.Cap.ROUND);
        c.drawRoundRect(new android.graphics.RectF(8, 16, 88, 66), 6, 6, p); c.drawLine(30, 82, 66, 82, p); c.drawLine(48, 66, 48, 82, p);
        c.drawRoundRect(new android.graphics.RectF(40, 28, 56, 54), 3, 3, p);
        n.setSmallIcon(Icon.createWithBitmap(b));
    }
}
