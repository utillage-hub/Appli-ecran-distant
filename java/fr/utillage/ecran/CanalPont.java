package fr.utillage.ecran;

import android.app.Activity;
import android.net.ConnectivityManager;
import android.net.Network;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

/**
 * Pont JavaScript du canal chiffré, exposé sous son propre nom : « NBCanal ».
 * Côté hôte (lignes « HÔTE » à recopier dans l'activité) :
 *   canal = new CanalPont(this, web, "www/canal/ordinateur.html");
 *   web.addJavascriptInterface(canal, "NBCanal");
 *   … et dans onDestroy() : canal.fermer();
 * Côté page : NBCanal.demarrer(port) → adresse ou "" · NBCanal.arreter() · NBCanal.repondre(id, json)
 *   · NBCanal.adresse() · NBCanal.erreur() · NBCanal.lireFichier(chemin, debut, taille) → {"t","b"}
 *   (code de l'appli envoyé par le canal chiffré) ; le téléphone reçoit window.canalNatif(id, chemin, corps)
 *   et window.canalReseau(true|false).
 */
public class CanalPont {
    private final Activity act;
    private final WebView web;
    private final CanalServeur serveur;
    private ConnectivityManager.NetworkCallback rappel;
    private final FluxImages flux = new FluxImages();
    private final CaptureEcran capture;

    public CanalPont(Activity act, WebView web, String page) {
        this.act = act; this.web = web;
        this.serveur = new CanalServeur(new CanalServeur.Hote() {
            @Override public Activity activite() { return CanalPont.this.act; }
            @Override public WebView vue() { return CanalPont.this.web; }
        }, page);
        this.serveur.flux(flux); this.capture = new CaptureEcran(act, flux);
        try {
            ConnectivityManager cm = (ConnectivityManager) act.getSystemService(Activity.CONNECTIVITY_SERVICE);
            rappel = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { signal(true); }
                @Override public void onLost(Network n) { signal(false); }
            };
            cm.registerDefaultNetworkCallback(rappel);
        } catch (Exception ignored) { }
    }

    private void signal(boolean up) {
        act.runOnUiThread(() -> { if (web != null) web.evaluateJavascript("window.canalReseau&&window.canalReseau(" + up + ")", null); });
    }

    public void fermer() {
        fluxArreter();
        try { serveur.stop(); } catch (Exception ignored) { }
        retirerNotification();
        try { if (recepteur != null) act.unregisterReceiver(recepteur); } catch (Exception ignored) { }
        try { if (rappel != null) ((ConnectivityManager) act.getSystemService(Activity.CONNECTIVITY_SERVICE)).unregisterNetworkCallback(rappel); } catch (Exception ignored) { }
    }

    @JavascriptInterface public String demarrer(int port) { return serveur.start(port); }
    /** Démarre sur l'adresse choisie (ou la meilleure si ip est vide), avec un chemin secret. */
    @JavascriptInterface public String demarrerSur(int port, String secret, String ip) { return serveur.start(port, secret, ip); }
    /** Adresses possibles : [{ip, nom, interface}] (Wi-Fi, partage de connexion, câble, IPv6). */
    @JavascriptInterface public String adresses() { return CanalServeur.adresses(); }
    /** Nom du Wi-Fi, ou "" si Android le cache (permission de localisation refusée). */
    @JavascriptInterface public String reseauNom() { return CanalServeur.reseauNom(act); }

    /* ---------- Notification « Ordinateur connecté » avec un bouton Déconnecter ---------- */
    private static final String CANAL_NOTIF = "canal_ordinateur", ACTION_COUPER = "fr.utillage.ecran.COUPER";
    private static final int NOTIF_ID = 47110;
    private android.content.BroadcastReceiver recepteur;
    @JavascriptInterface public void notifier(String titre, String texte) {
        act.runOnUiThread(() -> {
            try {
                android.app.NotificationManager nm = (android.app.NotificationManager) act.getSystemService(Activity.NOTIFICATION_SERVICE);
                if (android.os.Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANAL_NOTIF) == null)
                    nm.createNotificationChannel(new android.app.NotificationChannel(CANAL_NOTIF, "Ordinateur connecté", android.app.NotificationManager.IMPORTANCE_LOW));
                if (recepteur == null) {
                    recepteur = new android.content.BroadcastReceiver() { @Override public void onReceive(android.content.Context c, android.content.Intent i) { signalJs("window.canalNotification&&window.canalNotification('couper')"); } };
                    android.content.IntentFilter f = new android.content.IntentFilter(ACTION_COUPER);
                    if (android.os.Build.VERSION.SDK_INT >= 33) act.registerReceiver(recepteur, f, android.content.Context.RECEIVER_NOT_EXPORTED); else act.registerReceiver(recepteur, f);
                }
                int fl = android.app.PendingIntent.FLAG_UPDATE_CURRENT | (android.os.Build.VERSION.SDK_INT >= 23 ? android.app.PendingIntent.FLAG_IMMUTABLE : 0);
                android.app.PendingIntent couper = android.app.PendingIntent.getBroadcast(act, 1, new android.content.Intent(ACTION_COUPER).setPackage(act.getPackageName()), fl);
                android.content.Intent ouvrir = act.getPackageManager().getLaunchIntentForPackage(act.getPackageName());
                android.app.PendingIntent ouvrirPi = ouvrir == null ? null : android.app.PendingIntent.getActivity(act, 2, ouvrir, fl);
                android.app.Notification.Builder b = android.os.Build.VERSION.SDK_INT >= 26 ? new android.app.Notification.Builder(act, CANAL_NOTIF) : new android.app.Notification.Builder(act);
                b.setSmallIcon(android.R.drawable.stat_sys_upload_done).setContentTitle(titre).setContentText(texte).setOngoing(true).setOnlyAlertOnce(true)
                 .addAction(new android.app.Notification.Action.Builder(null, "Déconnecter", couper).build());
                if (ouvrirPi != null) b.setContentIntent(ouvrirPi);
                nm.notify(NOTIF_ID, b.build());
            } catch (Exception ignored) { }
        });
    }
    @JavascriptInterface public void retirerNotification() {
        act.runOnUiThread(() -> { try { ((android.app.NotificationManager) act.getSystemService(Activity.NOTIFICATION_SERVICE)).cancel(NOTIF_ID); } catch (Exception ignored) { } });
    }
    private void signalJs(String js) { act.runOnUiThread(() -> { if (web != null) web.evaluateJavascript(js, null); }); }
    @JavascriptInterface public void arreter() { serveur.stop(); }
    @JavascriptInterface public void repondre(int id, String json) { serveur.reply(id, json); }
    @JavascriptInterface public String adresse() { return CanalServeur.host(CanalServeur.wifiAddress(act)); }
    @JavascriptInterface public String erreur() { return serveur.lastError; }

    /** Un morceau d'un fichier de l'application (assets/www/…), en base64 : {"t": taille totale, "b": …}.
     *  Seulement les types d'un site (html, js, css, images, polices, json), jamais de « .. ». */
    private String dernierNom = null; private byte[] dernier = null;
    @JavascriptInterface public synchronized String lireFichier(String chemin, int debut, int taille) {
        try {
            if (chemin == null || !chemin.startsWith("www/") || chemin.contains("..") || chemin.contains("//")) return "";
            if (CanalServeur.typeDe(chemin) == null && !chemin.toLowerCase(java.util.Locale.ROOT).endsWith(".json")) return "";
            if (!chemin.equals(dernierNom)) { dernier = serveur.asset(chemin); dernierNom = chemin; }
            int t = dernier.length, d = Math.max(0, Math.min(debut, t)), n = Math.max(0, Math.min(Math.min(taille, 262144), t - d));
            String b = android.util.Base64.encodeToString(dernier, d, n, android.util.Base64.NO_WRAP);
            if (d + n >= t) { dernier = null; dernierNom = null; }
            return "{\"t\":" + t + ",\"b\":\"" + b + "\"}";
        } catch (Exception e) { dernier = null; dernierNom = null; return ""; }
    }

    /* ---------- 0.5.0 : image en direct de notre appli (voir canal/flux-telephone.js) ---------- */
    @JavascriptInterface public void fluxRegler(int epoque, String cle, String jetons) {
        try {
            org.json.JSONArray a = new org.json.JSONArray(jetons); String[] j = new String[a.length()];
            for (int i = 0; i < j.length; i++) j[i] = a.getString(i);
            byte[] k = android.util.Base64.decode(cle, android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING);
            flux.regler(epoque, k, j); java.util.Arrays.fill(k, (byte) 0);
            if (flux.ouvert()) capture.demarrer(); else capture.arreter();
        } catch (org.json.JSONException | IllegalArgumentException e) { fluxArreter(); }
    }
    @JavascriptInterface public void fluxArreter() { flux.fermer(); capture.arreter(); }
    @JavascriptInterface public String fluxMesures() { return flux.mesures(); }

    /** Ancien fonctionnement : servir aussi le code de l'appli en clair (GET /www/…). */
    public void servirFichiersEnClair(boolean oui) { serveur.servirFichiers(oui); }
}
