package fr.seb.pixeb;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Grande icône blanche des deux tuiles du haut : 0 = partage de connexion (Wi-Fi), 1 = Android Auto. */
public class TileIcon extends View {

    private final int kind;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();

    public TileIcon(Context c, int kind) {
        super(c);
        this.kind = kind;
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), s = Math.min(w, h), x0 = (w - s) / 2f, y0 = (h - s) / 2f;
        p.setColor(0xFFFFFFFF);
        if (kind == 0) {
            // Point + trois arcs
            float cx = x0 + s * 0.5f, cy = y0 + s * 0.84f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(s * 0.095f);
            float[] rad = {0.26f, 0.5f, 0.74f};
            for (float k : rad) {
                r.set(cx - s * k, cy - s * k, cx + s * k, cy + s * k);
                c.drawArc(r, 227f, 86f, false, p);
            }
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(cx, cy, s * 0.085f, p);
        } else {
            // Flèche d'Android Auto : pointe vers le haut, échancrée en bas
            p.setStyle(Paint.Style.FILL);
            p.setPathEffect(new CornerPathEffect(s * 0.06f));
            path.reset();
            path.moveTo(x0 + s * 0.50f, y0 + s * 0.06f);
            path.lineTo(x0 + s * 0.96f, y0 + s * 0.92f);
            path.lineTo(x0 + s * 0.50f, y0 + s * 0.64f);
            path.lineTo(x0 + s * 0.04f, y0 + s * 0.92f);
            path.close();
            c.drawPath(path, p);
            p.setPathEffect(null);
        }
    }
}
