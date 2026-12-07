package fr.seb.pixeb;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Tuile des réglages rapides : lance ou arrête CarXride. */
public class CarTile extends TileService {

    @Override
    public void onStartListening() {
        update();
    }

    @Override
    public void onClick() {
        if (PixebService.running) {
            stopService(new Intent(this, PixebService.class));
            AaLink.log("Arrêt depuis la tuile des réglages rapides");
        } else {
            // Ouvre CarXride une seconde (nécessaire pour le micro), qui démarre puis repasse en arrière-plan.
            Intent i = new Intent(this, MainActivity.class).putExtra("auto", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 5, i,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            } else {
                startActivityAndCollapse(i);
            }
        }
        update();
    }

    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        t.setState(PixebService.running ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= 29) t.setSubtitle(PixebService.running ? "Actif" : "Arrêté");
        t.updateTile();
    }
}
