package fr.seb.pixeb;

import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;

/**
 * Adresse publique fixe portée par le téléphone (VIP), sur laquelle la voiture ouvre la page.
 *
 * La voiture refuse les adresses privées du partage de connexion. Un tunnel local donne donc au téléphone une
 * adresse publique. Mais depuis Android 13, un paquet venu du Wi-Fi vers l'adresse d'un VPN en service est jeté.
 * D'où le relais, en deux temps, dans ce seul service :
 *  1. le tunnel « porteur » pose l'adresse VIP sur le téléphone ;
 *  2. le tunnel « veille », avec une adresse de documentation, devient le VPN officiel. Le porteur n'est plus un
 *     VPN pour Android, mais tant qu'il reste ouvert le noyau garde VIP comme adresse du téléphone.
 *
 * Aucune route générale : le trafic des autres applis et d'Android Auto ne passe jamais ici.
 */
public class PixebVpn extends VpnService {

    /** Adresse fixe de CarXride sur le téléphone, et son nom pour la page. */
    public static final String VIP = "1.2.3.4";
    public static final String HOST = "1-2-3-4";
    /** Adresse réservée à la documentation (RFC 5737) : elle n'appartient à personne. */
    private static final String IDLE = "198.51.100.1";

    public static volatile boolean up = false;
    static volatile String state = "arrêté";
    private ParcelFileDescriptor carrier, idle;
    private boolean opening = false;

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
                    .setContentText("Appuie ici puis « OK » : nécessaire pour la voiture")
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
            close("arrêté");
            stopSelf();
            return START_NOT_STICKY;
        }
        synchronized (this) {
            if (opening || up) return START_NOT_STICKY;
            opening = true;
        }
        state = "démarrage…";
        new Thread(this::open, "carx-adresse").start();
        return START_NOT_STICKY;
    }

    /** Pose l'adresse, puis passe le relais au tunnel de veille. */
    private void open() {
        String err = null;
        ParcelFileDescriptor a = null, b = null;
        try {
            a = tunnel("CarXride", VIP, true);
            if (a == null) err = "refusé par Android (accord manquant)";
            else {
                Thread.sleep(300); // laisse Android finir de poser l'adresse
                b = tunnel("CarXride veille", IDLE, false);
                if (b == null) err = "relais refusé par Android";
            }
        } catch (Exception e) {
            err = "erreur : " + e.getClass().getSimpleName() + " " + e.getMessage();
        }
        synchronized (this) {
            // « stop » reçu pendant l'ouverture : on referme
            if (err == null && !opening) err = "arrêté";
            opening = false;
            if (err == null) {
                carrier = a;
                idle = b;
                up = true;
                state = "actif : " + VIP;
            }
        }
        if (err != null) {
            shut(b);
            shut(a);
            state = err;
            AaLink.log("Adresse fixe : " + err);
            stopSelf();
        } else {
            AaLink.log("Adresse fixe " + VIP + " posée, relais en veille : la voiture ouvrira https://" + HOST + ".local-ip.sh:8443/");
        }
        PixebService.republish();
    }

    /** Tunnel local limité à une seule adresse et à CarXride. */
    private ParcelFileDescriptor tunnel(String name, String ip, boolean first) throws Exception {
        Builder b = new Builder().setSession(name).addAddress(ip, 32).addRoute(ip, 32).allowBypass();
        b.addAllowedApplication(getPackageName());
        // Une liste d'applis différente oblige Android à créer un nouveau réseau pour le relais, au lieu de modifier l'ancien
        if (first) try { b.addAllowedApplication("com.android.vending"); } catch (Exception ignored) { }
        return b.establish();
    }

    /** Android retire le VPN : une autre appli VPN (ou l'accord retiré dans les réglages). */
    @Override
    public void onRevoke() {
        close("retiré par Android (un autre VPN a pris la place ?)");
        stopSelf();
    }

    @Override
    public void onDestroy() {
        close("arrêté");
        super.onDestroy();
    }

    private void close(String why) {
        boolean was;
        synchronized (this) {
            was = up;
            up = false;
            opening = false;
            shut(idle);
            shut(carrier);
            idle = null;
            carrier = null;
        }
        if (was) {
            state = why;
            AaLink.log("Adresse fixe : " + why);
            PixebService.republish();
        }
    }

    private static void shut(ParcelFileDescriptor p) {
        try { if (p != null) p.close(); } catch (Exception ignored) { }
    }
}
