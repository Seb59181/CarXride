package fr.seb.pixeb;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/** Barre de progression de l'écran de démarrage : rail sombre, remplissage dégradé bleu/vert avec un point lumineux au bout. */
public class SplashBar extends View {

    private float progress = 0f;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    public SplashBar(Context c) {
        super(c);
        track.setColor(0x44A7C7E8);
        glow.setColor(0xFF9BF0FF);
    }

    public void setProgress(float p) {
        progress = Math.max(0f, Math.min(1f, p));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), rad = h / 2f;
        r.set(0, 0, w, h);
        c.drawRoundRect(r, rad, rad, track);
        float e = Math.max(h, w * progress);
        fill.setShader(new LinearGradient(0, 0, w, 0, 0xFF2F8CFF, 0xFF22E3A0, Shader.TileMode.CLAMP));
        r.set(0, 0, e, h);
        c.drawRoundRect(r, rad, rad, fill);
        glow.setAlpha(60);
        c.drawCircle(e - rad, rad, h * 1.1f, glow);
        glow.setAlpha(255);
        c.drawCircle(e - rad, rad, h * 0.38f, glow);
    }
}
