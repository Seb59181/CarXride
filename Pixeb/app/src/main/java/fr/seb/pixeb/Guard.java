package fr.seb.pixeb;

import android.app.*;
import android.content.*;
import android.net.Uri;
import java.io.*;
import java.net.*;

/** Surveille qu'une seule CarXride tourne : deux à la fois se volent la page (8443), le VPN et Android Auto. */
public final class Guard implements Runnable {
    private final Service s;
    /** Identifiant de l'autre CarXride en marche (vide : aucune), pour l'autotest. */
    static volatile String conflictId = "";
    private Guard(Service s) { this.s = s; }

    static void start(Service s) { new Thread(new Guard(s), "carx-guard").start(); }

    @Override
    public void run() {
        boolean conflict = false, wasUp = false, lost = false;
        try { Thread.sleep(3000); } catch (InterruptedException e) { return; }
        while (PixebService.running && PixebService.instance == s) {
            String id = servedId();
            boolean other = id != null && !id.equals(PixebService.webId(s));
            if (other && !conflict) {
                AaLink.log("CONFLIT : une autre CarXride (" + id + ") tourne déjà et répond à la voiture à la place de celle-ci");
                tell("Deux CarXride tournent en même temps", "Appuie ici puis « Forcer l'arrêt » de l'autre CarXride");
            } else if (!other && conflict) {
                AaLink.log("Conflit terminé : cette CarXride reprend la main");
                hide();
                if (vpnWanted() && !PixebVpn.up) PixebVpn.start(s);
            }
            conflict = other;
            conflictId = other ? id : "";
            if (PixebVpn.up) { if (lost) hide(); wasUp = true; lost = false; }
            else if (wasUp && !lost && vpnWanted()) {
                lost = true;
                AaLink.log("VPN perdu : une autre appli VPN ou l'autre CarXride a pris la place");
                if (!conflict) tell("Adresse fixe perdue : la voiture va décrocher",
                        "Autre VPN ou autre CarXride actif. Appuie ici puis « Forcer l'arrêt »");
            }
            try { Thread.sleep(4000); } catch (InterruptedException e) { return; }
        }
        conflictId = "";
        hide();
    }

    private boolean vpnWanted() { return s.getSharedPreferences("pixeb", 0).getBoolean("vpn", true); }

    /** Identifiant de l'appli qui répond sur le port de la page (null si personne). */
    static String servedId() {
        Socket k = new Socket();
        try {
            k.connect(new InetSocketAddress("127.0.0.1", 8080), 1500);
            k.setSoTimeout(3000);
            k.getOutputStream().write("GET /diag HTTP/1.1\r\nHost: localhost\r\n\r\n".getBytes("UTF-8"));
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] t = new byte[4096]; int n;
            InputStream in = k.getInputStream();
            while ((n = in.read(t)) > 0 && b.size() < 400000) b.write(t, 0, n);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"id\":\"([a-z0-9]{6})\"").matcher(b.toString("UTF-8"));
            return m.find() ? m.group(1) : null;
        } catch (Exception e) {
            return null;
        } finally {
            try { k.close(); } catch (Exception ignored) { }
        }
    }

    /** L'autre CarXride possible sur ce téléphone (version officielle ou version d'essai « .b »). */
    private String twin() {
        String p = s.getPackageName();
        return p.endsWith(".b") ? p.substring(0, p.length() - 2) : p + ".b";
    }

    private NotificationManager nm() { return (NotificationManager) s.getSystemService(Context.NOTIFICATION_SERVICE); }
    private void hide() { try { nm().cancel(9); } catch (Exception ignored) { } }

    private void tell(String title, String text) {
        try {
            Intent i = new Intent("android.settings.APPLICATION_DETAILS_SETTINGS", Uri.parse("package:" + twin()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Notification.Builder b = new Notification.Builder(s, "pixeb_hotspot").setContentTitle(title).setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setSmallIcon(android.R.drawable.stat_sys_warning)
                    .setContentIntent(PendingIntent.getActivity(s, 9, i, PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true);
            nm().notify(9, b.build());
        } catch (Exception e) { AaLink.log("alerte : " + e.getMessage()); }
    }
}
