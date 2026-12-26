package fr.seb.pixeb;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Icônes au trait de la barre du bas : 0 = accueil, 1 = notice, 2 = paramètres. Dessinées sur une grille de 24. */
public class NavIcon extends View {

    private final int kind;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public NavIcon(Context c, int kind) {
        super(c);
        this.kind = kind;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        if (kind == 0) {
            float[] h = {4, 11, 12, 4, 20, 11, 20, 20, 15, 20, 15, 14, 9, 14, 9, 20, 4, 20};
            path.moveTo(h[0], h[1]);
            for (int i = 2; i < h.length; i += 2) path.lineTo(h[i], h[i + 1]);
            path.close();
        } else if (kind == 1) {
            path.moveTo(12, 6);
            path.cubicTo(10, 4.5f, 7, 4, 4, 4);
            path.lineTo(4, 18);
            path.cubicTo(7, 18, 10, 18.5f, 12, 20);
            path.cubicTo(14, 18.5f, 17, 18, 20, 18);
            path.lineTo(20, 4);
            path.cubicTo(17, 4, 14, 4.5f, 12, 6);
            path.lineTo(12, 20);
        }
    }

    void setColor(int color) {
        p.setColor(color);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float k = Math.min(getWidth(), getHeight()) / 24f;
        c.save();
        c.scale(k, k);
        if (kind < 2) c.drawPath(path, p);
        else {
            c.drawLine(4, 7, 13, 7, p);
            c.drawLine(19, 7, 20, 7, p);
            c.drawCircle(16, 7, 3, p);
            c.drawLine(4, 17, 5, 17, p);
            c.drawLine(11, 17, 20, 17, p);
            c.drawCircle(8, 17, 3, p);
        }
        c.restore();
    }
}
