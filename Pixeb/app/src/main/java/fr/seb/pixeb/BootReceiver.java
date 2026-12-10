package fr.seb.pixeb;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Après un redémarrage du téléphone : rappel de relancer le serveur de l'unité principale d'Android Auto. */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent i) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) return;
        // Utile seulement si CarXride passe par le serveur de l'unité principale (pas en mode sans fil)
        android.content.SharedPreferences sp = c.getSharedPreferences("pixeb", Context.MODE_PRIVATE);
        String mode = sp.getString("aa_mode", "auto");
        if (!mode.equals("server") && !"serveur".equals(sp.getString("last_transport", ""))) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("carx_rappel", "Rappels", NotificationManager.IMPORTANCE_DEFAULT));
        Intent aa = c.getPackageManager().getLaunchIntentForPackage("com.google.android.projection.gearhead");
        if (aa == null) aa = new Intent(c, MainActivity.class);
        aa.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, 3, aa, PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, "carx_rappel")
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("CarXride : relance Android Auto")
                .setContentText("Le téléphone a redémarré : menu ⋮ → « Démarrer le serveur de l'unité principale ».")
                .setStyle(new Notification.BigTextStyle().bigText(
                        "Le téléphone a redémarré. Dans Android Auto, menu ⋮ → « Démarrer le serveur de l'unité principale » avant de partir."))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        nm.notify(4, n);
    }
}
