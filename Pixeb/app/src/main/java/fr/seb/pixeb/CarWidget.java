package fr.seb.pixeb;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.widget.RemoteViews;

/** Widget d'écran d'accueil : état de CarXride et bouton marche/arrêt. */
public class CarWidget extends AppWidgetProvider {

    static final String STOP = "fr.seb.pixeb.WIDGET_STOP";

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        update(c);
    }

    @Override
    public void onReceive(Context c, Intent i) {
        if (STOP.equals(i.getAction())) {
            c.stopService(new Intent(c, PixebService.class));
            AaLink.log("Arrêt depuis le widget");
            return;
        }
        super.onReceive(c, i);
    }

    static void update(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m.getAppWidgetIds(new ComponentName(c, CarWidget.class));
            if (ids.length == 0) return;
            boolean run = PixebService.running, aa = PixebService.aaConnected, car = PixebService.clients > 0;
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_car);
            String state = !run ? "Arrêté" : car ? "Affiché dans la voiture" : aa ? "Connecté" : "Connexion…";
            int color = !run ? Color.parseColor("#F43F5E") : car ? Color.parseColor("#10B981")
                    : aa ? Color.parseColor("#22D3EE") : Color.parseColor("#FBBF24");
            v.setTextViewText(R.id.w_state, "● " + state);
            v.setTextColor(R.id.w_state, color);
            v.setTextViewText(R.id.w_btn, run ? "Arrêter" : "Démarrer");
            PendingIntent open = PendingIntent.getActivity(c, 10,
                    new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
            PendingIntent btn = run
                    ? PendingIntent.getBroadcast(c, 11, new Intent(c, CarWidget.class).setAction(STOP),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)
                    : PendingIntent.getActivity(c, 12, new Intent(c, MainActivity.class).putExtra("auto", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            v.setOnClickPendingIntent(R.id.w_root, open);
            v.setOnClickPendingIntent(R.id.w_btn, btn);
            m.updateAppWidget(ids, v);
        } catch (Exception ignored) { }
    }
}
