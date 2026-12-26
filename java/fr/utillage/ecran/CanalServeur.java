package fr.utillage.ecran;

import android.content.res.AssetManager;
import android.webkit.WebView;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Canal chiffré (Appli-ecran-distant) : petit serveur HTTP sur l'adresse Wi-Fi du téléphone.
 * - n'écoute que sur l'adresse du réseau local (pas sur toutes les interfaces) ;
 * - n'accepte que des voisins directs, sur un des réseaux locaux du téléphone (Wi-Fi, partage de connexion…) ;
 * - GET / : la page d'appairage de l'ordinateur (seule chose envoyée en clair) ;
 * - POST /api/hello|poll|rpc : transmis tel quel à window.canalNatif dans l'appli,
 *   qui fait tout le travail de sécurité (appairage, chiffrement de bout en bout).
 * Depuis la 0.2.0, le code de l'application passe lui aussi par le canal chiffré (opération
 * _fichier, lue par CanalPont.lireFichier) : GET /www/… n'est plus servi, sauf servirFichiers(true).
 */
public class CanalServeur {
    /** Ce que l'hôte fournit : l'activité, la WebView, et la page à servir à l'ordinateur. */
    public interface Hote { android.app.Activity activite(); WebView vue(); }
    private final Hote hote;
    private final String page;
    private ServerSocket server;
    private Thread loop;
    private ExecutorService pool;
    private volatile boolean running;
    private InetAddress addr;
    private final AtomicInteger ids = new AtomicInteger(1);
    private final Map<Integer, String[]> replies = new ConcurrentHashMap<>();
    private final Map<Integer, CountDownLatch> latches = new ConcurrentHashMap<>();
    private final Map<String, long[]> rate = new HashMap<>();

    public CanalServeur(Hote hote, String page) { this.hote = hote; this.page = page; }

    /** GET /www/… en clair (ancien fonctionnement, 0.1.x). Désactivé par défaut depuis la 0.2.0. */
    private volatile boolean fichiersEnClair = false;
    public void servirFichiers(boolean oui) { fichiersEnClair = oui; }

    public String lastError = "";

    /** Adresse IPv4 du réseau Wi-Fi actif (d'abord par Android, puis par les interfaces). */
    public static InetAddress wifiAddress(android.content.Context ctx) {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            android.net.Network best = null;
            for (android.net.Network n : cm.getAllNetworks()) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) || nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))) { best = n; break; }
            }
            if (best != null) {
                android.net.LinkProperties lp = cm.getLinkProperties(best);
                if (lp != null) for (android.net.LinkAddress la : lp.getLinkAddresses()) {
                    InetAddress a = la.getAddress();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress() && !a.isLinkLocalAddress()) return a;
                }
            }
        } catch (Exception ignored) { }
        return wifiAddress();
    }

    /**
     * Adresse locale du Wi-Fi ou du partage de connexion. IPv4 de préférence ; sinon IPv6
     * (réseaux « IPv6 seulement », fréquents en partage de connexion : wlan0 n'a alors pas d'IPv4,
     * et v4-wlan0 = 192.0.0.x n'est qu'une traduction interne, injoignable).
     * Lu sans isUp()/isLoopback() : sur Android récent ces appels peuvent être refusés.
     */
    static InetAddress wifiAddress() {
        InetAddress v4wifi = null, v4other = null, v6ula = null, v6glob = null;
        try {
            java.util.Enumeration<NetworkInterface> all = NetworkInterface.getNetworkInterfaces();
            if (all == null) return null;
            for (NetworkInterface ni : Collections.list(all)) {
                String n = "";
                try { n = ni.getName() == null ? "" : ni.getName(); } catch (Exception ignored) { }
                if (horsReseauLocal(n)) continue;
                boolean wifi = n.startsWith("wlan") || n.startsWith("swlan") || n.startsWith("ap") || n.startsWith("softap") || n.startsWith("eth");
                java.util.Enumeration<InetAddress> as;
                try { as = ni.getInetAddresses(); } catch (Exception e) { continue; }
                if (as == null) continue;
                for (InetAddress a : Collections.list(as)) {
                    if (a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isMulticastAddress() || a.isAnyLocalAddress()) continue;
                    if (a instanceof Inet4Address) {
                        if (!a.isSiteLocalAddress()) continue;
                        if (wifi) { if (v4wifi == null || n.startsWith("wlan0")) v4wifi = a; } else if (v4other == null) v4other = a;
                    } else if (a instanceof java.net.Inet6Address && wifi) {
                        byte b0 = a.getAddress()[0];
                        if ((b0 & 0xfe) == 0xfc) { if (v6ula == null) v6ula = a; }             // fc00::/7 (local)
                        else if ((b0 & 0xe0) == 0x20) { if (v6glob == null) v6glob = a; }      // 2000::/3
                    }
                }
            }
        } catch (Exception ignored) { }
        if (v4wifi != null) return v4wifi;
        if (v6ula != null) return v6ula;
        if (v6glob != null) return v6glob;
        return v4other;
    }

    /** Toutes les adresses utilisables, pour laisser choisir : [{ip, nom}] en JSON. */
    public static String adresses() {
        org.json.JSONArray out = new org.json.JSONArray();
        try {
            java.util.Enumeration<NetworkInterface> all = NetworkInterface.getNetworkInterfaces();
            if (all != null) for (NetworkInterface ni : Collections.list(all)) {
                String n = ""; try { n = ni.getName() == null ? "" : ni.getName(); } catch (Exception ignored) { }
                if (horsReseauLocal(n)) continue;
                boolean ap = n.startsWith("ap") || n.startsWith("softap") || n.startsWith("swlan"), eth = n.startsWith("eth"), wifi = n.startsWith("wlan") || ap || eth;
                java.util.Enumeration<InetAddress> as; try { as = ni.getInetAddresses(); } catch (Exception e) { continue; }
                if (as == null) continue;
                for (InetAddress a : Collections.list(as)) {
                    if (a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isMulticastAddress() || a.isAnyLocalAddress()) continue;
                    boolean v4 = a instanceof Inet4Address;
                    if (v4 && !a.isSiteLocalAddress()) continue;
                    if (!v4 && !wifi) continue;
                    String nom = (ap || (v4 && host(a).startsWith("192.168.43.")) ? "Partage de connexion" : eth ? "Câble réseau" : wifi ? "Wi-Fi" : n.startsWith("rndis") || n.startsWith("usb") || n.startsWith("ncm") ? "Partage par USB" : n.startsWith("bt-pan") ? "Partage par Bluetooth" : "Autre réseau") + (v4 ? "" : " (IPv6)");
                    JSONObject o = new JSONObject(); o.put("ip", host(a)); o.put("nom", nom); o.put("interface", n); out.put(o);
                }
            }
        } catch (Exception ignored) { }
        return out.toString();
    }

    /** Nom du Wi-Fi (SSID). Android le cache sans la permission de localisation : renvoie alors "". */
    public static String reseauNom(android.content.Context ctx) {
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) ctx.getApplicationContext().getSystemService(android.content.Context.WIFI_SERVICE);
            @SuppressWarnings("deprecation") android.net.wifi.WifiInfo wi = wm.getConnectionInfo();
            String ssid = wi == null ? "" : wi.getSSID();
            if (ssid == null || ssid.contains("unknown ssid") || ssid.equals("0x")) return "";
            if (ssid.startsWith("\"") && ssid.endsWith("\"")) ssid = ssid.substring(1, ssid.length() - 1);
            return ssid;
        } catch (Exception e) { return ""; }
    }

    public static String host(InetAddress a) {
        if (a == null) return "";
        String h = a.getHostAddress();
        int pc = h.indexOf('%'); if (pc > 0) h = h.substring(0, pc);
        return h;
    }

    /** Ce que voit le téléphone (pour le message d'erreur). */
    static String describe() {
        StringBuilder sb = new StringBuilder();
        try {
            java.util.Enumeration<NetworkInterface> all = NetworkInterface.getNetworkInterfaces();
            if (all == null) return "aucune interface lisible";
            for (NetworkInterface ni : Collections.list(all)) {
                String n = ni.getName();
                if (n == null || n.startsWith("lo") || n.startsWith("dummy")) continue;
                StringBuilder ad = new StringBuilder();
                try { for (InetAddress a : Collections.list(ni.getInetAddresses())) { if (ad.length() > 0) ad.append(","); ad.append(a instanceof Inet4Address ? a.getHostAddress() : "ipv6"); } } catch (Exception e) { ad.append("?"); }
                if (sb.length() > 0) sb.append(" ; ");
                sb.append(n).append("=").append(ad.length() > 0 ? ad : "-");
            }
        } catch (Exception e) { return "interfaces illisibles : " + e.getClass().getSimpleName(); }
        return sb.length() > 0 ? sb.toString() : "aucune interface";
    }

    /** Chemin secret : l'adresse devient http://ip:port/<secret>/ ; sans lui, tout répond 404. */
    private volatile String secret = "";
    public synchronized String start(int port) { return start(port, "", ""); }
    public synchronized String start(int port, String chemin, String ipVoulue) {
        stop();
        secret = chemin == null ? "" : chemin.replaceAll("[^A-Za-z0-9_-]", "");
        addr = null;
        if (ipVoulue != null && ipVoulue.length() > 0) { try { InetAddress v = InetAddress.getByName(ipVoulue.replace("[", "").replace("]", "")); if (adresses().contains("\"" + host(v) + "\"")) addr = v; } catch (Exception ignored) { } }
        if (addr == null) addr = wifiAddress(hote.activite());
        lastError = "";
        if (addr == null) { lastError = "aucune adresse Wi-Fi trouvée — " + describe(); return ""; }
        try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(addr instanceof Inet4Address ? new InetSocketAddress(addr, port) : new InetSocketAddress(port), 16);
        } catch (Exception e) {
            // repli : toutes les interfaces ; seuls les appareils du même réseau restent acceptés (allowed())
            try {
                try { if (server != null) server.close(); } catch (Exception ignored) { }
                server = new ServerSocket();
                server.setReuseAddress(true);
                server.bind(new InetSocketAddress(port), 16);
            } catch (Exception e2) {
                server = null;
                lastError = "port " + port + " : " + e2.getMessage();
                return "";
            }
        }
        running = true;
        // 0.5.0 : une demande d'image attend la suivante ; elle ne doit pas prendre la place des messages
        pool = new java.util.concurrent.ThreadPoolExecutor(4, 24, 20, TimeUnit.SECONDS, new java.util.concurrent.SynchronousQueue<Runnable>(), new java.util.concurrent.ThreadPoolExecutor.DiscardPolicy() {
            @Override public void rejectedExecution(Runnable r, java.util.concurrent.ThreadPoolExecutor e) { if (r instanceof Client) ((Client) r).fermer(); }
        });
        loop = new Thread(() -> {
            while (running) {
                try {
                    final Socket s = server.accept();
                    s.setSoTimeout(8000);
                    pool.execute(new Client(s));
                } catch (Exception e) {
                    if (!running) break;
                }
            }
        }, "webvue");
        loop.start();
        return host(addr);
    }

    public synchronized void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception ignored) { }
        server = null;
        if (pool != null) pool.shutdownNow();
        pool = null;
        for (CountDownLatch l : latches.values()) l.countDown();
    }

    public void reply(int id, String json) {
        replies.put(id, new String[]{json});
        CountDownLatch l = latches.get(id);
        if (l != null) l.countDown();
    }

    /**
     * L'appareil est-il un voisin direct du téléphone ? On compare à TOUS les réseaux locaux du téléphone (Wi-Fi,
     * partage de connexion, USB, câble) avec leur vrai masque, et non à la seule adresse affichée : avec le Wi-Fi et
     * le partage actifs ensemble, l'adresse affichée est celle du Wi-Fi alors que l'autre appareil est sur le partage.
     * Données mobiles et VPN restent refusés. Le QR code et le code à 6 chiffres restent obligatoires.
     */
    private boolean allowed(InetAddress client) {
        if (client == null) return false;
        if (client.isLoopbackAddress()) return true;
        boolean v4 = client instanceof Inet4Address;
        if (v4 && !client.isSiteLocalAddress()) return false;
        if (!v4 && client.isLinkLocalAddress()) return !(addr instanceof Inet4Address);   // voisin direct sur le même lien
        if (addr != null && memeReseau(addr, client, v4 ? 24 : 64)) return true;
        try {
            java.util.Enumeration<NetworkInterface> all = NetworkInterface.getNetworkInterfaces();
            if (all != null) for (NetworkInterface ni : Collections.list(all)) {
                String n = ""; try { n = ni.getName() == null ? "" : ni.getName(); } catch (Exception ignored) { }
                if (horsReseauLocal(n)) continue;
                java.util.List<java.net.InterfaceAddress> as; try { as = ni.getInterfaceAddresses(); } catch (Exception e) { continue; }
                if (as != null) for (java.net.InterfaceAddress ia : as) {
                    if (ia == null || ia.getAddress() == null) continue;
                    int bits = ia.getNetworkPrefixLength();
                    if (v4 ? bits < 8 || bits > 30 : bits < 48 || bits > 126) bits = v4 ? 24 : 64;   // masque absent ou absurde
                    if (memeReseau(ia.getAddress(), client, bits)) return true;
                }
            }
        } catch (Exception ignored) { }
        return false;
    }

    static boolean memeReseau(InetAddress moi, InetAddress lui, int bits) {
        byte[] a = moi.getAddress(), b = lui.getAddress();
        if (a.length != b.length) return false;
        for (int i = 0; i < bits; i++) if (((a[i / 8] ^ b[i / 8]) >> (7 - i % 8) & 1) != 0) return false;
        return true;
    }

    /** Interfaces qui ne mènent pas à un réseau local : boucle, données mobiles, VPN, traductions internes. */
    private static boolean horsReseauLocal(String n) {
        for (String d : new String[]{"lo", "rmnet", "ccmni", "dummy", "tun", "ppp", "ipsec", "v4-", "clat"}) if (n.startsWith(d)) return true;
        return false;
    }

    /** Page de refus : dire quoi faire, plutôt qu'un simple « Interdit ». */
    private static byte[] refus(InetAddress client) {
        return ("<!DOCTYPE html><html lang=\"fr\"><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Pas sur le même réseau</title>"
            + "<body style=\"font:17px/1.5 system-ui,sans-serif;max-width:34em;margin:12vh auto;padding:0 24px;color:#171a2c;background:#fff\"><h1 style=\"font-size:26px;line-height:1.2\">Cet appareil n'est pas sur le réseau du téléphone</h1>"
            + "<p>Relie-le au même Wi-Fi que le téléphone, ou à son partage de connexion. Si un VPN est actif sur cet appareil, coupe-le. Puis recharge cette page.</p>"
            + "<p style=\"color:#555c74\">Adresse de cet appareil, vue par le téléphone : " + host(client) + "</p>").getBytes(StandardCharsets.UTF_8);
    }

    private boolean tooMany(String ip) {
        long now = System.currentTimeMillis() / 1000;
        synchronized (rate) {
            long[] r = rate.get(ip);
            if (r == null || r[0] != now) { rate.put(ip, new long[]{now, 1}); return false; }
            return ++r[1] > 80;   // les gros envois passent en plusieurs morceaux
        }
    }

    private final class Client implements Runnable {
        private final Socket s;
        Client(Socket s) { this.s = s; }
        @Override public void run() { handle(s); }
        void fermer() { try { s.close(); } catch (Exception ignored) { } }   // trop de monde : l'ordinateur réessaiera
    }

    /** 0.5.0 : images en direct. GET /flux/<jeton>/<numéro> rend la première image plus récente, déjà chiffrée. */
    private volatile FluxImages flux;
    public void flux(FluxImages f) { flux = f; }
    private static final java.util.regex.Pattern FLUX = java.util.regex.Pattern.compile("/flux/([A-Za-z0-9_-]{22})/([0-9]{1,15})");

    /** Lire l'en-tête avant de refuser : fermer sans l'avoir lu peut couper la réponse en route. */
    private static void lireRequete(Socket s) {
        try { s.setSoTimeout(1500); InputStream in = s.getInputStream(); String l; int n = 0; while ((l = readLine(in)) != null && l.length() > 0 && ++n < 60) { } } catch (Exception ignored) { }
    }

    private void handle(Socket s) {
        try (Socket sock = s) {
            InetAddress client = sock.getInetAddress();
            OutputStream out = sock.getOutputStream();
            if (!allowed(client)) { lireRequete(sock); send(out, 403, "text/html; charset=utf-8", refus(client)); return; }
            if (tooMany(client.getHostAddress())) { send(out, 429, "text/plain", "Trop de requêtes".getBytes(StandardCharsets.UTF_8)); return; }
            InputStream in = new BufferedInputStream(sock.getInputStream());
            String line = readLine(in);
            if (line == null) return;
            String[] parts = line.split(" ");
            if (parts.length < 2) { send(out, 400, "text/plain", new byte[0]); return; }
            String method = parts[0], path = parts[1];
            int len = 0;
            String h;
            while ((h = readLine(in)) != null && h.length() > 0) {
                int c = h.indexOf(':');
                if (c > 0 && h.substring(0, c).trim().equalsIgnoreCase("content-length")) {
                    try { len = Integer.parseInt(h.substring(c + 1).trim()); } catch (Exception ignored) { }
                }
            }
            if (secret.length() > 0) {
                // 0.4.0 : majuscules et minuscules indifférentes (adresse tapée à la main)
                String pre = "/" + secret;
                String bas = path.toLowerCase(java.util.Locale.ROOT), preBas = pre.toLowerCase(java.util.Locale.ROOT);
                if ("GET".equals(method) && (bas.equals(preBas))) { redirect(out, pre + "/"); return; }
                if (!bas.startsWith(preBas + "/")) { send(out, 404, "text/plain", new byte[0]); return; }
                path = path.substring(pre.length());
            }
            if ("GET".equals(method) && ("/".equals(path) || path.startsWith("/?"))) {
                send(out, 200, "text/html; charset=utf-8", asset(page));
                return;
            }
            if ("GET".equals(method) && path.startsWith("/flux/")) {
                FluxImages f = flux; java.util.regex.Matcher m = FLUX.matcher(path);
                if (f == null || !m.matches() || !f.autorise(m.group(1))) { send(out, 404, "text/plain", new byte[0]); return; }
                byte[] p = f.suivante(m.group(1), Long.parseLong(m.group(2)), 3000);
                if (p == null) send(out, f.autorise(m.group(1)) ? 204 : 404, "text/plain", new byte[0]); else send(out, 200, "application/octet-stream", p);
                return;
            }
            // fichiers de l'application (son code, ses bibliothèques, ses images) : jamais les données
            if (fichiersEnClair && "GET".equals(method) && path.startsWith("/www/")) {
                String p = path.substring(1); int q = p.indexOf('?'); if (q >= 0) p = p.substring(0, q);
                String type = typeDe(p);
                if (p.contains("..") || p.contains("//") || type == null) { send(out, 404, "text/plain", new byte[0]); return; }
                byte[] b; try { b = asset(p); } catch (Exception e) { send(out, 404, "text/plain", new byte[0]); return; }
                send(out, 200, type, b);
                return;
            }
            if ("POST".equals(method) && path.startsWith("/api/")) {
                String what = path.substring(5);
                if (!what.equals("hello") && !what.equals("poll") && !what.equals("rpc")) { send(out, 404, "text/plain", new byte[0]); return; }
                if (len <= 0 || len > 262144) { send(out, 413, "text/plain", new byte[0]); return; }
                byte[] body = new byte[len];
                int off = 0;
                while (off < len) { int r = in.read(body, off, len - off); if (r < 0) break; off += r; }
                String res = callJs(what, new String(body, 0, off, StandardCharsets.UTF_8), host(client));
                if (res == null) { send(out, 503, "application/json", "{\"err\":\"hors ligne\"}".getBytes(StandardCharsets.UTF_8)); return; }
                send(out, 200, "application/json; charset=utf-8", res.getBytes(StandardCharsets.UTF_8));
                return;
            }
            send(out, 404, "text/plain", new byte[0]);
        } catch (Exception ignored) {
        }
    }

    static String typeDe(String p) {
        String l = p.toLowerCase(java.util.Locale.ROOT);
        if (l.endsWith(".html")) return "text/html; charset=utf-8";
        if (l.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (l.endsWith(".css")) return "text/css; charset=utf-8";
        if (l.endsWith(".png")) return "image/png";
        if (l.endsWith(".svg")) return "image/svg+xml";
        if (l.endsWith(".woff2")) return "font/woff2";
        if (l.endsWith(".woff")) return "font/woff";
        if (l.endsWith(".ttf")) return "font/ttf";
        if (l.endsWith(".webp")) return "image/webp";
        if (l.endsWith(".jpg") || l.endsWith(".jpeg")) return "image/jpeg";
        return null;
    }

    private String callJs(String what, String body, String ip) {
        final int id = ids.getAndIncrement();
        CountDownLatch l = new CountDownLatch(1);
        latches.put(id, l);
        final String js = "window.canalNatif&&window.canalNatif(" + id + "," + JSONObject.quote(what) + "," + JSONObject.quote(body) + "," + JSONObject.quote(ip) + ")";
        hote.activite().runOnUiThread(() -> {
            WebView w = hote.vue();
            if (w != null) w.evaluateJavascript(js, null);
        });
        // 0.4.0 : 12 s (un téléphone lent qui relit un gros fichier ne coupe plus la connexion)
        try { l.await(12, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        latches.remove(id);
        String[] r = replies.remove(id);
        return r == null ? null : r[0];
    }

    byte[] asset(String name) throws Exception {
        AssetManager am = hote.activite().getAssets();
        try (InputStream is = am.open(name)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) b.write(buf, 0, n);
            return b.toByteArray();
        }
    }

    private static String readLine(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 8192) return null;
        }
        return c < 0 && sb.length() == 0 ? null : sb.toString();
    }

    private static void redirect(OutputStream out, String to) throws Exception {
        out.write(("HTTP/1.1 301 Moved Permanently\r\nLocation: " + to + "\r\nContent-Length: 0\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static void send(OutputStream out, int code, String type, byte[] body) throws Exception {
        String status = code == 200 ? "OK" : code == 204 ? "No Content" : code == 403 ? "Forbidden" : code == 404 ? "Not Found" : code == 413 ? "Payload Too Large" : code == 429 ? "Too Many Requests" : code == 503 ? "Service Unavailable" : "Bad Request";
        String head = "HTTP/1.1 " + code + " " + status + "\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store, no-cache, must-revalidate\r\n"
                + "Pragma: no-cache\r\n"
                + "X-Content-Type-Options: nosniff\r\n"
                + "Referrer-Policy: no-referrer\r\n"
                + "X-Frame-Options: SAMEORIGIN\r\n"
                + "Cross-Origin-Resource-Policy: same-origin\r\n"
                + "Content-Security-Policy: default-src 'none'; script-src 'self' 'unsafe-inline' blob:; style-src 'self' 'unsafe-inline' https://fonts.googleapis.com; font-src 'self' data: https://fonts.gstatic.com; img-src 'self' data: blob:; media-src 'self' data: blob:; connect-src 'self'; frame-src 'self' about:; worker-src 'none'; form-action 'none'; base-uri 'self'; frame-ancestors 'self'\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }
}
