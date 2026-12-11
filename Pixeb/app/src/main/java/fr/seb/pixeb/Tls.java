package fr.seb.pixeb;

import android.content.Context;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/**
 * Certificat HTTPS de CarXride : le certificat public *.local-ip.sh (Let's Encrypt), dont la clé est publiée
 * par le service local-ip.sh. Un nom comme 10-26-171-122.local-ip.sh mène à l'adresse du partage de connexion,
 * et le navigateur de la voiture l'accepte comme un site sécurisé. Téléchargé et mis à jour toutes les semaines.
 */
final class Tls {

    private static final String CERT_URL = "https://local-ip.sh/server.pem";
    private static final String KEY_URL = "https://local-ip.sh/server.key";
    private static final long REFRESH_MS = 7L * 24 * 3600 * 1000;

    private Tls() { }

    static SSLContext context(Context c) {
        File cert = new File(c.getFilesDir(), "tls_cert.pem"), key = new File(c.getFilesDir(), "tls_key.pem");
        boolean stale = !cert.exists() || !key.exists() || System.currentTimeMillis() - cert.lastModified() > REFRESH_MS;
        if (stale) {
            try {
                byte[] cb = download(CERT_URL), kb = download(KEY_URL);
                if (cb.length > 100 && kb.length > 100) {
                    write(cert, cb);
                    write(key, kb);
                    AaLink.log("HTTPS : certificat téléchargé");
                }
            } catch (Exception e) {
                AaLink.log("HTTPS : téléchargement du certificat impossible (" + e.getMessage() + ")");
            }
        }
        if (!cert.exists() || !key.exists()) return null;
        try {
            String cp = new String(Files.readAllBytes(cert.toPath()), StandardCharsets.US_ASCII);
            String kp = new String(Files.readAllBytes(key.toPath()), StandardCharsets.US_ASCII);
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            List<Certificate> chain = new ArrayList<>();
            for (byte[] der : blocks(cp, "CERTIFICATE"))
                chain.add(cf.generateCertificate(new ByteArrayInputStream(der)));
            PrivateKey pk = privateKey(kp);
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            ks.setKeyEntry("carx", pk, new char[0], chain.toArray(new Certificate[0]));
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, new char[0]);
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(kmf.getKeyManagers(), null, null);
            return ctx;
        } catch (Exception e) {
            AaLink.log("HTTPS : certificat illisible (" + e.getClass().getSimpleName() + " " + e.getMessage() + ")");
            cert.delete();
            return null;
        }
    }

    private static byte[] download(String u) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(8000);
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            return bo.toByteArray();
        } finally {
            h.disconnect();
        }
    }

    private static void write(File f, byte[] b) throws Exception {
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(b); }
    }

    private static List<byte[]> blocks(String pem, String type) {
        List<byte[]> r = new ArrayList<>();
        String begin = "-----BEGIN " + type + "-----", end = "-----END " + type + "-----";
        int i = 0;
        while ((i = pem.indexOf(begin, i)) >= 0) {
            int j = pem.indexOf(end, i);
            if (j < 0) break;
            r.add(Base64.getMimeDecoder().decode(pem.substring(i + begin.length(), j)));
            i = j + end.length();
        }
        return r;
    }

    /** Clé privée PKCS#8, RSA (PKCS#1) ou EC (SEC1). */
    private static PrivateKey privateKey(String pem) throws Exception {
        List<byte[]> b;
        if (!(b = blocks(pem, "PRIVATE KEY")).isEmpty()) {
            byte[] d = b.get(0);
            try { return KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(d)); }
            catch (Exception e) { return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(d)); }
        }
        if (!(b = blocks(pem, "RSA PRIVATE KEY")).isEmpty()) {
            byte[] alg = hex("300d06092a864886f70d0101010500");
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs8(alg, b.get(0))));
        }
        if (!(b = blocks(pem, "EC PRIVATE KEY")).isEmpty()) {
            byte[] sec1 = b.get(0);
            String curve = hex(sec1).contains("06052b81040022") ? "06052b81040022" : "06082a8648ce3d030107"; // P-384 ou P-256
            byte[] alg = der(0x30, concat(hex("06072a8648ce3d0201"), hex(curve)));
            return KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(pkcs8(alg, sec1)));
        }
        throw new IllegalArgumentException("clé non reconnue");
    }

    private static byte[] pkcs8(byte[] alg, byte[] key) {
        return der(0x30, concat(hex("020100"), alg, der(0x04, key)));
    }

    private static byte[] der(int tag, byte[] v) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(tag);
        int n = v.length;
        if (n < 128) o.write(n);
        else if (n < 256) { o.write(0x81); o.write(n); }
        else { o.write(0x82); o.write(n >> 8); o.write(n & 0xff); }
        o.write(v, 0, n);
        return o.toByteArray();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) o.write(p, 0, p.length);
        return o.toByteArray();
    }

    private static byte[] hex(String h) {
        byte[] r = new byte[h.length() / 2];
        for (int i = 0; i < r.length; i++) r[i] = (byte) Integer.parseInt(h.substring(2 * i, 2 * i + 2), 16);
        return r;
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
