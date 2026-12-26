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
 *   … et dans onActivityResult() : if (canal.resultat(demande, resultat, donnees)) return;   (écran complet, 0.6.0)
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
                ServiceEcran.poserIcone(b);
                b.setContentTitle(titre).setContentText(texte).setOngoing(true).setOnlyAlertOnce(true)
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
    @JavascriptInterface public void fluxArreter() { flux.fermer(); capture.arreter(); ServiceEcran.arreter(); }   // plus personne ne regarde : l'écran complet s'arrête aussi
    @JavascriptInterface public String fluxMesures() { return flux.mesures(); }

    /* ---------- 0.6.0 : tout le téléphone (voir ServiceEcran) ---------- */
    private static final int DEMANDE_ENTIER = 47112, DEMANDE_BOUTON = 47113;
    /** Vrai si l'hôte a déclaré ServiceEcran dans son manifeste. */
    @JavascriptInterface public boolean entierPossible() {
        try { act.getPackageManager().getServiceInfo(new android.content.ComponentName(act, ServiceEcran.class), 0); return true; } catch (android.content.pm.PackageManager.NameNotFoundException e) { return false; }
    }
    /** Vrai si le bouton « Arrêter » peut s'afficher par-dessus les autres applis. Sans lui, pas d'écran complet. */
    @JavascriptInterface public boolean entierBouton() { return ServiceEcran.boutonPermis(act); }
    /** Ouvre le réglage d'Android « Afficher par-dessus les autres applis » ; au retour : canalEntier("bouton" ou "sansbouton"). */
    @JavascriptInterface public void entierReglage() {
        act.runOnUiThread(() -> {
            try { act.startActivityForResult(new android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + act.getPackageName())), DEMANDE_BOUTON); }
            catch (android.content.ActivityNotFoundException e) { entierDit("refus", "Ce téléphone n'a pas ce réglage."); }
        });
    }
    /** Demande l'accord d'Android. Seulement si un ordinateur confirmé regarde. Réponse : canalEntier("ouvert" | "refus" | "fini", raison). */
    @JavascriptInterface public void entierDemander() {
        act.runOnUiThread(() -> {
            if (!flux.ouvert()) { entierDit("refus", "Aucun ordinateur ne regarde."); return; }
            if (!ServiceEcran.boutonPermis(act)) { entierDit("sansbouton", ""); return; }
            try {
                android.media.projection.MediaProjectionManager m = (android.media.projection.MediaProjectionManager) act.getSystemService(Activity.MEDIA_PROJECTION_SERVICE);
                // Android 14 propose sinon « une seule appli » en premier : on demande bien l'écran entier
                android.content.Intent i = android.os.Build.VERSION.SDK_INT >= 34 ? m.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay()) : m.createScreenCaptureIntent();
                act.startActivityForResult(i, DEMANDE_ENTIER);
            } catch (RuntimeException e) { entierDit("refus", "Ce téléphone ne sait pas montrer tout son écran."); }
        });
    }
    @JavascriptInterface public void entierArreter() { ServiceEcran.arreter(); }
    private void entierDit(String etat, String raison) { signalJs("window.canalEntier&&window.canalEntier(" + org.json.JSONObject.quote(etat) + "," + org.json.JSONObject.quote(raison) + ")"); }

    /** À appeler depuis onActivityResult de l'hôte. Vrai si la réponse était pour nous. */
    public boolean resultat(int demande, int resultat, android.content.Intent accord) {
        if (demande == DEMANDE_BOUTON) { entierDit(ServiceEcran.boutonPermis(act) ? "bouton" : "sansbouton", ""); return true; }
        if (demande != DEMANDE_ENTIER) return false;
        if (resultat != Activity.RESULT_OK || accord == null) { entierDit("refus", ""); return true; }
        if (!flux.ouvert()) { entierDit("refus", "L'ordinateur est parti."); return true; }
        try {
            ServiceEcran.lancer(act, resultat, accord, new ServiceEcran.Suivi() {
                @Override public void ouvert() { entierDit("ouvert", ""); }
                @Override public void fini(String raison, boolean parUtilisateur) {
                    if (parUtilisateur) { flux.fermer(); capture.arreter(); }   // coupure franche, sans attendre la page
                    entierDit(parUtilisateur ? "coupe" : "fini", raison);
                }
            });
        } catch (RuntimeException e) { entierDit("refus", "Android a refusé : " + e.getClass().getSimpleName()); }
        return true;
    }

    /** Ancien fonctionnement : servir aussi le code de l'appli en clair (GET /www/…). */
    public void servirFichiersEnClair(boolean oui) { serveur.servirFichiers(oui); }
}
