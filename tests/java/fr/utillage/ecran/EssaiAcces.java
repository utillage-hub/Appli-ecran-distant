package fr.utillage.ecran;

/** Lance le vrai CanalServeur hors Android, pour tests/acces.sh. Arguments : port, adresse voulue ("" = automatique). */
public class EssaiAcces {
    public static void main(String[] a) throws Exception {
        CanalServeur s = new CanalServeur(new CanalServeur.Hote() {
            @Override public android.app.Activity activite() { return null; }
            @Override public android.webkit.WebView vue() { return null; }
        }, "page.html");
        String ip = s.start(Integer.parseInt(a[0]), "essai", a.length > 1 ? a[1] : "");
        System.out.println(ip.length() == 0 ? "ERREUR " + s.lastError : ip);
        System.out.flush();
        Thread.sleep(600000);
    }
}
