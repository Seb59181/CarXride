package fr.seb.pixeb;

import android.content.Context;
import android.os.Build;
import android.os.PowerManager;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Autotest de l'appli : refait depuis le téléphone le chemin suivi par la voiture
 * (internet, adresse publiée, nom *.local-ip.sh, HTTPS avec vérification du certificat, page et état).
 */
final class Diag {

    private Diag() { }

    private static void line(StringBuilder r, String st, String label, String val) {
        r.append(st).append(' ').append(label).append(" : ").append(val).append('\n');
    }

    static void run(Context c, StringBuilder r, Runnable push) {
        String ver = "?";
        try { ver = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception ignored) { }
        line(r, "•", "CarXride", ver + " · " + Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE);
        String id = PixebService.webId(c);
        line(r, "•", "Adresse à mettre en favori", PixebService.webUrl(c));
        boolean run = PixebService.running;
        line(r, run ? "✔" : "✖", "Service CarXride", run ? "démarré" : "arrêté (touche la voiture sur l'accueil)");
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            boolean free = pm.isIgnoringBatteryOptimizations(c.getPackageName());
            line(r, free ? "✔" : "✖", "Économie de batterie", free ? "CarXride non restreint" : "restreint : Android peut couper CarXride (Paramètres → batterie)");
        } catch (Exception ignored) { }
        line(r, PixebService.aaConnected ? "✔" : "•", "Android Auto", PixebService.aaStatus);
        boolean vpnOn = c.getSharedPreferences("pixeb", Context.MODE_PRIVATE).getBoolean("vpn", true);
        line(r, PixebVpn.up ? "✔" : vpnOn ? "✖" : "•", "VPN (adresse fixe " + PixebVpn.VIP + ")",
                PixebVpn.state
                + (!PixebVpn.up && PixebVpn.otherVpn(c) ? " · un autre VPN (AdGuard ?) est actif" : ""));
        String twin = Guard.conflictId;
        line(r, twin.isEmpty() ? "✔" : "✖", "Une seule CarXride en marche",
                twin.isEmpty() ? "oui" : "non : une autre (" + twin + ") répond à la voiture. Force son arrêt.");
        push.run();

        r.append("\n— Réseau —\n");
        byte[] ip = PixebService.hotspotIp();
        if (ip == null) {
            line(r, "✖", "Partage de connexion", "éteint ou introuvable");
            push.run();
            return;
        }
        String dotted = (ip[0] & 0xff) + "." + (ip[1] & 0xff) + "." + (ip[2] & 0xff) + "." + (ip[3] & 0xff);
        String h = PixebVpn.up ? PixebVpn.HOST : dotted.replace('.', '-');
        line(r, "✔", "Partage de connexion", dotted + (PixebVpn.up ? " (la voiture passe par " + PixebVpn.VIP + ")" : " (sans VPN : la voiture refusera cette adresse privée)"));
        push.run();

        // Internet et adresse publiée
        try {
            long t0 = System.currentTimeMillis();
            String body = get("https://ntfy.sh/carxride-" + id + "/json?poll=1&since=all", false);
            String last = "";
            for (String l : body.split("\n")) {
                int k = l.indexOf("\"message\":\"");
                if (k >= 0 && l.contains("\"event\":\"message\"")) {
                    String m = l.substring(k + 11, l.indexOf('"', k + 11));
                    if (m.matches("[0-9-]+")) last = m;
                }
            }
            line(r, "✔", "Internet (ntfy.sh)", "joignable (" + (System.currentTimeMillis() - t0) + " ms)");
            line(r, last.equals(h) ? "✔" : "✖", "Adresse lue par la voiture",
                    last.isEmpty() ? "aucune publiée" : last.equals("0") ? "« arrêté »" : last + (last.equals(h) ? "" : " (différente de l'adresse actuelle " + h + ")"));
        } catch (Exception e) {
            line(r, "✖", "Internet (ntfy.sh)", "injoignable : " + e.getMessage() + " (la voiture utilisera la dernière adresse connue)");
        }
        line(r, "OK".equals(PixebService.publishState) ? "✔" : "✖", "Publication", PixebService.publishState);
        push.run();

        // Nom du téléphone
        String name = h + ".local-ip.sh";
        String want = h.replace('-', '.');
        try {
            String got = InetAddress.getByName(name).getHostAddress();
            line(r, got.equals(want) ? "✔" : "✖", "Nom " + name, "→ " + got);
        } catch (Exception e) {
            line(r, "✖", "Nom " + name, "non résolu (" + e.getMessage() + ") : DNS du téléphone (DNS privé, AdGuard ?)");
        }
        push.run();

        // Certificat et serveur HTTPS
        r.append("\n— HTTPS —\n");
        long days = Tls.notAfter > 0 ? (Tls.notAfter - System.currentTimeMillis()) / 86400000L : -1;
        line(r, days > 7 ? "✔" : days >= 0 ? "•" : "✖", "Certificat", days >= 0 ? Tls.source + ", expire dans " + days + " jours" : "aucun (" + Tls.lastError + ")");
        line(r, PixebService.tlsState.startsWith("prêt") ? "✔" : "✖", "Serveur HTTPS", PixebService.tlsState);
        push.run();
        // Le test décisif : même adresse, même certificat, même vérification que le navigateur de la voiture
        try {
            long t0 = System.currentTimeMillis();
            String st = get("https://" + name + ":" + PixebService.TLS_PORT + "/status", true);
            line(r, st.startsWith("{") ? "✔" : "✖", "Page de la voiture (HTTPS)", "certificat accepté, réponse en " + (System.currentTimeMillis() - t0) + " ms");
        } catch (javax.net.ssl.SSLException e) {
            line(r, "✖", "Page de la voiture (HTTPS)", "certificat refusé : " + e.getMessage());
        } catch (Exception e) {
            line(r, "✖", "Page de la voiture (HTTPS)", "injoignable : " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
        try {
            String pg = get("https://" + name + ":" + PixebService.TLS_PORT + "/", true);
            line(r, pg.contains("CarXride") ? "✔" : "✖", "Contenu de la page", pg.contains("VideoDecoder") ? "à jour" : "inattendu");
        } catch (Exception e) {
            line(r, "✖", "Contenu de la page", e.getMessage());
        }
        line(r, PixebService.tlsFail > 0 ? "•" : "✔", "Connexions HTTPS", PixebService.tlsOk + " acceptées · " + PixebService.tlsFail + " refusées"
                + (PixebService.tlsLastFail.isEmpty() ? "" : "\n    dernier refus : " + PixebService.tlsLastFail));
        push.run();

        r.append("\n— Voiture —\n");
        PixebService s = PixebService.instance;
        if (s != null) {
            try {
                String dj = s.diagJson();
                int a = dj.indexOf("\"clients\":\"");
                line(r, "•", "Écrans connectés", a < 0 ? "?" : dj.substring(a + 11, dj.indexOf('"', a + 11)));
            } catch (Exception ignored) { }
        }
        line(r, "•", "Rappel", "dans la voiture : Wi-Fi du téléphone avec « rester connecté en roulant (D) » coché ; AdGuard coupé");
    }

    /** GET simple ; tls=true : vérification normale du certificat et du nom (comme un navigateur). */
    private static String get(String u, boolean tls) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
        h.setConnectTimeout(6000);
        h.setReadTimeout(6000);
        h.setUseCaches(false);
        try (InputStream in = h.getInputStream()) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0 && bo.size() < 400000) bo.write(b, 0, n);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            h.disconnect();
        }
    }
}
