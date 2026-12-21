package fr.seb.pixeb;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.BatteryManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Service de premier plan :
 *  - se connecte à Android Auto (serveur d'unité principale, port 5277) ;
 *  - sert la page CarXride sur le port 8080 et diffuse la vidéo d'Android Auto
 *    au navigateur de la Tesla par WebSocket (/ws) ;
 *  - renvoie les touchers et les raccourcis de la Tesla vers Android Auto.
 */
public class PixebService extends Service implements AaLink.Listener {

    public static final int PORT = 8080;
    public static volatile boolean running = false;
    public static volatile String aaStatus = "";
    public static volatile boolean aaConnected = false;
    public static volatile int clients = 0;

    private ServerSocket server;
    private PowerManager.WakeLock wake;
    private AaLink aa;

    // Vidéo : SPS/PPS + images depuis la dernière image clé, pour les nouveaux écrans
    private final Object vlock = new Object();
    private byte[] config;
    private final List<byte[]> gop = new ArrayList<>();
    private int gopBytes = 0;
    /** Vrai si « gop » commence par une image complète : sans elle, un écran qui arrive ne peut rien décoder. */
    private boolean gopKey = false;

    /** Demande à Android Auto de repartir d'une image complète. */
    private void freshImage() {
        AaLink l = aa;
        if (l != null) l.freshImage();
    }
    private final CopyOnWriteArrayList<Client> wsClients = new CopyOnWriteArrayList<>();

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (running) return START_STICKY;
        running = true;
        instance = this;
        startForegroundNotif();

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pixeb:aa");
        wake.acquire(12 * 60 * 60 * 1000L);

        android.content.SharedPreferences sp = getSharedPreferences("pixeb", MODE_PRIVATE);
        AaLink.res = "720"; // la résolution automatique repart de Moyenne à chaque démarrage
        loadSettings(this);
        sessionMs = 0;
        sessionStart = System.currentTimeMillis();
        btLostAt = 0;
        synchronized (slowTimes) { slowTimes.clear(); }
        refreshTile(this);
        CarWidget.update(this);
        totalMs = sp.getLong("total_ms", 0);
        new Thread(this::serve, "pixeb-http").start();
        new Thread(this::serveTls, "pixeb-https").start();
        new Thread(this::watchCert, "carx-cert").start();
        Guard.start(this);
        published = "";
        publisher = new Thread(() -> {
            while (running) {
                publishHost();
                try { Thread.sleep(15000); } catch (InterruptedException e) { if (!running) return; }
            }
        }, "carx-publish");
        publisher.start();
        // VPN local : adresse publique fixe sur le téléphone (la voiture refuse les adresses privées)
        if (sp.getBoolean("vpn", true)) PixebVpn.start(this);
        new Thread(this::timer, "carx-timer").start();
        if (thermalListener == null) watchThermal();
        new Thread(this::watchHotspot, "pixeb-hotspot").start();
        aa = new AaLink(this, this);
        new Thread(aa, "pixeb-aa").start();
        return START_STICKY;
    }

    private static final String DENIED = "<!DOCTYPE html><html lang=fr><meta charset=utf-8>"
            + "<meta name=viewport content='width=device-width,initial-scale=1'><body style='background:#0b0f17;color:#f1f5f9;"
            + "font:22px system-ui,sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;margin:0;text-align:center'>"
            + "<div><img src='/logo.png' width=96 style='border-radius:22px'><h1>CarXride</h1>"
            + "<p style='color:#94a3b8'>Code d'accès manquant.<br>Ouvre l'adresse complète affichée dans l'appli CarXride<br>"
            + "(avec <b>?k=…</b> à la fin), puis mets-la en favori.</p></div></body></html>";

    /** Code d'accès à la page (vide si désactivé). Créé au premier usage. */
    static String accessCode(android.content.Context c) {
        android.content.SharedPreferences sp = c.getSharedPreferences("pixeb", MODE_PRIVATE);
        if (sp != null) return ""; // code retiré : le mot de passe du partage de connexion suffit
        String code = sp.getString("code", "");
        if (code.isEmpty()) code = newCode(c);
        return code;
    }

    static String newCode(android.content.Context c) {
        String abc = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
        java.security.SecureRandom r = new java.security.SecureRandom();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 6; i++) b.append(abc.charAt(r.nextInt(abc.length())));
        c.getSharedPreferences("pixeb", MODE_PRIVATE).edit().putString("code", b.toString()).apply();
        return b.toString();
    }

    /** Adresse complète à ouvrir dans le navigateur de la voiture. */
    static String fullUrl(android.content.Context c, String hostPort) {
        String code = accessCode(c);
        return "http://" + hostPort + (code.isEmpty() ? "" : "/?k=" + code);
    }

    /** Résolution automatique : on commence en Moyenne et on descend si le Wi-Fi ne suit pas. */
    static volatile boolean autoRes = false;
    private static final java.util.ArrayDeque<Long> slowTimes = new java.util.ArrayDeque<>();
    private static volatile long lastSlow = 0;

    /** Appelé quand le navigateur n'arrive plus à suivre le débit vidéo. */
    void slow() {
        long now = System.currentTimeMillis();
        if (now - lastSlow < 4000) return;
        lastSlow = now;
        AaLink.log("réseau lent vers le navigateur");
        if (!autoRes || AaLink.res.equals("480")) return;
        synchronized (slowTimes) {
            slowTimes.addLast(now);
            while (!slowTimes.isEmpty() && now - slowTimes.peekFirst() > 60000) slowTimes.removeFirst();
            if (slowTimes.size() < 3) return;
            slowTimes.clear();
        }
        String next = AaLink.res.equals("1080") ? "720" : "480";
        AaLink.log("résolution automatique : passage en " + (next.equals("720") ? "Moyenne" : "Basse"));
        AaLink.applyRes(next);
        AaLink.margin = getSharedPreferences("pixeb", MODE_PRIVATE)
                .getInt("margin_" + next, Math.round(206f * AaLink.W / 1280f) & ~1);
        restartAa();
    }

    private synchronized void restartAa() {
        AaLink old = aa;
        aa = new AaLink(this, this);
        if (old != null) old.stop();
        final AaLink next = aa;
        new Thread(() -> {
            try { Thread.sleep(1500); } catch (InterruptedException ignored) { }
            next.run();
        }, "pixeb-aa").start();
        broadcastText(statusJson());
    }

    /** Petite vibration (connexion : une, déconnexion : deux). */
    void buzz(boolean on) {
        if (!getSharedPreferences("pixeb", MODE_PRIVATE).getBoolean("haptic", true)) return;
        try {
            android.os.Vibrator v = getSystemService(android.os.Vibrator.class);
            long[] pat = on ? new long[]{0, 60} : new long[]{0, 60, 120, 60};
            v.vibrate(android.os.VibrationEffect.createWaveform(pat, -1));
        } catch (Exception ignored) { }
    }

    /** Charge les réglages vidéo enregistrés (résolution, taille, volant, marge). */
    static void loadSettings(android.content.Context c) {
        android.content.SharedPreferences sp = c.getSharedPreferences("pixeb", MODE_PRIVATE);
        String r = sp.getString("res", "720");
        autoRes = "auto".equals(r);
        AaLink.applyRes(autoRes ? (running ? AaLink.res : "720") : r);
        AaLink.scale = sp.getInt("scale", 120);
        AaLink.mode = sp.getString("aa_mode", "auto");
        AaLink.driver = sp.getInt("driver", 0);
        AaLink.margin = sp.getInt("margin_" + AaLink.res, Math.round(206f * AaLink.W / 1280f) & ~1);
    }

    // ------------------------------------------------------- compteurs et arrêt automatique

    /** Temps où la voiture affiche CarXride : session en cours et total depuis la première utilisation. */
    public static volatile long sessionMs = 0, totalMs = 0, sessionStart = 0;

    static void refreshTile(android.content.Context c) {
        try {
            android.service.quicksettings.TileService.requestListeningState(c,
                    new android.content.ComponentName(c, CarTile.class));
        } catch (Exception ignored) { }
    }

    /** Ajoute la session terminée à l'historique (400 dernières). */
    private void saveHistory() {
        if (sessionMs < 5000) return;
        try {
            android.content.SharedPreferences sp = getSharedPreferences("pixeb", MODE_PRIVATE);
            org.json.JSONArray a = new org.json.JSONArray(sp.getString("history", "[]"));
            a.put(new org.json.JSONObject().put("t", sessionStart).put("d", sessionMs));
            org.json.JSONArray out = new org.json.JSONArray();
            for (int i = Math.max(0, a.length() - 400); i < a.length(); i++) out.put(a.get(i));
            sp.edit().putString("history", out.toString()).apply();
        } catch (Exception ignored) { }
    }
    /** Heure de la perte du Bluetooth de la voiture (0 = connecté). */
    public static volatile long btLostAt = 0;

    private void timer() {
        long last = System.currentTimeMillis(), lastClient = last, lastSave = last;
        while (running) {
            try { Thread.sleep(1000); } catch (InterruptedException e) { break; }
            long now = System.currentTimeMillis(), d = Math.min(5000, now - last);
            last = now;
            if (clients > 0) {
                sessionMs += d;
                totalMs += d;
                lastClient = now;
            }
            if (now - lastSave > 30000) { saveTotal(); lastSave = now; }
            // Aucune page de la voiture ouverte depuis X minutes : arrêt pour économiser la batterie
            int idle = getSharedPreferences("pixeb", MODE_PRIVATE).getInt("idle_stop", 10);
            if (idle > 0 && clients == 0 && now - lastClient > idle * 60000L) {
                AaLink.log("aucune page de la voiture depuis " + idle + " min : arrêt");
                stopSelf();
                break;
            }
            // Bluetooth perdu : on attend que la voiture ne soit plus connectée en Wi-Fi depuis 20 s.
            long lost = btLostAt;
            if (lost > 0 && clients == 0 && now - Math.max(lost, lastClient) > 20000) {
                AaLink.log("Bluetooth et Wi-Fi de la voiture perdus : arrêt");
                btLostAt = 0;
                stopSelf();
                break;
            }
        }
    }

    private void saveTotal() {
        getSharedPreferences("pixeb", MODE_PRIVATE).edit().putLong("total_ms", totalMs).apply();
    }

    private void startForegroundNotif() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("pixeb", "CarXride", NotificationManager.IMPORTANCE_LOW));
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "pixeb")
                .setContentTitle("CarXride actif")
                .setContentText("Android Auto sans fil — port " + PORT)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 30) {
            boolean mic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
            int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                    | (mic ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0);
            try {
                startForeground(1, n, type);
            } catch (Exception e) {
                // Démarré en arrière-plan : Android refuse le micro, on démarre sans.
                AaLink.log("micro indisponible (démarrage en arrière-plan)");
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            }
        } else if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } else {
            startForeground(1, n);
        }
    }

    // ------------------------------------------------------- partage de connexion

    /** Vrai si le partage de connexion Wi-Fi du téléphone est allumé. */
    static boolean hotspotOn() {
        return hotspotIp() != null;
    }

    /** Adresse IPv4 du téléphone sur le partage de connexion (null s'il est éteint). */
    static byte[] hotspotIp() {
        try {
            for (java.net.NetworkInterface ni : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp()) continue;
                String n = ni.getName().toLowerCase(Locale.ROOT);
                if (!(n.startsWith("ap") || n.startsWith("swlan") || n.contains("softap") || n.startsWith("wlan1"))) continue;
                for (InetAddress a : java.util.Collections.list(ni.getInetAddresses()))
                    if (a instanceof java.net.Inet4Address) return a.getAddress();
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** Tant que le partage de connexion est éteint, une notification propose de l'allumer. */
    private void watchHotspot() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("pixeb_hotspot", "Partage de connexion",
                NotificationManager.IMPORTANCE_HIGH));
        boolean shown = false;
        while (running) {
            boolean on = hotspotOn();
            if (!on && !shown) {
                Intent tether = new Intent(Intent.ACTION_MAIN)
                        .setClassName("com.android.settings", "com.android.settings.TetherSettings")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (tether.resolveActivity(getPackageManager()) == null)
                    tether = new Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                PendingIntent pi = PendingIntent.getActivity(this, 2, tether, PendingIntent.FLAG_IMMUTABLE);
                Notification n = new Notification.Builder(this, "pixeb_hotspot")
                        .setContentTitle("Activer le partage de connexion")
                        .setContentText("Appuie ici pour allumer le hotspot et connecter la voiture")
                        .setSmallIcon(android.R.drawable.stat_sys_warning)
                        .setContentIntent(pi)
                        .addAction(new Notification.Action.Builder(null, "Activer le hotspot", pi).build())
                        .setAutoCancel(true)
                        .build();
                nm.notify(2, n);
                shown = true;
            } else if (on && shown) {
                nm.cancel(2);
                shown = false;
            }
            try { Thread.sleep(3000); } catch (InterruptedException e) { break; }
        }
        nm.cancel(2);
    }

    // ------------------------------------------------------- Android Auto

    @Override
    public void onStatus(String status, boolean connected) {
        aaStatus = status;
        aaConnected = connected;
        if (!connected) synchronized (vlock) { config = null; gop.clear(); gopBytes = 0; gopKey = false; }
        broadcastText(statusJson());
        CarWidget.update(this);
    }

    /** Vrai quand la page de la voiture a activé son lecteur audio (après un premier toucher). */
    static volatile boolean carAudio = false;

    /** Son d'Android Auto vers le navigateur de la voiture (option « Son dans la voiture »). */
    @Override
    public boolean onAudio(int rate, int channels, byte[] pcm, int off) {
        if (clients == 0 || !carAudio || !getSharedPreferences("pixeb", MODE_PRIVATE).getBoolean("audio_car", true)) return false;
        // En-tête : « AU », fréquence (2 octets, en centaines de Hz), nombre de voies, puis le PCM 16 bits
        int n = pcm.length - off;
        byte[] b = new byte[5 + n];
        b[0] = 'A';
        b[1] = 'U';
        b[2] = (byte) ((rate / 100) >> 8);
        b[3] = (byte) (rate / 100);
        b[4] = (byte) channels;
        System.arraycopy(pcm, off, b, 5, n);
        for (Client c : wsClients) c.video(b);
        return true;
    }

    @Override
    public void onVideo(byte[] data, boolean isConfig) {
        boolean key = isConfig || hasKeyFrame(data);
        synchronized (vlock) {
            if (isConfig) {
                config = data;
            } else {
                if (key) { gop.clear(); gopBytes = 0; gopKey = true; }
                else if (gopBytes > 6_000_000) { gop.clear(); gopBytes = 0; gopKey = false; }
                gop.add(data);
                gopBytes += data.length;
            }
        }
        for (Client c : wsClients) c.video(data);
    }

    /** Vrai si le flux H.264 (Annex B) contient une image IDR ou un SPS. */
    private static boolean hasKeyFrame(byte[] d) {
        for (int i = 0; i + 3 < d.length; i++) {
            if (d[i] == 0 && d[i + 1] == 0 && (d[i + 2] == 1 || (d[i + 2] == 0 && d[i + 3] == 1))) {
                int p = d[i + 2] == 1 ? i + 3 : i + 4;
                if (p < d.length) {
                    int t = d[p] & 0x1f;
                    if (t == 5 || t == 7) return true;
                }
                i = p;
            }
        }
        return false;
    }

    /** Diagnostic complet du téléphone (page de la voiture et appli). */
    String diagJson() {
        StringBuilder b = new StringBuilder("{");
        String ver = "?";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) { }
        byte[] ip = hotspotIp();
        String hip = ip == null ? "" : (ip[0] & 0xff) + "." + (ip[1] & 0xff) + "." + (ip[2] & 0xff) + "." + (ip[3] & 0xff);
        StringBuilder ips = new StringBuilder();
        for (Client c : wsClients) ips.append(ips.length() > 0 ? ", " : "").append(c.ip.isEmpty() ? "?" : c.ip);
        b.append("\"version\":").append(quote(ver))
         .append(",\"android\":").append(quote(Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"))
         .append(",\"phone\":").append(quote(Build.MANUFACTURER + " " + Build.MODEL))
         .append(",\"session\":").append((System.currentTimeMillis() - sessionStart) / 1000)
         .append(",\"aa\":").append(aaConnected)
         .append(",\"aaStatus\":").append(quote(aaStatus))
         .append(",\"res\":").append(quote(AaLink.W + "×" + AaLink.H + ", marge " + AaLink.margin + " px"))
         .append(",\"hotspot\":").append(quote(hip))
         .append(",\"published\":").append(quote(published))
         .append(",\"publishedAgo\":").append(publishedAt > 0 ? (System.currentTimeMillis() - publishedAt) / 1000 : -1)
         .append(",\"publishState\":").append(quote(publishState))
         .append(",\"tls\":").append(quote(tlsState))
         .append(",\"certDays\":").append(Tls.notAfter > 0 ? (Tls.notAfter - System.currentTimeMillis()) / 86400000L : -1)
         .append(",\"tlsOk\":").append(tlsOk)
         .append(",\"tlsFail\":").append(tlsFail)
         .append(",\"tlsLastFail\":").append(quote(tlsLastFail))
         .append(",\"clients\":").append(quote(wsClients.size() + (ips.length() > 0 ? " (" + ips + ")" : "")))
         .append(",\"hot\":").append(hot)
         .append(",\"vpn\":").append(quote(PixebVpn.state))
         .append(",\"id\":").append(quote(webId(this)));
        StringBuilder lg = new StringBuilder();
        synchronized (AaLink.LOG) {
            int from = Math.max(0, AaLink.LOG.size() - 60);
            for (int i = AaLink.LOG.size() - 1; i >= from; i--) lg.append(AaLink.LOG.get(i)).append('\n');
        }
        b.append(",\"log\":").append(quote(lg.toString())).append("}");
        return b.toString();
    }

    /** Service en marche (pour le diagnostic de l'appli). */
    static PixebService instance;

    private String statusJson() {
        int batt = -1;
        boolean charging = false;
        try {
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            batt = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            charging = bm.isCharging();
        } catch (Exception ignored) { }
        // Avertissement affiché sur l'écran de la voiture
        String warn = "";
        if (hot >= 2) warn = hot >= 3 ? "Téléphone très chaud : résolution réduite" : "Le téléphone chauffe";
        if (batt >= 0 && batt < 15 && !charging) warn = (warn.isEmpty() ? "" : warn + " • ") + "Batterie du téléphone faible : " + batt + " %";
        return String.format(Locale.US, "{\"q\":%b,\"s\":%s,\"c\":%b,\"b\":%d,\"m\":%d,\"w\":%d,\"h\":%d,\"x\":%s,\"t\":%d}",
                getSharedPreferences("pixeb", MODE_PRIVATE).getBoolean("quality", false), quote(aaStatus), aaConnected, batt,
                AaLink.margin, AaLink.W, AaLink.H, quote(warn), totalMs);
    }

    // ------------------------------------------------------- chaleur du téléphone

    /** État thermique d'Android : 0 normal … 2 modéré, 3 sévère, 4+ critique. */
    static volatile int hot = 0;
    private Object thermalListener;

    private void watchThermal() {
        if (Build.VERSION.SDK_INT < 29) return;
        try {
            android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
            android.os.PowerManager.OnThermalStatusChangedListener l = st -> {
                int before = hot;
                hot = st;
                if (st != before) AaLink.log("température du téléphone : " + thermalName(st));
                // Trop chaud : on soulage le téléphone en passant en résolution Basse
                if (st >= android.os.PowerManager.THERMAL_STATUS_SEVERE && before < st && !AaLink.res.equals("480")) {
                    AaLink.log("téléphone trop chaud : passage en résolution Basse");
                    AaLink.applyRes("480");
                    AaLink.margin = getSharedPreferences("pixeb", MODE_PRIVATE)
                            .getInt("margin_480", Math.round(206f * AaLink.W / 1280f) & ~1);
                    restartAa();
                }
                broadcastText(statusJson());
            };
            hot = pm.getCurrentThermalStatus();
            pm.addThermalStatusListener(l);
            thermalListener = l;
        } catch (Exception ignored) { }
    }

    private static String thermalName(int st) {
        switch (st) {
            case 0: return "normale";
            case 1: return "tiède";
            case 2: return "chaude";
            case 3: return "très chaude";
            default: return "critique";
        }
    }

    /** Chaîne JSON (retours à la ligne et caractères de contrôle échappés). */
    private static String quote(String s) {
        String v = String.valueOf(s);
        StringBuilder b = new StringBuilder(v.length() + 8).append('"');
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            if (ch == '"' || ch == '\\') b.append('\\').append(ch);
            else if (ch == '\n') b.append("\\n");
            else if (ch == '\r') b.append("\\r");
            else if (ch == '\t') b.append("\\t");
            else if (ch < 0x20) b.append(String.format(Locale.US, "\\u%04x", (int) ch));
            else b.append(ch);
        }
        return b.append('"').toString();
    }

    private void broadcastText(String t) {
        for (Client c : wsClients) c.text(t);
    }

    // ------------------------------------------------------- HTTP + WebSocket

    private void serve() {
        boolean told = false;
        while (running) try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new java.net.InetSocketAddress(InetAddress.getByName("0.0.0.0"), PORT), 50);
            told = false;
            while (running) {
                Socket s = server.accept();
                new Thread(() -> handle(s), "pixeb-req").start();
            }
        } catch (Exception e) {
            if (!running) return;
            if (!told) { AaLink.log("Port " + PORT + " : " + e.getMessage() + " (nouvel essai)"); told = true; }
            try { if (server != null) server.close(); } catch (Exception ignored) { }
            sleepQuiet(2000);
        }
    }

    static final int TLS_PORT = 8443;
    private javax.net.ssl.SSLServerSocket tlsServer;

    /** État du serveur HTTPS, pour le diagnostic. */
    static volatile String tlsState = "pas démarré", tlsLastFail = "";
    static volatile int tlsOk = 0, tlsFail = 0;
    private static volatile long tlsFailLogged = 0;

    /**
     * Serveur HTTPS (port 8443) : certificat public *.local-ip.sh, pour la page ouverte depuis internet.
     * Sans certificat (pas d'internet au premier lancement), nouvel essai toutes les 30 s. Il redémarre aussi
     * de lui-même quand un certificat plus récent est téléchargé (contrôle toutes les 6 h).
     */
    private void serveTls() {
        boolean told = false;
        while (running) {
            javax.net.ssl.SSLContext ctx = Tls.context(this);
            if (ctx == null) {
                tlsState = "certificat indisponible (" + Tls.lastError + "), nouvel essai toutes les 30 s";
                if (!told) { AaLink.log("HTTPS : " + tlsState); told = true; }
                sleepQuiet(30000);
                continue;
            }
            told = false;
            try {
                tlsServer = (javax.net.ssl.SSLServerSocket) ctx.getServerSocketFactory().createServerSocket();
                tlsServer.setReuseAddress(true);
                tlsServer.bind(new java.net.InetSocketAddress(InetAddress.getByName("0.0.0.0"), TLS_PORT), 50);
                tlsState = "prêt (certificat " + Tls.source + ", valable jusqu'au " + Tls.day(Tls.notAfter) + ")";
                AaLink.log("HTTPS prêt sur le port " + TLS_PORT + " : certificat " + Tls.source + ", valable jusqu'au " + Tls.day(Tls.notAfter));
                while (running) {
                    Socket s = tlsServer.accept();
                    new Thread(() -> handle(s), "pixeb-reqs").start();
                }
            } catch (Exception e) {
                if (!running) return;
                if (!tlsRestart) {
                    tlsState = "erreur : " + e.getClass().getSimpleName() + " " + e.getMessage();
                    AaLink.log("HTTPS : " + tlsState + " (redémarrage)");
                }
                tlsRestart = false;
                try { if (tlsServer != null) tlsServer.close(); } catch (Exception ignored) { }
                sleepQuiet(2000);
            }
        }
    }

    private static volatile boolean tlsRestart = false;

    /** Toutes les 6 h : certificat bientôt expiré ou trop ancien → nouveau téléchargement et redémarrage du serveur HTTPS. */
    private void watchCert() {
        while (running) {
            sleepQuiet(6 * 3600 * 1000L);
            if (!running) return;
            if (Tls.needsRefresh(this) && Tls.refresh(this)) {
                tlsRestart = true;
                try { if (tlsServer != null) tlsServer.close(); } catch (Exception ignored) { }
            }
        }
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    /** Identifiant fixe de ce téléphone (créé une fois) : la page le garde et y relit l'adresse actuelle. */
    static String webId(android.content.Context c) {
        android.content.SharedPreferences sp = c.getSharedPreferences("pixeb", MODE_PRIVATE);
        String id = sp.getString("web_id", "");
        if (id.length() != 6) {
            String abc = "abcdefghijkmnpqrstuvwxyz23456789";
            java.security.SecureRandom r = new java.security.SecureRandom();
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 6; i++) b.append(abc.charAt(r.nextInt(abc.length())));
            id = b.toString();
            sp.edit().putString("web_id", id).apply();
        }
        return id;
    }

    /** Adresse fixe de la page (GitHub) : ne change jamais, même si l'adresse du partage change. */
    static String webUrl(android.content.Context c) {
        String code = accessCode(c);
        return "https://seb59181.github.io/CarXride/?id=" + webId(c) + (code.isEmpty() ? "" : "&k=" + code);
    }

    private static String published = "";
    private static long publishedAt = 0;
    private static volatile long stopPostedAt = 0;
    static volatile String publishState = "pas encore";
    private static volatile Thread publisher;

    /** Republie tout de suite (le VPN vient de démarrer ou de s'arrêter). */
    static void republish() {
        published = "";
        Thread t = publisher;
        if (t != null) t.interrupt();
    }

    /** Publie l'adresse actuelle du partage (ex. 10-60-166-176) pour que la page la retrouve. */
    private void publishHost() {
        boolean fixed = PixebVpn.up;
        // L'adresse fixe est en train d'être posée : on l'attend, au lieu de publier une adresse que la voiture refuse
        if (!fixed && getSharedPreferences("pixeb", MODE_PRIVATE).getBoolean("vpn", true)
                && System.currentTimeMillis() - sessionStart < 15000) {
            publishState = "en attente de l'adresse fixe";
            return;
        }
        byte[] ip = hotspotIp();
        if (ip == null && !fixed) {
            if (!"partage de connexion introuvable".equals(publishState)) AaLink.log("Publication en attente : partage de connexion introuvable");
            publishState = "partage de connexion introuvable";
            return;
        }
        // VPN actif : la voiture passe par l'adresse publique fixe ; sinon par l'adresse du partage
        String h = fixed ? PixebVpn.HOST
                : (ip[0] & 0xff) + "-" + (ip[1] & 0xff) + "-" + (ip[2] & 0xff) + "-" + (ip[3] & 0xff);
        // ntfy.sh ne garde les messages que 12 h : on republie au moins toutes les 30 min
        // (et aussi si un « arrêté » a été publié après notre adresse, en cas d'arrêt et redémarrage rapides)
        if (h.equals(published) && System.currentTimeMillis() - publishedAt < 30 * 60 * 1000 && stopPostedAt < publishedAt) return;
        try {
            int code = post("https://ntfy.sh/carxride-" + webId(this), h);
            if (code == 200) { published = h; publishedAt = System.currentTimeMillis(); publishState = "OK"; AaLink.log("Adresse publiée pour la page : " + h); }
            else {
                publishState = code < 0 ? "impossible (pas d'internet ?)" : "refusée (" + code + ")";
                AaLink.log("Publication de l'adresse " + publishState);
            }
        } catch (Exception e) {
            AaLink.log("Publication de l'adresse impossible : " + e.getMessage());
        }
    }

    /** Envoie un message court sur ntfy.sh (« 10-60-166-176 », ou « 0 » quand CarXride s'arrête). */
    private static int post(String url, String msg) {
        try {
            java.net.HttpURLConnection u = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            u.setConnectTimeout(8000);
            u.setReadTimeout(8000);
            u.setDoOutput(true);
            u.setRequestMethod("POST");
            u.setRequestProperty("Cache", "yes");
            u.getOutputStream().write(msg.getBytes(StandardCharsets.UTF_8));
            int code = u.getResponseCode();
            u.disconnect();
            return code;
        } catch (Exception e) {
            return -1;
        }
    }

    private void handle(Socket sock) {
        if (sock instanceof javax.net.ssl.SSLSocket) {
            // Poignée de main HTTPS : un refus du navigateur de la voiture (certificat, nom) apparaît dans le journal
            try {
                sock.setSoTimeout(8000);
                ((javax.net.ssl.SSLSocket) sock).startHandshake();
                tlsOk++;
            } catch (Exception e) {
                tlsFail++;
                String who = String.valueOf(sock.getInetAddress()).replace("/", "");
                tlsLastFail = new java.text.SimpleDateFormat("HH:mm:ss", Locale.FRANCE).format(new java.util.Date())
                        + " " + who + " : " + e.getClass().getSimpleName() + " " + e.getMessage();
                if (System.currentTimeMillis() - tlsFailLogged > 10000) {
                    tlsFailLogged = System.currentTimeMillis();
                    AaLink.log("HTTPS : connexion refusée par " + who + " (" + e.getMessage() + ")");
                }
                try { sock.close(); } catch (Exception ignored) { }
                return;
            }
        }
        try {
            sock.setSoTimeout(5000);
            InputStream in = sock.getInputStream();
            String first = readLine(in);
            Map<String, String> hdr = new HashMap<>();
            String l;
            while (!(l = readLine(in)).isEmpty()) {
                int c = l.indexOf(':');
                if (c > 0) hdr.put(l.substring(0, c).trim().toLowerCase(Locale.ROOT), l.substring(c + 1).trim());
            }
            String[] parts = first.trim().split(" ");
            String path = parts.length > 1 ? parts[1] : "/";
            int q = path.indexOf('?');
            String query = q >= 0 ? path.substring(q + 1) : "";
            if (q >= 0) path = path.substring(0, q);

            OutputStream out = sock.getOutputStream();
            if (first.startsWith("OPTIONS")) {
                out.write(("HTTP/1.1 204 No Content\r\nAccess-Control-Allow-Origin: *\r\n"
                        + "Access-Control-Allow-Methods: GET, OPTIONS\r\nAccess-Control-Allow-Headers: *\r\n"
                        + "Access-Control-Allow-Private-Network: true\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                out.flush();
                sock.close();
                return;
            }

            // Code d'accès : dans l'adresse (?k=…) la première fois, puis mémorisé par le navigateur (cookie).
            String code = accessCode(this);
            String setCookie = "";
            if (!code.isEmpty() && !path.equals("/logo.png")) {
                String k = "";
                for (String kv : query.split("&")) if (kv.startsWith("k=")) k = kv.substring(2);
                String cookie = hdr.containsKey("cookie") ? hdr.get("cookie") : "";
                boolean ok = k.equalsIgnoreCase(code) || cookie.contains("carx=" + code);
                if (!ok) {
                    send(out, 403, "text/html; charset=utf-8", DENIED.getBytes(StandardCharsets.UTF_8));
                    sock.close();
                    return;
                }
                if (k.equalsIgnoreCase(code))
                    setCookie = "Set-Cookie: carx=" + code + "; Max-Age=31536000; Path=/; SameSite=Lax\r\n";
            }
            if (path.equals("/ws") && hdr.containsKey("sec-websocket-key")) {
                sock.setSoTimeout(0);
                sock.setTcpNoDelay(true);
                String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest(
                        (hdr.get("sec-websocket-key") + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11")
                                .getBytes(StandardCharsets.UTF_8)));
                out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                        + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
                new Client(sock, in, out).run();
                return;
            }
            if (path.equals("/") || path.equals("/index.html")) {
                send(out, 200, "text/html; charset=utf-8", asset("index.html"), setCookie);
            } else if (path.equals("/logo.png")) {
                send(out, 200, "image/png", asset("logo.png"));
            } else if (path.equals("/splash.jpg")) {
                send(out, 200, "image/jpeg", asset("splash.jpg"));
            } else if (path.equals("/jmuxer.min.js")) {
                send(out, 200, "application/javascript", asset("jmuxer.min.js"));
            } else if (path.equals("/diag")) {
                send(out, 200, "application/json", diagJson().getBytes(StandardCharsets.UTF_8));
            } else if (path.equals("/status")) {
                send(out, 200, "application/json", statusJson().getBytes(StandardCharsets.UTF_8));
            } else {
                send(out, 404, "text/plain", "Introuvable".getBytes(StandardCharsets.UTF_8));
            }
            sock.close();
        } catch (Exception e) {
            try { sock.close(); } catch (Exception ignored) { }
        }
    }

    private static String readLine(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1 && c != '\n') if (c != '\r') sb.append((char) c);
        return sb.toString();
    }

    private byte[] asset(String name) throws Exception {
        try (InputStream is = getAssets().open(name)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = is.read(b)) > 0) bo.write(b, 0, n);
            return bo.toByteArray();
        }
    }

    private void send(OutputStream out, int code, String type, byte[] body) throws Exception {
        send(out, code, type, body, "");
    }

    private void send(OutputStream out, int code, String type, byte[] body, String extra) throws Exception {
        String head = "HTTP/1.1 " + code + (code == 200 ? " OK" : code == 403 ? " Forbidden" : " Not Found") + "\r\n"
                + extra
                + "Content-Type: " + type + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Private-Network: true\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    /** Un écran (navigateur Tesla) connecté en WebSocket. */
    private final class Client {
        final Socket sock;
        final InputStream in;
        final OutputStream out;
        final LinkedBlockingQueue<byte[]> queue = new LinkedBlockingQueue<>();
        volatile boolean open = true;
        /** Octets en attente d'envoi : modifié par plusieurs fils, toujours sous le verrou de ce client. */
        private long queued = 0;
        volatile String closeWhy = null;
        /** Dernière donnée reçue du navigateur (le navigateur répond tout seul aux « ping »). */
        volatile long lastRx = System.currentTimeMillis();
        String ip = "";

        Client(Socket s, InputStream in, OutputStream out) {
            sock = s;
            this.in = in;
            this.out = out;
        }

        void run() {
            long t0 = System.currentTimeMillis();
            String who = String.valueOf(sock.getInetAddress()).replace("/", "");
            ip = who;
            // Une page rechargée laisse une ancienne connexion morte : le ping (30 s) la ferme. On ne la remplace pas
            // d'office : deux fenêtres du même ordinateur se fermaient l'une l'autre en boucle.
            wsClients.add(this);
            clients = wsClients.size();
            AaLink.log("navigateur connecté (" + who + ")");
            if (clients == 1) buzz(true);
            CarWidget.update(PixebService.this);
            text(statusJson());
            boolean needKey = false;
            synchronized (vlock) {
                if (config != null) video(config);
                if (gopKey) for (byte[] f : gop) video(f);
                else if (config != null) needKey = true;
            }
            if (needKey) freshImage();
            Thread w = new Thread(this::writer, "pixeb-ws-w");
            w.start();
            new Thread(this::pinger, "pixeb-ws-ping").start();
            String why = "fermé par le navigateur";
            try {
                reader();
            } catch (Exception e) {
                why = e.getClass().getSimpleName() + " " + e.getMessage();
            } finally {
                AaLink.log("navigateur déconnecté (" + who + ") après " + (System.currentTimeMillis() - t0) / 1000
                        + " s : " + (closeWhy != null ? closeWhy : why));
                open = false;
                queue.offer(new byte[0]);
                wsClients.remove(this);
                clients = wsClients.size();
                if (clients == 0 && running) buzz(false);
                if (clients == 0) carAudio = false;
                CarWidget.update(PixebService.this);
                try { sock.close(); } catch (Exception ignored) { }
            }
        }

        void video(byte[] d) { enqueue(frame(2, d)); }

        /** Ferme la connexion tout de suite (le lecteur et l'écrivain s'arrêtent). */
        void kill() {
            open = false;
            queue.offer(new byte[0]);
            try { sock.close(); } catch (Exception ignored) { }
        }

        /** Ping toutes les 5 s ; sans réponse depuis 30 s, l'écran est parti (veille, Wi-Fi coupé) : on ferme. */
        private void pinger() {
            while (open) {
                try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
                if (!open) return;
                if (System.currentTimeMillis() - lastRx > 30000) {
                    closeWhy = "plus de réponse du navigateur depuis 30 s";
                    kill();
                    return;
                }
                enqueue(frame(9, new byte[0]));
            }
        }
        void text(String t) { enqueue(frame(1, t.getBytes(StandardCharsets.UTF_8))); }

        private void enqueue(byte[] f) {
            if (!open) return;
            long q;
            synchronized (this) { q = queued; }
            // Écran trop lent : on vide et on repart d'une image complète (3 Mo ≈ 6 s de retard, l'image paraît figée)
            if (q > 1_000_000) slow();
            if (q > 3_000_000) {
                AaLink.log("réseau trop lent vers le navigateur : images sautées");
                synchronized (this) {
                    java.util.ArrayList<byte[]> drop = new java.util.ArrayList<>();
                    queue.drainTo(drop);
                    for (byte[] d : drop) queued -= d.length;
                }
                resync();
                return;
            }
            push(f);
        }

        /** Des images ont été sautées : la page attend une image complète, demandée hors de ce fil. */
        private void resync() {
            text("{\"key\":1}");
            new Thread(PixebService.this::freshImage, "carx-key").start();
        }

        private synchronized void push(byte[] f) {
            queued += f.length;
            queue.offer(f);
        }

        private void writer() {
            try {
                while (open) {
                    byte[] f = queue.take();
                    if (f.length == 0) break;
                    synchronized (this) { queued -= f.length; }
                    out.write(f);
                    if (queue.isEmpty()) out.flush();
                }
            } catch (Exception e) {
                if (open) closeWhy = "envoi impossible : " + e.getClass().getSimpleName() + " " + e.getMessage();
                open = false;
                try { sock.close(); } catch (Exception e2) { }
            }
        }

        private void reader() throws Exception {
            while (open) {
                int b0 = in.read();
                int b1 = in.read();
                if (b0 < 0 || b1 < 0) return;
                lastRx = System.currentTimeMillis();
                int op = b0 & 0x0f;
                long len = b1 & 0x7f;
                if (len == 126) len = (in.read() << 8) | in.read();
                else if (len == 127) { len = 0; for (int i = 0; i < 8; i++) len = (len << 8) | in.read(); }
                byte[] mask = new byte[4];
                if ((b1 & 0x80) != 0) readFully(mask);
                byte[] p = new byte[(int) len];
                readFully(p);
                if ((b1 & 0x80) != 0) for (int i = 0; i < p.length; i++) p[i] ^= mask[i & 3];
                if (op == 8) return;
                if (op == 9) { enqueue(frame(10, p)); continue; }
                if (op == 1) {
                    String s = new String(p, StandardCharsets.UTF_8);
                    if (s.equals("p")) text("{\"p\":1}"); // la page vérifie que la liaison répond
                    else if (s.equals("k")) { AaLink.log("image figée dans la voiture : image complète demandée"); freshImage(); }
                    else command(s);
                }
            }
        }

        private void readFully(byte[] b) throws Exception {
            int o = 0;
            while (o < b.length) {
                int n = in.read(b, o, b.length - o);
                if (n < 0) throw new java.io.EOFException();
                o += n;
            }
        }
    }

    /** Commandes de la page : "t,action,x,y" (toucher) ou "a,largeur,hauteur" (taille de l'écran). */
    private void command(String s) {
        if (s.startsWith("u,")) {
            boolean was = carAudio;
            carAudio = s.equals("u,1");
            if (carAudio != was) AaLink.log(carAudio ? "son : joué par la voiture" : "son : joué par le téléphone");
            return;
        }
        AaLink link = aa;
        if (link == null) return;
        try {
            String[] p = s.split(",");
            if (p[0].equals("t") && p.length >= 4)
                link.touch(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]));
            else if (p[0].equals("a") && p.length >= 3)
                screen(Double.parseDouble(p[1]), Double.parseDouble(p[2]));
        } catch (Exception ignored) { }
    }

    /** Adapte la largeur utile d'Android Auto aux proportions de l'écran de la voiture. */
    private synchronized void screen(double w, double h) {
        if (w < 100 || h < 100) return;
        int m = (int) Math.round(AaLink.W - AaLink.H * w / h);
        m = Math.max(0, Math.min(AaLink.W * 7 / 16, m)) & ~1;
        if (Math.abs(m - AaLink.margin) < 8) return;
        AaLink.log("écran " + (int) w + "×" + (int) h + " : nouvelle marge " + m + " px, reconnexion");
        AaLink.margin = m;
        getSharedPreferences("pixeb", MODE_PRIVATE).edit().putInt("margin_" + AaLink.res, m).apply();
        restartAa();
    }

    private static byte[] frame(int op, byte[] p) {
        int n = p.length;
        byte[] h;
        if (n < 126) h = new byte[]{(byte) (0x80 | op), (byte) n};
        else if (n < 65536) h = new byte[]{(byte) (0x80 | op), 126, (byte) (n >> 8), (byte) n};
        else {
            h = new byte[10];
            h[0] = (byte) (0x80 | op);
            h[1] = 127;
            for (int i = 0; i < 8; i++) h[9 - i] = (byte) ((long) n >> (8 * i));
        }
        byte[] f = new byte[h.length + n];
        System.arraycopy(h, 0, f, 0, h.length);
        System.arraycopy(p, 0, f, h.length, n);
        return f;
    }

    @Override
    public void onDestroy() {
        running = false;
        instance = null;
        if (Build.VERSION.SDK_INT >= 29 && thermalListener != null) {
            try {
                getSystemService(android.os.PowerManager.class).removeThermalStatusListener(
                        (android.os.PowerManager.OnThermalStatusChangedListener) thermalListener);
            } catch (Exception ignored) { }
            thermalListener = null;
        }
        saveTotal();
        saveHistory();
        sessionMs = 0;
        refreshTile(this);
        CarWidget.update(this);
        PixebVpn.stop(this);
        try { if (tlsServer != null) tlsServer.close(); } catch (Exception ignored) { }
        // Prévient la page que CarXride est arrêté (elle attendra au lieu d'ouvrir une adresse morte)
        final String topic = "https://ntfy.sh/carxride-" + webId(this);
        new Thread(() -> { post(topic, "0"); stopPostedAt = System.currentTimeMillis(); }, "carx-unpublish").start();
        published = "";
        aaConnected = false;
        if (aa != null) aa.stop();
        for (Client c : wsClients) { c.open = false; try { c.sock.close(); } catch (Exception ignored) { } }
        try { if (server != null) server.close(); } catch (Exception ignored) { }
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
