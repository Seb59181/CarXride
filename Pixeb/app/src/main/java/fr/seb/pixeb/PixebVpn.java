package fr.seb.pixeb;

import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;

/**
 * VPN de CarXride, il porte sur le téléphone une adresse publique fixe (VIP).
 * Le pare-feu de la Tesla refuse toute adresse privée (10.x, 192.168.x) ; il laisse passer celle-ci.
 * Le téléphone étant la passerelle Wi-Fi de la voiture, la connexion arrive sur lui et la page
 * https://1-2-3-4.local-ip.sh:8443/ (certificat *.local-ip.sh) s'ouvre. Rien n'est lu dans le VPN.
 *
 * Trois variantes, choisies dans les Paramètres :
 *  - « full »    : standard (adresse /24, tout le trafic, Android Auto exclu, puis second VPN) ;
 *  - « bypass »  : pareil, mais les applis peuvent contourner le VPN ;
 *  - « minimal » : seule l'adresse fixe passe dans le VPN.
 */
public class PixebVpn extends VpnService {

    /** Adresse fixe de CarXride sur le téléphone, et son nom pour la page. */
    public static final String VIP = "1.2.3.4";
    public static final String HOST = "1-2-3-4";
    static volatile int answered = 0;

    public static volatile boolean up = false;
    static volatile String state = "arrêté", second = "";
    private ParcelFileDescriptor tun;

    static String mode(Context c) {
        String m = c.getSharedPreferences("pixeb", Context.MODE_PRIVATE).getString("vpn_mode", "full");
        return "bypass".equals(m) || "minimal".equals(m) ? m : "full";
    }

    static String modeLabel(String m) {
        return "bypass".equals(m) ? "contournable" : "minimal".equals(m) ? "minimal" : "standard";
    }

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
            close();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (tun != null) return START_STICKY;
        String m = mode(this);
        try {
            Builder b = new Builder().setSession("CarXride");
            if ("minimal".equals(m)) {
                b.addAddress(VIP, 32).addRoute(VIP, 32).allowBypass();
            } else {
                b.addAddress(VIP, 24).addDnsServer("8.8.8.8");
                try { b.addDisallowedApplication("com.google.android.projection.gearhead"); }
                catch (Exception e) { AaLink.log("VPN : Android Auto non exclu (" + e.getMessage() + ")"); }
                b.addRoute("0.0.0.0", 0);
                if ("bypass".equals(m)) b.allowBypass();
            }
            tun = b.establish();
            if (tun == null) {
                state = "refusé par Android (accord manquant)";
                AaLink.log("VPN : " + state);
                stopSelf();
                return START_NOT_STICKY;
            }
            up = true;
            state = "actif : " + VIP + " (" + modeLabel(m) + ")";
            AaLink.log("VPN " + state + " : la voiture ouvrira https://" + HOST + ".local-ip.sh:8443/");
            // Second VPN juste après le premier (son résultat est noté dans le journal)
            if ("full".equals(m)) {
                try { startService(new Intent(this, PixebVpn2.class)); } catch (Exception e) { second = "non lancé : " + e.getMessage(); }
            }
            PixebService.republish();
        } catch (Exception e) {
            state = "erreur : " + e.getClass().getSimpleName() + " " + e.getMessage();
            AaLink.log("VPN " + state);
            close();
        }
        return START_STICKY;
    }

    @Override
    public void onRevoke() {
        state = "retiré par Android (un autre VPN a pris la place ?)";
        AaLink.log("VPN " + state);
        close();
        stopSelf();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        close();
        super.onDestroy();
    }

    private void close() {
        boolean was = up;
        up = false;
        try { stopService(new Intent(this, PixebVpn2.class)); } catch (Exception ignored) { }
        try { if (tun != null) tun.close(); } catch (Exception ignored) { }
        tun = null;
        if (was) { state = "arrêté"; AaLink.log("VPN arrêté"); PixebService.republish(); }
    }
}
