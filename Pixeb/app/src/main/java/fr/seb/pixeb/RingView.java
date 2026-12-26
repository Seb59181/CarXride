package fr.seb.pixeb;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Anneau de l'accueil : la voiture au centre, et un arc par liaison
 * (en haut à gauche le partage, en haut à droite Android Auto, en bas la voiture).
 */
public class RingView extends FrameLayout {

    static final int OK = 0xFF34E0A1, TODO = 0xFFFFB454, OFF = 0xFF222A33;
    // Départ et longueur de chaque arc, en degrés (0 = à droite, sens horaire)
    private static final float[][] ARCS = {{156, 106}, {278, 106}, {38.5f, 103}};

    private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final int[] shown = {OFF, OFF, OFF}, target = {OFF, OFF, OFF};
    private final ValueAnimator[] anims = new ValueAnimator[3];
    private final View car;

    public RingView(Context c, View car) {
        super(c);
        this.car = car;
        setWillNotDraw(false);
        disc.setColor(0xFF11161C);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        addView(car);
    }

    /** Couleur de l'arc i ; le changement se fait en fondu. */
    void setArc(int i, int color) {
        if (target[i] == color) return;
        target[i] = color;
        if (anims[i] != null) anims[i].cancel();
        ValueAnimator a = ValueAnimator.ofObject(new ArgbEvaluator(), shown[i], color);
        a.setDuration(350);
        a.addUpdateListener(v -> {
            shown[i] = (Integer) v.getAnimatedValue();
            invalidate();
        });
        anims[i] = a;
        a.start();
    }

    private float side(int w, int h) {
        return Math.min(Math.min(w, h), 330 * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws);
        int h = MeasureSpec.getMode(hs) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(hs)
                : Math.round(200 * getResources().getDisplayMetrics().density);
        setMeasuredDimension(w, h);
        float s = side(w, h);
        car.measure(MeasureSpec.makeMeasureSpec(Math.round(s * 0.5f), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.round(s * 0.69f), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int x = (r - l - car.getMeasuredWidth()) / 2, y = (b - t - car.getMeasuredHeight()) / 2;
        car.layout(x, y, x + car.getMeasuredWidth(), y + car.getMeasuredHeight());
    }

    @Override
    protected void onDraw(Canvas c) {
        float s = side(getWidth(), getHeight()), cx = getWidth() / 2f, cy = getHeight() / 2f;
        c.drawCircle(cx, cy, s * 0.38f, disc);
        float w = s * 0.045f, r = s / 2f - w;
        line.setStrokeWidth(w);
        box.set(cx - r, cy - r, cx + r, cy + r);
        for (int i = 0; i < 3; i++) {
            line.setColor(shown[i]);
            c.drawArc(box, ARCS[i][0], ARCS[i][1], false, line);
        }
    }
}
