package fr.utillage.ecran;

import com.sun.net.httpserver.HttpServer;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.Executors;

/** Essais hors Android : vecteurs de chiffrement, et un faux téléphone qui dessine un compteur à l'écran. */
public final class EssaiFlux {
    static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format("%02x", x)); return s.toString(); }

    public static void main(String[] a) throws Exception {
        if (a[0].equals("vecteurs")) {
            for (int n : new int[]{0, 1, 15, 16, 17, 31, 32, 33, 63, 64, 65, 95, 96, 97, 1000, 4096, 70001}) {
                byte[] m = new byte[n], k = new byte[32], o = new byte[n + 16]; for (int i = 0; i < n; i++) m[i] = (byte) (i * 31 + n); for (int i = 0; i < 32; i++) k[i] = (byte) (i * 7 + n * 13 + 200);
                Boite.fermer(m, n, FluxImages.nonce(n * 65537, 4294967296L * 3 + n), k, o, 0);
                System.out.println(n + " " + hex(k) + " " + hex(FluxImages.nonce(n * 65537, 4294967296L * 3 + n)) + " " + hex(o));
            }
            // bloc fait de 0xff : fait passer Poly1305 par toutes ses retenues
            byte[] m = new byte[160], k = new byte[32], o = new byte[176]; java.util.Arrays.fill(m, (byte) 255); java.util.Arrays.fill(k, (byte) 255); Boite.fermer(m, 160, new byte[24], k, o, 0); System.out.println("ff " + hex(k) + " " + hex(new byte[24]) + " " + hex(o));
            byte[] g = new byte[120000], s = new byte[120016]; long t = 0; for (int i = 0; i < 400; i++) { if (i == 100) t = System.nanoTime(); Boite.fermer(g, g.length, new byte[24], k, s, 0); } System.err.printf("120 Ko chiffrés en %.2f ms%n", (System.nanoTime() - t) / 300 / 1e6);
            return;
        }
        final FluxImages flux = new FluxImages(); final int L = 720, H = 1480; final boolean[] bouge = {true}, pause = {false};
        Thread t = new Thread(() -> {
            BufferedImage im = new BufferedImage(L, H, BufferedImage.TYPE_INT_RGB); int i = 0;
            try { while (true) {
                if (!flux.attendreDemande(1000)) continue;
                if (pause[0]) { flux.publier(null, 0, 0, 0, FluxImages.ETAT_PAUSE, 0, 0); Thread.sleep(250); continue; }
                if (!bouge[0] && !flux.vide()) { Thread.sleep(50); continue; }
                i++; long t0 = System.nanoTime(); Graphics2D g = im.createGraphics(); g.setColor(new Color(241, 239, 238)); g.fillRect(0, 0, L, H); g.setColor(new Color(217, 66, 58)); g.fillRect(0, 0, L, 130); g.setColor(Color.WHITE); g.setFont(new Font("SansSerif", Font.BOLD, 46)); g.drawString("Écran d'essai", 30, 85);
                for (int c = 0; c < 8; c++) { g.setColor(Color.WHITE); g.fillRoundRect(24, 160 + c * 160 - (i * 6) % 160, L - 48, 140, 24, 24); g.setColor(new Color(43, 39, 38)); g.setFont(new Font("SansSerif", Font.PLAIN, 34)); g.drawString("Ligne " + (c + (i * 6) / 160) + " : valeur inventée", 60, 245 + c * 160 - (i * 6) % 160); }
                g.setColor(Color.BLACK); for (int b = 0; b < 16; b++) if ((i >> b & 1) == 1) g.fillRect(10 + b * 44, H - 60, 44, 50);   // numéro de l'image, lisible par l'essai
                g.dispose(); long t1 = System.nanoTime(); ByteArrayOutputStream o = new ByteArrayOutputStream(); javax.imageio.ImageIO.write(im, "jpg", o); byte[] j = o.toByteArray(); flux.publier(j, j.length, L, H, FluxImages.ETAT_IMAGE, t1 - t0, System.nanoTime() - t1); Thread.sleep(20);
            } } catch (Exception e) { e.printStackTrace(); }
        }); t.setDaemon(true); t.start();
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", Integer.parseInt(a[1])), 0); s.setExecutor(Executors.newCachedThreadPool());
        s.createContext("/", x -> {
            String p = x.getRequestURI().getPath(); byte[] r = new byte[0]; int code = 200;
            try {
                if (p.startsWith("/flux/")) { String[] q = p.split("/"); if (!flux.autorise(q[2])) code = 404; else { r = flux.suivante(q[2], Long.parseLong(q[3]), 3000); if (r == null) { r = new byte[0]; code = flux.autorise(q[2]) ? 204 : 404; } } }
                else if (p.equals("/regler")) { String[] q = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).split(" "); if (q.length < 3) flux.fermer(); else flux.regler(Integer.parseInt(q[0]), Base64.getUrlDecoder().decode(q[1]), q[2].split(",")); }
                else if (p.equals("/mesures")) r = flux.mesures().getBytes(StandardCharsets.UTF_8);
                else if (p.equals("/bouge")) bouge[0] = x.getRequestURI().getQuery().equals("1"); else if (p.equals("/pause")) pause[0] = x.getRequestURI().getQuery().equals("1"); else code = 404;
            } catch (Exception e) { code = 500; }
            x.sendResponseHeaders(code, code == 204 ? -1 : r.length == 0 ? -1 : r.length); if (r.length > 0 && code != 204) x.getResponseBody().write(r); x.close();
        });
        s.start(); System.out.println("pret");
    }
}
