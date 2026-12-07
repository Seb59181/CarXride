package fr.seb.pixeb;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;
import rikka.shizuku.SystemServiceHelper;

/**
 * Allume ou éteint le partage de connexion Wi-Fi avec Shizuku.
 * Android réserve cette fonction au système : Shizuku nous prête les droits du « débogage » (shell),
 * et on appelle directement le service « tethering » d'Android, comme le fait Tasker Settings.
 */
final class Hotspot {

    private Hotspot() { }

    static final String SHIZUKU_PKG = "moe.shizuku.privileged.api";
    private static final String SHELL = "com.android.shell";
    private static final int TETHERING_WIFI = 0;

    // ------------------------------------------------------------------ état de Shizuku

    static boolean installed(Context c) {
        try {
            c.getPackageManager().getPackageInfo(SHIZUKU_PKG, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean running() {
        try { return Shizuku.pingBinder(); } catch (Throwable t) { return false; }
    }

    static boolean permitted() {
        try {
            return running() && !Shizuku.isPreV11()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    static void requestPermission() {
        try { Shizuku.requestPermission(42); } catch (Throwable ignored) { }
    }

    /** Texte d'état pour Paramètres. */
    static String state(Context c) {
        if (!installed(c)) return "Shizuku n'est pas installé";
        if (!running()) return "Shizuku est installé mais arrêté : ouvre-le et démarre-le";
        if (!permitted()) return "CarXride n'est pas encore autorisé dans Shizuku";
        return "Prêt";
    }

    // ------------------------------------------------------------------ marche / arrêt

    /** Allume (true) ou éteint (false) le partage de connexion. À appeler hors du fil principal. */
    static boolean set(Context c, boolean on) {
        // Le lien avec Shizuku peut arriver une à deux secondes après le démarrage de l'appli
        for (int i = 0; i < 25 && !running(); i++) sleep(200);
        if (!permitted()) {
            AaLink.log("partage de connexion : " + state(c));
            return false;
        }
        if (on && PixebService.hotspotOn()) return true;
        try {
            org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("Landroid/net/");
        } catch (Throwable ignored) { }
        try {
            IBinder svc = SystemServiceHelper.getSystemService("tethering");
            if (svc == null) throw new IllegalStateException("service « tethering » introuvable");
            Class<?> stub = Class.forName("android.net.ITetheringConnector$Stub");
            Object conn = stub.getMethod("asInterface", IBinder.class).invoke(null, new ShizukuBinderWrapper(svc));

            Result res = new Result();
            Object listener = res.listener();
            boolean called = on ? start(conn, listener) : stop(conn, listener);
            if (!called) throw new IllegalStateException("aucune méthode compatible avec cette version d'Android");
            Integer code = res.await();
            boolean ok = code == null || code == 0;
            AaLink.log("partage de connexion " + (on ? "allumé" : "éteint") + " par Shizuku"
                    + (code == null ? " (sans réponse)" : ok ? "" : " — erreur " + code));
            return ok;
        } catch (Throwable t) {
            Throwable e = t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
            AaLink.log("partage de connexion : échec " + e.getClass().getSimpleName() + " " + e.getMessage());
            return false;
        }
    }

    /** Essaie les différentes formes de startTethering selon la version d'Android. */
    private static boolean start(Object conn, Object listener) throws Exception {
        Object parcel = requestParcel();
        for (Method m : conn.getClass().getMethods()) {
            if (!m.getName().equals("startTethering")) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 4 && parcel != null && p[0].isInstance(parcel) && p[1] == String.class) {
                m.invoke(conn, parcel, SHELL, null, listener);
                return true;
            }
        }
        for (Method m : conn.getClass().getMethods()) {
            if (!m.getName().equals("startTethering")) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 3 && parcel != null && p[0].isInstance(parcel) && p[1] == String.class) {
                m.invoke(conn, parcel, SHELL, listener);
                return true;
            }
        }
        return false;
    }

    private static boolean stop(Object conn, Object listener) throws Exception {
        for (Method m : conn.getClass().getMethods()) {
            if (!m.getName().equals("stopTethering")) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 4 && p[0] == int.class && p[1] == String.class) {
                m.invoke(conn, TETHERING_WIFI, SHELL, null, listener);
                return true;
            }
        }
        for (Method m : conn.getClass().getMethods()) {
            if (!m.getName().equals("stopTethering")) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 3 && p[0] == int.class && p[1] == String.class) {
                m.invoke(conn, TETHERING_WIFI, SHELL, listener);
                return true;
            }
        }
        return false;
    }

    /** Demande de partage Wi-Fi, construite comme le fait Android (TetheringRequest.Builder). */
    private static Object requestParcel() {
        try {
            Class<?> builder = Class.forName("android.net.TetheringManager$TetheringRequest$Builder");
            Object b = builder.getConstructor(int.class).newInstance(TETHERING_WIFI);
            Object req = builder.getMethod("build").invoke(b);
            return req.getClass().getMethod("getParcel").invoke(req);
        } catch (Throwable t) {
            // Repli : on remplit le parcel nous-mêmes
            try {
                Class<?> pc = Class.forName("android.net.TetheringRequestParcel");
                Object p = pc.getConstructor().newInstance();
                setField(p, "tetheringType", TETHERING_WIFI);
                setField(p, "showProvisioningUi", true);
                setField(p, "connectivityScope", 1);
                return p;
            } catch (Throwable t2) {
                AaLink.log("partage de connexion : demande impossible " + t2.getMessage());
                return null;
            }
        }
    }

    private static void setField(Object o, String name, Object v) {
        try { o.getClass().getField(name).set(o, v); } catch (Throwable ignored) { }
    }

    /** Reçoit le code de résultat d'Android (0 = réussi). */
    private static final class Result {
        private final CountDownLatch done = new CountDownLatch(1);
        private volatile Integer code;

        private final Binder binder = new Binder() {
            @Override
            protected boolean onTransact(int c, Parcel data, Parcel reply, int flags) {
                if (c == FIRST_CALL_TRANSACTION) {
                    try {
                        data.enforceInterface("android.net.IIntResultListener");
                        code = data.readInt();
                    } catch (Throwable ignored) { }
                    done.countDown();
                    return true;
                }
                try { return super.onTransact(c, data, reply, flags); } catch (Exception e) { return false; }
            }
        };

        /** Objet du type IIntResultListener attendu par Android, qui renvoie vers notre Binder. */
        Object listener() throws Exception {
            Class<?> itf = Class.forName("android.net.IIntResultListener");
            return Proxy.newProxyInstance(itf.getClassLoader(), new Class<?>[]{itf}, (proxy, m, args) -> {
                switch (m.getName()) {
                    case "asBinder": return binder;
                    case "onResult":
                        code = (Integer) args[0];
                        done.countDown();
                        return null;
                    case "hashCode": return System.identityHashCode(proxy);
                    case "equals": return proxy == args[0];
                    case "toString": return "CarXrideResult";
                    default: return null;
                }
            });
        }

        Integer await() {
            try { done.await(6, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            return code;
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }
}
