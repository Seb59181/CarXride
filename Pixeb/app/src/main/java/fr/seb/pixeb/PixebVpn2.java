package fr.seb.pixeb;

import android.content.Intent;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;

/**
 * Second VPN lancé juste après le premier, comme le fait TaaDa : il ne vise qu'une « appli » qui n'existe pas.
 * Son effet exact sur ce téléphone est noté dans le journal (établi, refusé…).
 */
public class PixebVpn2 extends VpnService {

    private ParcelFileDescriptor tun;
    private java.nio.channels.DatagramChannel ch;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (tun != null) return START_NOT_STICKY;
        try {
            Builder b = new Builder().setSession("CarXride_2").addAddress("1.2.4.4", 24).addDnsServer("8.8.8.8");
            try {
                b.addAllowedApplication("android.net.ConnectivityManager");
            } catch (Exception e) {
                PixebVpn.second = "refusé à la préparation (" + e.getClass().getSimpleName() + ")";
                AaLink.log("VPN 2 : " + PixebVpn.second + ", le premier VPN reste en place");
                stopSelf();
                return START_NOT_STICKY;
            }
            b.addRoute("0.0.0.0", 0);
            tun = b.establish();
            if (tun == null) {
                PixebVpn.second = "non établi";
                AaLink.log("VPN 2 : non établi");
                stopSelf();
                return START_NOT_STICKY;
            }
            ch = java.nio.channels.DatagramChannel.open();
            ch.connect(new java.net.InetSocketAddress("127.0.0.1", 8089));
            protect(ch.socket());
            PixebVpn.second = "établi";
            AaLink.log("VPN 2 : établi");
        } catch (Exception e) {
            PixebVpn.second = "erreur " + e.getClass().getSimpleName() + " " + e.getMessage();
            AaLink.log("VPN 2 : " + PixebVpn.second);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onRevoke() {
        AaLink.log("VPN 2 : retiré par Android");
        onDestroy();
        stopSelf();
    }

    @Override
    public void onDestroy() {
        try { if (ch != null) ch.close(); } catch (Exception ignored) { }
        try { if (tun != null) tun.close(); } catch (Exception ignored) { }
        ch = null;
        tun = null;
        super.onDestroy();
    }
}
