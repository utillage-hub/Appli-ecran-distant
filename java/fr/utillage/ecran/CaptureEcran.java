package fr.utillage.ecran;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.PixelCopy;
import android.view.View;
import android.view.WindowManager;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Mode application : photographie la fenêtre de notre propre appli, sans aucune permission.
 * Les notifications, les autres applis et le clavier d'Android ne sont jamais dans l'image.
 *
 * Android 8 et plus : PixelCopy, la copie se fait par la puce graphique. Android 7 : la vue se redessine
 * dans une image, plus lentement et sans les vues 3D.
 *
 * Tout le téléphone (0.6.0) : quand ServiceEcran projette, c'est son image qui part, même si notre appli n'est plus à l'écran.
 *
 * Taille et cadence suivent ce que le téléphone arrive à faire. Écran immobile : une image fine, puis plus rien.
 */
final class CaptureEcran implements Application.ActivityLifecycleCallbacks {
    private static final int[] COTES = {640, 800, 960, 1280, 1600};
    private final Activity act;
    private final FluxImages flux;
    private Thread fil;
    private volatile boolean actif, visible = true;
    private int cran = 3;
    private Handler copie;
    private HandlerThread filCopie;

    CaptureEcran(Activity act, FluxImages flux) { this.act = act; this.flux = flux; }

    synchronized void demarrer() {
        if (actif) return;
        actif = true; visible = true;
        act.getApplication().registerActivityLifecycleCallbacks(this);
        filCopie = new HandlerThread("ecran-copie"); filCopie.start(); copie = new Handler(filCopie.getLooper());
        fil = new Thread(new Runnable() { public void run() { boucle(); } }, "ecran-capture");
        fil.setPriority(Thread.NORM_PRIORITY - 1);   // l'appli passe avant son image
        fil.start();
        allume(true);
    }

    synchronized void arreter() {
        if (!actif) return;
        actif = false;
        act.getApplication().unregisterActivityLifecycleCallbacks(this);
        if (fil != null) fil.interrupt();
        if (filCopie != null) filCopie.quit();
        fil = null; filCopie = null; copie = null;
        allume(false);
    }

    private void allume(final boolean oui) {
        act.runOnUiThread(new Runnable() { public void run() {
            if (oui) act.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else act.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } });
    }

    private void boucle() {
        Bitmap avant = null, b = null;
        ByteArrayOutputStream o = new ByteArrayOutputStream(200000);
        long dernier = 0, immobile = 0; boolean fine = false, pauseDite = false; double moyenne = 0; int suite = 0;
        try {
            while (actif) {
                if (!flux.attendreDemande(1000)) continue;
                ServiceEcran entier = Build.VERSION.SDK_INT >= 21 ? ServiceEcran.courant() : null;
                if (!visible && entier == null) {
                    if (!pauseDite || flux.vide()) { flux.publier(null, 0, 0, 0, FluxImages.ETAT_PAUSE, 0, 0); pauseDite = true; }
                    Thread.sleep(250); continue;
                }
                if (pauseDite) { pauseDite = false; fine = false; avant = null; }
                long attente = 50 - (System.nanoTime() - dernier) / 1000000L;   // 20 images par seconde au plus
                if (attente > 0) Thread.sleep(attente);
                dernier = System.nanoTime();
                View v = act.getWindow().getDecorView(); int W, H;
                if (entier != null) { android.graphics.Point t = entier.taille(); W = t.x; H = t.y; } else { W = v.getWidth(); H = v.getHeight(); }
                if (W <= 0 || H <= 0) { Thread.sleep(200); continue; }
                double k = Math.min(1, COTES[cran] / (double) Math.max(W, H)); int w = Math.max(2, (int) Math.round(W * k)) & ~1, h = Math.max(2, (int) Math.round(H * k)) & ~1;
                if (b == null || b.getWidth() != w || b.getHeight() != h) { b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); }
                long t0 = System.nanoTime();
                if (!(entier != null ? entier.photographier(b) : photographier(v, b, W, H))) { Thread.sleep(entier != null ? 40 : 200); continue; }
                long t1 = System.nanoTime();
                boolean pareil = avant != null && avant.getWidth() == w && avant.getHeight() == h && avant.sameAs(b);
                if (pareil && !flux.vide()) {
                    if (immobile == 0) immobile = t1;
                    if (fine || t1 - immobile < 400000000L) { Thread.sleep(fine ? 60 : 30); continue; }
                    fine = true;   // l'écran s'est arrêté : une image fine, bien lisible
                } else if (!pareil) { immobile = 0; fine = false; }
                o.reset(); b.compress(Bitmap.CompressFormat.JPEG, fine ? 90 : 68, o);
                long t2 = System.nanoTime();
                flux.publier(o.toByteArray(), o.size(), w, h, FluxImages.ETAT_IMAGE, t1 - t0, t2 - t1);
                Bitmap z = avant; avant = b; b = z;
                if (!fine) {   // taille : on réduit si une image demande plus de 110 ms, on agrandit sous 35 ms
                    double ms = (System.nanoTime() - t0) / 1e6; moyenne = suite == 0 ? ms : moyenne * .85 + ms * .15; suite++;
                    if (suite > 8 && moyenne > 110 && cran > 0) { cran--; suite = 0; } else if (suite > 60 && moyenne < 35 && cran < COTES.length - 1) { cran++; suite = 0; }
                }
            }
        } catch (InterruptedException e) { /* arrêt demandé */ }
    }

    private boolean photographier(final View v, final Bitmap b, final int W, final int H) throws InterruptedException {
        if (Build.VERSION.SDK_INT >= 26) return parPuceGraphique(b, W, H);
        final boolean[] ok = {false}; final CountDownLatch l = new CountDownLatch(1);
        act.runOnUiThread(new Runnable() { public void run() {
            try { Canvas c = new Canvas(b); c.scale(b.getWidth() / (float) W, b.getHeight() / (float) H); v.draw(c); ok[0] = true; } catch (RuntimeException e) { /* image suivante */ } finally { l.countDown(); }
        } });
        return l.await(2, TimeUnit.SECONDS) && ok[0];
    }

    @TargetApi(26)
    private boolean parPuceGraphique(Bitmap b, int W, int H) throws InterruptedException {
        Handler h = copie; if (h == null) return false;
        final int[] r = {-1}; final CountDownLatch l = new CountDownLatch(1);
        try {
            PixelCopy.request(act.getWindow(), new Rect(0, 0, W, H), b, new PixelCopy.OnPixelCopyFinishedListener() { public void onPixelCopyFinished(int res) { r[0] = res; l.countDown(); } }, h);
        } catch (IllegalArgumentException e) { return false; }   // fenêtre pas encore dessinée
        return l.await(1, TimeUnit.SECONDS) && r[0] == PixelCopy.SUCCESS;
    }

    @Override public void onActivityStarted(Activity a) { if (a == act) visible = true; }
    @Override public void onActivityStopped(Activity a) { if (a == act) visible = false; }
    @Override public void onActivityDestroyed(Activity a) { if (a == act) arreter(); }
    @Override public void onActivityCreated(Activity a, Bundle s) { }
    @Override public void onActivityResumed(Activity a) { }
    @Override public void onActivityPaused(Activity a) { }
    @Override public void onActivitySaveInstanceState(Activity a, Bundle s) { }
}
