package fr.seb.pixeb;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;

import java.util.Calendar;
import java.util.TimeZone;

/** Jour ou nuit selon le lever et le coucher du soleil (position approximative du téléphone, sinon Paris). */
final class Sun {

    private Sun() { }

    static boolean isNight(Context c) {
        double lat = 48.85, lon = 2.35;
        try {
            if (c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                LocationManager lm = c.getSystemService(LocationManager.class);
                Location best = null;
                for (String p : new String[]{LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER}) {
                    Location l = lm.getLastKnownLocation(p);
                    if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                }
                if (best != null) { lat = best.getLatitude(); lon = best.getLongitude(); }
            }
        } catch (Exception ignored) { }

        Calendar u = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        int day = u.get(Calendar.DAY_OF_YEAR);
        double nowMin = u.get(Calendar.HOUR_OF_DAY) * 60 + u.get(Calendar.MINUTE);
        double g = 2 * Math.PI / 365 * (day - 1 + (u.get(Calendar.HOUR_OF_DAY) - 12) / 24.0);
        double eq = 229.18 * (0.000075 + 0.001868 * Math.cos(g) - 0.032077 * Math.sin(g)
                - 0.014615 * Math.cos(2 * g) - 0.040849 * Math.sin(2 * g));
        double decl = 0.006918 - 0.399912 * Math.cos(g) + 0.070257 * Math.sin(g) - 0.006758 * Math.cos(2 * g)
                + 0.000907 * Math.sin(2 * g) - 0.002697 * Math.cos(3 * g) + 0.00148 * Math.sin(3 * g);
        double la = Math.toRadians(lat);
        double cosHa = Math.cos(Math.toRadians(90.833)) / (Math.cos(la) * Math.cos(decl)) - Math.tan(la) * Math.tan(decl);
        if (cosHa > 1) return true;   // nuit polaire
        if (cosHa < -1) return false; // jour polaire
        double ha = Math.toDegrees(Math.acos(cosHa));
        double rise = 720 - 4 * (lon + ha) - eq, set = 720 - 4 * (lon - ha) - eq;
        rise = ((rise % 1440) + 1440) % 1440;
        set = ((set % 1440) + 1440) % 1440;
        return rise < set ? (nowMin < rise || nowMin > set) : (nowMin > set && nowMin < rise);
    }
}
