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
 *   · NBCanal.adresse() · NBCanal.erreur() ; le téléphone reçoit window.canalNatif(id, chemin, corps)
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
}
