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

    public CanalPont(Activity act, WebView web, String page) {
        this.act = act; this.web = web;
        this.serveur = new CanalServeur(new CanalServeur.Hote() {
            @Override public Activity activite() { return CanalPont.this.act; }
            @Override public WebView vue() { return CanalPont.this.web; }
        }, page);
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
        try { serveur.stop(); } catch (Exception ignored) { }
        try { if (rappel != null) ((ConnectivityManager) act.getSystemService(Activity.CONNECTIVITY_SERVICE)).unregisterNetworkCallback(rappel); } catch (Exception ignored) { }
    }

    @JavascriptInterface public String demarrer(int port) { return serveur.start(port); }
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

    /** Ancien fonctionnement : servir aussi le code de l'appli en clair (GET /www/…). */
    public void servirFichiersEnClair(boolean oui) { serveur.servirFichiers(oui); }
}
