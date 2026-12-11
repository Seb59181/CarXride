package fr.seb.pixeb;

import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;

/**
 * VPN local de CarXride : il ne fait passer que les questions DNS (traduction des noms en adresses).
 * Quand la voiture demande « carxride.lan », il répond avec l'adresse actuelle du partage de connexion :
 * l'adresse à taper ne change donc jamais. Toutes les autres questions sont transmises au DNS habituel.
 * (Une adresse fixe portée par le VPN ne marche pas : Android rejette ce que la voiture y envoie.)
 */
public class PixebVpn extends VpnService {

    /** Nom fixe de CarXride, à ouvrir dans le navigateur de la voiture. */
    public static final String VIP = "carxride.lan";
    private static final String TUN_IP = "10.111.222.2", DNS_IP = "10.111.222.1";
    static volatile int answered = 0, forwarded = 0;
    private java.util.concurrent.ExecutorService pool;
    private java.io.FileOutputStream tunOut;

    public static volatile boolean up = false;
    private ParcelFileDescriptor tun;

    static boolean allowed(Context c) {
        try { return VpnService.prepare(c) == null; } catch (Exception e) { return false; }
    }

    /** Vrai si un autre VPN (AdGuard…) est actif. Android n'en accepte qu'un : CarXride prend sa place au démarrage. */
    static boolean otherVpn(Context c) {
        if (up) return false;
        try {
            android.net.ConnectivityManager cm = c.getSystemService(android.net.ConnectivityManager.class);
            for (android.net.Network n : cm.getAllNetworks()) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    /**
     * Démarre le nom fixe. Si un autre VPN (AdGuard…) a pris la place, Android demande de nouveau
     * l'accord : une notification permet de le donner d'un appui.
     */
    static void start(Context c) {
        boolean other = otherVpn(c);
        if (!allowed(c)) {
            AaLink.log("VPN : accord d'Android nécessaire" + (other ? " (un autre VPN est actif)" : ""));
            askNotification(c);
            return;
        }
        if (other) AaLink.log("VPN : un autre VPN est actif (AdGuard…) : CarXride prend sa place pendant la conduite");
        cancelAsk(c);
        try { c.startService(new Intent(c, PixebVpn.class)); } catch (Exception e) { AaLink.log("VPN : " + e.getMessage()); }
    }

    private static void askNotification(Context c) {
        try {
            android.app.NotificationManager nm = c.getSystemService(android.app.NotificationManager.class);
            nm.createNotificationChannel(new android.app.NotificationChannel("carx_vpn", "Nom fixe",
                    android.app.NotificationManager.IMPORTANCE_HIGH));
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(c, 6,
                    new Intent(c, MainActivity.class).putExtra("vpn_ask", true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
            nm.notify(5, new android.app.Notification.Builder(c, "carx_vpn")
                    .setSmallIcon(R.drawable.ic_tile)
                    .setContentTitle("CarXride : activer le nom fixe")
                    .setContentText("Appuie ici puis « OK » pour utiliser " + VIP)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build());
        } catch (Exception ignored) { }
    }

    static void cancelAsk(Context c) {
        try { c.getSystemService(android.app.NotificationManager.class).cancel(5); } catch (Exception ignored) { }
    }

    static void stop(Context c) {
        try { c.startService(new Intent(c, PixebVpn.class).setAction("stop")); } catch (Exception ignored) { }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) {
            close();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (tun != null) return START_STICKY;
        try {
            Builder b = new Builder()
                    .setSession("CarXride")
                    .addAddress(TUN_IP, 32)
                    .addDnsServer(DNS_IP)
                    .addRoute(DNS_IP, 32)
                    .setBlocking(true);
            try { b.addDisallowedApplication(getPackageName()); } catch (Exception ignored) { }
            if (android.os.Build.VERSION.SDK_INT >= 29) b.setMetered(false);
            tun = b.establish();
            if (tun == null) { AaLink.log("VPN : refusé par Android"); stopSelf(); return START_NOT_STICKY; }
            up = true;
            answered = 0;
            forwarded = 0;
            AaLink.log("VPN actif : nom fixe " + VIP);
            final ParcelFileDescriptor mine = tun;
            tunOut = new java.io.FileOutputStream(mine.getFileDescriptor());
            pool = java.util.concurrent.Executors.newFixedThreadPool(4);
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[32767];
                try (FileInputStream in = new FileInputStream(mine.getFileDescriptor())) {
                    int n;
                    while (tun == mine && (n = in.read(buf)) >= 0) {
                        if (n < 28) continue;
                        final byte[] pkt = java.util.Arrays.copyOf(buf, n);
                        try { pool.execute(() -> dns(pkt)); } catch (Exception ignored) { }
                    }
                } catch (Exception ignored) { }
            }, "carx-dns");
            reader.setDaemon(true);
            reader.start();
        } catch (Exception e) {
            AaLink.log("VPN : " + e.getClass().getSimpleName() + " " + e.getMessage());
            close();
        }
        return START_STICKY;
    }

    // ------------------------------------------------------------------ DNS

    /** Une question DNS (UDP/IPv4 vers le port 53) arrivée dans le tunnel. */
    private void dns(byte[] p) {
        try {
            if ((p[0] >> 4) != 4 || (p[9] & 0xff) != 17) return;
            int ihl = (p[0] & 15) * 4;
            int sport = ((p[ihl] & 0xff) << 8) | (p[ihl + 1] & 0xff);
            int dport = ((p[ihl + 2] & 0xff) << 8) | (p[ihl + 3] & 0xff);
            if (dport != 53) return;
            byte[] src = java.util.Arrays.copyOfRange(p, 12, 16), dst = java.util.Arrays.copyOfRange(p, 16, 20);
            byte[] q = java.util.Arrays.copyOfRange(p, ihl + 8, p.length);
            if (q.length < 17) return;

            // Nom demandé
            StringBuilder name = new StringBuilder();
            int o = 12;
            while (o < q.length && q[o] != 0) {
                int len = q[o] & 0xff;
                if (len > 63 || o + 1 + len > q.length) return;
                if (name.length() > 0) name.append('.');
                name.append(new String(q, o + 1, len, java.nio.charset.StandardCharsets.US_ASCII));
                o += 1 + len;
            }
            int qEnd = o + 5; // zéro final + type + classe
            if (qEnd > q.length) return;
            int qtype = ((q[o + 1] & 0xff) << 8) | (q[o + 2] & 0xff);
            String n = name.toString().toLowerCase(java.util.Locale.ROOT);

            byte[] reply;
            if (n.equals(VIP) || n.endsWith("." + VIP)) {
                byte[] ip = PixebService.hotspotIp();
                boolean a = qtype == 1 && ip != null;
                java.io.ByteArrayOutputStream r = new java.io.ByteArrayOutputStream();
                r.write(q, 0, 2);                       // même identifiant
                r.write(new byte[]{(byte) 0x81, (byte) 0x80, 0, 1, 0, (byte) (a ? 1 : 0), 0, 0, 0, 0});
                r.write(q, 12, qEnd - 12);               // la question
                if (a) {
                    r.write(new byte[]{(byte) 0xc0, 0x0c, 0, 1, 0, 1, 0, 0, 0, 30, 0, 4});
                    r.write(ip);
                }
                reply = r.toByteArray();
                if (answered++ % 20 == 0)
                    AaLink.log("DNS : " + n + " → " + (ip == null ? "partage de connexion éteint"
                            : (ip[0] & 0xff) + "." + (ip[1] & 0xff) + "." + (ip[2] & 0xff) + "." + (ip[3] & 0xff)));
            } else {
                reply = forward(q);
                if (reply == null) return;
                forwarded++;
            }
            writeUdp(dst, src, 53, sport, reply);
        } catch (Exception ignored) { }
    }

    /** Transmet une question au DNS du réseau mobile (ou à 1.1.1.1). */
    private byte[] forward(byte[] q) {
        try (java.net.DatagramSocket s = new java.net.DatagramSocket()) {
            protect(s);
            s.setSoTimeout(4000);
            java.net.InetAddress up = upstream();
            s.send(new java.net.DatagramPacket(q, q.length, up, 53));
            byte[] b = new byte[4096];
            java.net.DatagramPacket r = new java.net.DatagramPacket(b, b.length);
            s.receive(r);
            return java.util.Arrays.copyOf(b, r.getLength());
        } catch (Exception e) {
            return null;
        }
    }

    private java.net.InetAddress upstream() throws Exception {
        try {
            android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
            for (android.net.Network nw : cm.getAllNetworks()) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(nw);
                if (nc == null || nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)
                        || !nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
                android.net.LinkProperties lp = cm.getLinkProperties(nw);
                if (lp == null) continue;
                for (java.net.InetAddress a : lp.getDnsServers())
                    if (a instanceof java.net.Inet4Address) return a;
            }
        } catch (Exception ignored) { }
        return java.net.InetAddress.getByName("1.1.1.1");
    }

    /** Écrit dans le tunnel un paquet IPv4/UDP de réponse. */
    private void writeUdp(byte[] src, byte[] dst, int sport, int dport, byte[] payload) throws Exception {
        int len = 28 + payload.length;
        byte[] p = new byte[len];
        p[0] = 0x45;
        p[2] = (byte) (len >> 8);
        p[3] = (byte) len;
        p[8] = 64;
        p[9] = 17;
        System.arraycopy(src, 0, p, 12, 4);
        System.arraycopy(dst, 0, p, 16, 4);
        int sum = 0;
        for (int i = 0; i < 20; i += 2) sum += ((p[i] & 0xff) << 8) | (p[i + 1] & 0xff);
        while ((sum >> 16) != 0) sum = (sum & 0xffff) + (sum >> 16);
        sum = ~sum & 0xffff;
        p[10] = (byte) (sum >> 8);
        p[11] = (byte) sum;
        p[20] = (byte) (sport >> 8);
        p[21] = (byte) sport;
        p[22] = (byte) (dport >> 8);
        p[23] = (byte) dport;
        int ul = 8 + payload.length;
        p[24] = (byte) (ul >> 8);
        p[25] = (byte) ul;   // somme de contrôle UDP à 0 : autorisé en IPv4
        System.arraycopy(payload, 0, p, 28, payload.length);
        java.io.FileOutputStream o = tunOut;
        if (o != null) synchronized (this) { o.write(p); }
    }

    private void close() {
        up = false;
        if (pool != null) { pool.shutdownNow(); pool = null; }
        tunOut = null;
        ParcelFileDescriptor t = tun;
        tun = null;
        if (t != null) try { t.close(); } catch (Exception ignored) { }
    }

    @Override
    public void onRevoke() {
        AaLink.log("VPN coupé par Android");
        close();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        close();
        super.onDestroy();
    }
}
