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
                    .addAddress(VIP, 32)
                    .addRoute(VIP, 32)
                    .setBlocking(true);
            try { b.addDisallowedApplication(getPackageName()); } catch (Exception ignored) { }
            try { b.addDisallowedApplication("com.google.android.projection.gearhead"); } catch (Exception ignored) { }
            if (android.os.Build.VERSION.SDK_INT >= 29) b.setMetered(false);
            tun = b.establish();
            if (tun == null) { AaLink.log("VPN : refusé par Android"); stopSelf(); return START_NOT_STICKY; }
            up = true;
            answered = 0;
            forwarded = 0;
            AaLink.log("VPN actif : adresse fixe " + VIP + " (seule cette adresse est captée)");
            final ParcelFileDescriptor mine = tun;
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[32767];
                try (FileInputStream in = new FileInputStream(mine.getFileDescriptor())) {
                    while (tun == mine && in.read(buf) >= 0) answered++;
                } catch (Exception ignored) { }
            }, "carx-vpn");
            reader.setDaemon(true);
            reader.start();
        } catch (Exception e) {
            AaLink.log("VPN : " + e.getClass().getSimpleName() + " " + e.getMessage());
            close();
        }
        return START_STICKY;
    }

    private void close() {
        up = false;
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
