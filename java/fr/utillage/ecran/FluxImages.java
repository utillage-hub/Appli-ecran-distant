package fr.utillage.ecran;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * L'image en direct, côté téléphone, sans rien d'Android : essayable sur un ordinateur.
 *
 * Une image est encodée et chiffrée UNE seule fois, avec une clé de flux partagée par les ordinateurs
 * connectés ; chacun reçoit cette clé par son propre canal chiffré (opération « _flux »). La clé change
 * dès qu'un ordinateur part : il ne peut plus rien lire ensuite.
 *
 * On ne garde que la dernière image. Chaque ordinateur demande « la suivante » : un réseau lent en
 * saute, il ne prend jamais de retard. Et le téléphone ne capture que si quelqu'un attend.
 *
 * Paquet : « EI1 » et un octet d'état · époque (4) · numéro (8) · boîte (contrôle de 16 octets, puis
 * largeur (2), hauteur (2), temps en ms (4), JPEG). Nonce : « ecran-flux-1 » · époque · numéro.
 */
public final class FluxImages {
    public static final int ETAT_IMAGE = 0, ETAT_PAUSE = 1;
    private static final int TETE = 16, CHAPEAU = 8;
    private byte[] cle;
    private int epoque;
    private long numero;
    private byte[] paquet;
    private final Set<String> jetons = new HashSet<>();
    private int attendent;
    private boolean ouvert;
    private final long debut = System.nanoTime();

    // mesures, lues par l'écran du téléphone et par l'ordinateur
    private long mCapture, mEncode, mChiffre, mOctets, mImages, mDepuis = System.nanoTime();

    /** Nouvelle clé et ordinateurs autorisés. Appelé à chaque arrivée, à chaque départ et toutes les 5 minutes. */
    public synchronized void regler(int nouvelleEpoque, byte[] nouvelleCle, String[] autorises) {
        if (cle != null) Arrays.fill(cle, (byte) 0);
        cle = nouvelleCle != null && nouvelleCle.length == 32 ? nouvelleCle.clone() : null;
        epoque = nouvelleEpoque;
        paquet = null;   // l'image chiffrée avec l'ancienne clé ne sert plus
        jetons.clear();
        if (cle != null && autorises != null) for (String j : autorises) if (j != null && j.matches("[A-Za-z0-9_-]{22}")) jetons.add(j);
        ouvert = cle != null && !jetons.isEmpty();
        notifyAll();
    }

    public synchronized void fermer() { regler(epoque, null, null); }
    public synchronized boolean autorise(String jeton) { return ouvert && jetons.contains(jeton); }
    public synchronized boolean ouvert() { return ouvert; }
    public synchronized int spectateurs() { return jetons.size(); }

    /** Côté capture : attend qu'un ordinateur demande une image. Rend false si rien n'est demandé dans le délai. */
    public synchronized boolean attendreDemande(long ms) throws InterruptedException {
        long fin = System.nanoTime() + ms * 1000000L;
        while (!(ouvert && attendent > 0)) {
            long r = (fin - System.nanoTime()) / 1000000L;
            if (r <= 0) return false;
            wait(r);
        }
        return true;
    }

    /** Aucune image chiffrée avec la clé actuelle : il en faut une, même si l'écran n'a pas bougé. */
    public synchronized boolean vide() { return paquet == null; }

    /** Publie une image (ou un état sans image). */
    public void publier(byte[] jpeg, int n, int largeur, int hauteur, int etat, long nsCapture, long nsEncode) {
        byte[] k; int e; long no;
        synchronized (this) { if (!ouvert) return; k = cle.clone(); e = epoque; no = ++numero; }
        long t0 = System.nanoTime();
        byte[] clair = new byte[CHAPEAU + n];
        entier(clair, 0, 2, largeur); entier(clair, 2, 2, hauteur); entier(clair, 4, 4, (t0 - debut) / 1000000L);
        if (n > 0) System.arraycopy(jpeg, 0, clair, CHAPEAU, n);
        byte[] p = new byte[TETE + 16 + clair.length];
        p[0] = 'E'; p[1] = 'I'; p[2] = '1'; p[3] = (byte) etat; entier(p, 4, 4, e); entier(p, 8, 8, no);
        Boite.fermer(clair, clair.length, nonce(e, no), k, p, TETE);
        Arrays.fill(k, (byte) 0); Arrays.fill(clair, (byte) 0);
        synchronized (this) {
            if (!ouvert || e != epoque) return;   // la clé a changé entre-temps
            paquet = p; mCapture += nsCapture; mEncode += nsEncode; mChiffre += System.nanoTime() - t0; mOctets += p.length; mImages++;
            notifyAll();
        }
    }

    /** Côté serveur : la première image de numéro supérieur à « apres », ou null passé le délai. */
    public synchronized byte[] suivante(String jeton, long apres, long ms) throws InterruptedException {
        long fin = System.nanoTime() + ms * 1000000L;
        attendent++; notifyAll();
        try {
            while (autorise(jeton) && (paquet == null || numero <= apres)) {
                long r = (fin - System.nanoTime()) / 1000000L;
                if (r <= 0) return null;
                wait(r);
            }
            return autorise(jeton) ? paquet : null;
        } finally { attendent--; }
    }

    /** Moyennes depuis le dernier appel : {"ips","capture","encode","chiffre","ko","images"}. */
    public synchronized String mesures() {
        double s = Math.max(.001, (System.nanoTime() - mDepuis) / 1e9); long n = Math.max(1, mImages);
        String r = String.format(java.util.Locale.ROOT, "{\"ips\":%.1f,\"capture\":%.1f,\"encode\":%.1f,\"chiffre\":%.1f,\"ko\":%d,\"images\":%d}", mImages / s, mCapture / 1e6 / n, mEncode / 1e6 / n, mChiffre / 1e6 / n, mOctets / n / 1000, mImages);
        mCapture = mEncode = mChiffre = mOctets = mImages = 0; mDepuis = System.nanoTime();
        return r;
    }

    private static final byte[] MARQUE = {'e', 'c', 'r', 'a', 'n', '-', 'f', 'l', 'u', 'x', '-', '1'};
    static byte[] nonce(int epoque, long numero) { byte[] n = new byte[24]; System.arraycopy(MARQUE, 0, n, 0, 12); entier(n, 12, 4, epoque); entier(n, 16, 8, numero); return n; }
    private static void entier(byte[] b, int d, int n, long v) { for (int i = n - 1; i >= 0; i--) { b[d + i] = (byte) v; v >>>= 8; } }
}
