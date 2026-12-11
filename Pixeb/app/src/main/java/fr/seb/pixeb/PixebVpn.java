package fr.seb.pixeb;

import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;

/**
 * VPN local de CarXride : il porte sur le téléphone une vraie adresse publique (VIP) et ne capte que celle-ci.
 * La voiture, qui refuse les adresses privées, ouvre alors http://VIP:8080 : la connexion aboutit sur le téléphone
 * et ne part jamais sur internet. Le reste du trafic (Waze, Maps, musique…) n'est pas touché.
 */
public class PixebVpn extends VpnService {

    /** Adresse fixe de CarXride, à ouvrir dans le navigateur de la voiture (celle du site SFR : jamais envoyée sur internet pendant le trajet). */
    public static final String VIP = "80.125.163.172";
    static volatile int answered = 0, forwarded = 0;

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
     * Démarre l adresse fixe. Si un autre VPN (AdGuard…) a pris la place, Android demande de nouveau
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
            nm.createNotificationChannel(new android.app.NotificationChannel("carx_vpn", "Adresse fixe",
                    android.app.NotificationManager.IMPORTANCE_HIGH));
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(c, 6,
                    new Intent(c, MainActivity.class).putExtra("vpn_ask", true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
            nm.notify(5, new android.app.Notification.Builder(c, "carx_vpn")
                    .setSmallIcon(R.drawable.ic_tile)
                    .setContentTitle("CarXride : activer l adresse fixe")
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
                    .addAddress(VIP, 24)
                    .addDnsServer("8.8.8.8")
                    .addRoute("0.0.0.0", 0)
                    .setBlocking(true);
            try { b.addDisallowedApplication("com.google.android.projection.gearhead"); } catch (Exception ignored) { }
            if (android.os.Build.VERSION.SDK_INT >= 29) b.setMetered(false);
            tun = b.establish();
            if (tun == null) { AaLink.log("VPN : refusé par Android"); stopSelf(); return START_NOT_STICKY; }
            up = true;
            answered = 0;
            forwarded = 0;
            AaLink.log("VPN actif : adresse fixe " + VIP + " (bloc /24, tout le trafic, Android Auto exclu)");
            final ParcelFileDescriptor mine = tun;
            vipBytes = java.net.InetAddress.getByName(VIP).getAddress();
            tunOut = new java.io.FileOutputStream(mine.getFileDescriptor());
            logged = 0;
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[32767];
                try (FileInputStream in = new FileInputStream(mine.getFileDescriptor())) {
                    int n;
                    while (tun == mine && (n = in.read(buf)) >= 0) {
                        if (n < 20) continue;
                        answered++;
                        if (answered <= 40) AaLink.log("VPN paquet " + answered + " : " + describe(buf, n));
                        // Essai façon TaaDa : rien n'est traité, l'adresse sert seulement à rendre le téléphone joignable
                    }
                } catch (Exception ignored) { }
            }, "carx-vpn");
            reader.setDaemon(true);
            reader.start();
            Thread rt = new Thread(() -> {
                while (tun == mine) {
                    try { Thread.sleep(200); } catch (InterruptedException e) { return; }
                    retransmit();
                }
            }, "carx-retx");
            rt.setDaemon(true);
            rt.start();
        } catch (Exception e) {
            AaLink.log("VPN : " + e.getClass().getSimpleName() + " " + e.getMessage());
            close();
        }
        return START_STICKY;
    }

    // ------------------------------------------------------------------ TCP
    // Le VPN répond lui-même aux connexions vers VIP et les relie au serveur local (127.0.0.1:port).

    private static final int MSS = 1360;
    private final java.util.concurrent.ConcurrentHashMap<String, Conn> conns = new java.util.concurrent.ConcurrentHashMap<>();
    private byte[] vipBytes;
    private java.io.FileOutputStream tunOut;
    private static int logged = 0;

    private static final class Seg { long seq; byte[] d; int flags; long t; int tries; }

    private final class Conn {
        final byte[] cip; final int cport, lport; final String key;
        java.net.Socket s; java.io.OutputStream out;
        long mySeq, una, theirNext; int wnd = 65535; volatile boolean closed;
        final java.util.ArrayDeque<Seg> pending = new java.util.ArrayDeque<>();
        Conn(byte[] cip, int cport, int lport, String key) { this.cip = cip; this.cport = cport; this.lport = lport; this.key = key; }

        void sendData(byte[] d, int flags) {
            synchronized (this) {
                Seg s = new Seg(); s.seq = mySeq; s.d = d; s.flags = flags; s.t = System.currentTimeMillis();
                pending.add(s);
                sendTcp(this, mySeq, theirNext, flags, d, false);
                mySeq = (mySeq + d.length + ((flags & 1) != 0 ? 1 : 0)) & 0xffffffffL;
            }
        }

        void close() {
            if (closed) return;
            closed = true;
            conns.remove(key);
            try { if (s != null) s.close(); } catch (Exception ignored) { }
            synchronized (this) { notifyAll(); }
        }
    }

    private static long u32(byte[] p, int o) {
        return ((p[o] & 0xffL) << 24) | ((p[o + 1] & 0xffL) << 16) | ((p[o + 2] & 0xffL) << 8) | (p[o + 3] & 0xffL);
    }

    /** Un paquet arrivé dans le tunnel. */
    private void packet(byte[] p, int n) {
        try {
            if ((p[0] >> 4) != 4 || (p[9] & 0xff) != 6) return;
            int ihl = (p[0] & 15) * 4;
            int tl = Math.min(n, ((p[2] & 0xff) << 8) | (p[3] & 0xff));
            byte[] cip = java.util.Arrays.copyOfRange(p, 12, 16);
            int sport = ((p[ihl] & 0xff) << 8) | (p[ihl + 1] & 0xff);
            int dport = ((p[ihl + 2] & 0xff) << 8) | (p[ihl + 3] & 0xff);
            long seq = u32(p, ihl + 4), ack = u32(p, ihl + 8);
            int off = ((p[ihl + 12] & 0xff) >> 4) * 4;
            int flags = p[ihl + 13] & 0xff;
            int win = ((p[ihl + 14] & 0xff) << 8) | (p[ihl + 15] & 0xff);
            int ds = ihl + off, dl = Math.max(0, tl - ds);
            String key = (cip[0] & 0xff) + "." + (cip[1] & 0xff) + "." + (cip[2] & 0xff) + "." + (cip[3] & 0xff) + ":" + sport + ">" + dport;
            boolean syn = (flags & 2) != 0, ackF = (flags & 16) != 0, rst = (flags & 4) != 0, fin = (flags & 1) != 0;

            if (syn && !ackF) {
                Conn old = conns.remove(key);
                if (old != null) old.close();
                if (logged++ < 30) AaLink.log("VPN : connexion de " + key);
                Conn c = new Conn(cip, sport, dport, key);
                c.theirNext = (seq + 1) & 0xffffffffL;
                c.mySeq = new java.util.Random().nextInt() & 0xffffffffL;
                try {
                    c.s = new java.net.Socket();
                    c.s.setTcpNoDelay(true);
                    c.s.connect(new java.net.InetSocketAddress("127.0.0.1", dport), 2000);
                    c.out = c.s.getOutputStream();
                } catch (Exception e) {
                    AaLink.log("VPN : port " + dport + " fermé sur le téléphone");
                    sendTcp(c, 0, c.theirNext, 4 | 16, new byte[0], false);
                    return;
                }
                c.wnd = win;
                conns.put(key, c);
                synchronized (c) {
                    sendTcp(c, c.mySeq, c.theirNext, 2 | 16, new byte[0], true);
                    c.mySeq = (c.mySeq + 1) & 0xffffffffL;
                    c.una = c.mySeq;
                }
                startReader(c);
                return;
            }
            Conn c = conns.get(key);
            if (c == null) {
                if (!rst) {
                    Conn tmp = new Conn(cip, sport, dport, key);
                    tmp.theirNext = (seq + dl + (fin ? 1 : 0)) & 0xffffffffL;
                    sendTcp(tmp, ackF ? ack : 0, tmp.theirNext, 4 | 16, new byte[0], false);
                }
                return;
            }
            if (rst) { c.close(); return; }
            synchronized (c) {
                if (ackF) {
                    long adv = (ack - c.una) & 0xffffffffL, max = (c.mySeq - c.una) & 0xffffffffL;
                    if (adv > 0 && adv <= max) {
                        c.una = ack;
                        while (!c.pending.isEmpty()) {
                            Seg s = c.pending.peek();
                            long end = (s.seq + s.d.length + ((s.flags & 1) != 0 ? 1 : 0)) & 0xffffffffL;
                            if (((end - c.una) & 0xffffffffL) == 0 || ((c.una - end) & 0xffffffffL) < 0x80000000L) c.pending.poll();
                            else break;
                        }
                    }
                    c.wnd = win;
                    c.notifyAll();
                }
                boolean needAck = false;
                if (dl > 0) {
                    if (seq == c.theirNext) {
                        try { c.out.write(p, ds, dl); c.out.flush(); } catch (Exception e) { c.close(); return; }
                        c.theirNext = (c.theirNext + dl) & 0xffffffffL;
                    }
                    needAck = true;
                }
                if (fin && ((seq + dl) & 0xffffffffL) == c.theirNext) {
                    c.theirNext = (c.theirNext + 1) & 0xffffffffL;
                    needAck = true;
                    try { c.s.shutdownOutput(); } catch (Exception ignored) { }
                }
                if (needAck) sendTcp(c, c.mySeq, c.theirNext, 16, new byte[0], false);
            }
        } catch (Exception ignored) { }
    }

    /** Lit ce que le serveur local renvoie et l'envoie vers la voiture, en respectant sa fenêtre. */
    private void startReader(Conn c) {
        Thread t = new Thread(() -> {
            byte[] buf = new byte[MSS];
            try (java.io.InputStream in = c.s.getInputStream()) {
                int n;
                while (!c.closed && (n = in.read(buf)) >= 0) {
                    if (n == 0) continue;
                    synchronized (c) {
                        long t0 = System.currentTimeMillis();
                        while (!c.closed && ((c.mySeq - c.una) & 0xffffffffL) + n > Math.max(c.wnd, MSS)) {
                            c.wait(100);
                            if (System.currentTimeMillis() - t0 > 20000) { c.close(); return; }
                        }
                    }
                    if (c.closed) return;
                    c.sendData(java.util.Arrays.copyOf(buf, n), 16 | 8);
                }
                if (!c.closed) c.sendData(new byte[0], 16 | 1);
            } catch (Exception e) {
                if (!c.closed) c.sendData(new byte[0], 16 | 1);
            }
        }, "carx-tcp");
        t.setDaemon(true);
        t.start();
    }

    /** Renvoie les segments non confirmés (perte sur le Wi-Fi). */
    private void retransmit() {
        long now = System.currentTimeMillis();
        for (Conn c : conns.values()) {
            synchronized (c) {
                Seg s = c.pending.peek();
                if (s == null || now - s.t < 400) continue;
                if (++s.tries > 15) { c.close(); continue; }
                s.t = now;
                sendTcp(c, s.seq, c.theirNext, s.flags, s.d, false);
            }
        }
    }

    private static int sum(byte[] b, int o, int len, int acc) {
        for (int i = 0; i < len - 1; i += 2) acc += ((b[o + i] & 0xff) << 8) | (b[o + i + 1] & 0xff);
        if ((len & 1) != 0) acc += (b[o + len - 1] & 0xff) << 8;
        return acc;
    }

    private static int fold(int s) {
        while ((s >> 16) != 0) s = (s & 0xffff) + (s >> 16);
        return ~s & 0xffff;
    }

    /** Écrit dans le tunnel un segment TCP de VIP vers la voiture. */
    private void sendTcp(Conn c, long seq, long ack, int flags, byte[] d, boolean mss) {
        try {
            int opt = mss ? 4 : 0, th = 20 + opt, tl = 20 + th + d.length;
            byte[] p = new byte[tl];
            p[0] = 0x45; p[2] = (byte) (tl >> 8); p[3] = (byte) tl; p[6] = 0x40; p[8] = 64; p[9] = 6;
            System.arraycopy(vipBytes, 0, p, 12, 4);
            System.arraycopy(c.cip, 0, p, 16, 4);
            int ic = fold(sum(p, 0, 20, 0));
            p[10] = (byte) (ic >> 8); p[11] = (byte) ic;
            int t = 20;
            p[t] = (byte) (c.lport >> 8); p[t + 1] = (byte) c.lport;
            p[t + 2] = (byte) (c.cport >> 8); p[t + 3] = (byte) c.cport;
            for (int i = 0; i < 4; i++) { p[t + 4 + i] = (byte) (seq >> (24 - 8 * i)); p[t + 8 + i] = (byte) (ack >> (24 - 8 * i)); }
            p[t + 12] = (byte) ((th / 4) << 4);
            p[t + 13] = (byte) flags;
            p[t + 14] = (byte) 0xff; p[t + 15] = (byte) 0xff;
            if (mss) { p[t + 20] = 2; p[t + 21] = 4; p[t + 22] = (byte) (MSS >> 8); p[t + 23] = (byte) MSS; }
            System.arraycopy(d, 0, p, t + th, d.length);
            int len = th + d.length;
            int s = sum(p, 12, 8, 0) + 6 + len;
            s = sum(p, t, len, s);
            int tc = fold(s);
            p[t + 16] = (byte) (tc >> 8); p[t + 17] = (byte) tc;
            java.io.FileOutputStream o = tunOut;
            if (o != null) synchronized (o) { o.write(p); }
        } catch (Exception ignored) { }
    }

    /** Résumé lisible d'un paquet (diagnostic). */
    private static String describe(byte[] p, int n) {
        int v = (p[0] & 0xff) >> 4;
        if (v == 6) return "IPv6, " + n + " octets";
        if (v != 4) return "version " + v + ", " + n + " octets";
        int ihl = (p[0] & 15) * 4, pr = p[9] & 0xff;
        String src = (p[12] & 0xff) + "." + (p[13] & 0xff) + "." + (p[14] & 0xff) + "." + (p[15] & 0xff);
        String dst = (p[16] & 0xff) + "." + (p[17] & 0xff) + "." + (p[18] & 0xff) + "." + (p[19] & 0xff);
        String r = (pr == 6 ? "TCP " : pr == 17 ? "UDP " : pr == 1 ? "ICMP " : "proto " + pr + " ") + src;
        if ((pr == 6 || pr == 17) && n >= ihl + 4) {
            int sp = ((p[ihl] & 0xff) << 8) | (p[ihl + 1] & 0xff), dp = ((p[ihl + 2] & 0xff) << 8) | (p[ihl + 3] & 0xff);
            r += ":" + sp + " → " + dst + ":" + dp;
            if (pr == 6 && n >= ihl + 14) {
                int fl = p[ihl + 13] & 0xff;
                r += " [" + ((fl & 2) != 0 ? "S" : "") + ((fl & 16) != 0 ? "A" : "") + ((fl & 1) != 0 ? "F" : "") + ((fl & 4) != 0 ? "R" : "") + ((fl & 8) != 0 ? "P" : "") + "]";
            }
        } else r += " → " + dst;
        return r + ", " + n + " octets";
    }

    private void close() {
        up = false;
        for (Conn c : conns.values()) c.close();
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
