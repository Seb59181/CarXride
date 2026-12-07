package fr.seb.pixeb;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * Voiture vue de dessus (avant en haut).
 * État 0 : rien d'activé → grise et éteinte.
 * État 1 : prêt → couleurs normales.
 * État 2 : relié à Android Auto → écran central allumé.
 * État 3 : le navigateur de la voiture affiche l'image → écran, phares et feux arrière allumés.
 */
public class CarView extends View {

    private final Bitmap car;
    private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dst = new RectF();
    private final ColorMatrixColorFilter grey;
    private int state = -1;
    private long t0 = System.currentTimeMillis();

    // Positions relatives à l'image (0..1)
    private static final float[][] HEAD = {{0.125f, 0.097f}, {0.875f, 0.097f}};
    private static final float[][] TAIL = {{0.15f, 0.91f}, {0.85f, 0.91f}};
    private static final float[] SCREEN = {0.507f, 0.355f};

    public CarView(Context c) {
        super(c);
        car = BitmapFactory.decodeResource(c.getResources(), R.drawable.car_top);
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(0);
        ColorMatrix dim = new ColorMatrix(new float[]{
                0.55f, 0, 0, 0, 0,
                0, 0.55f, 0, 0, 0,
                0, 0, 0.6f, 0, 0,
                0, 0, 0, 0.85f, 0});
        m.postConcat(dim);
        grey = new ColorMatrixColorFilter(m);
        setState(0);
    }

    public void setState(int s) {
        if (s == state) return;
        if (s >= 2 && state < 2) t0 = System.currentTimeMillis();
        state = s;
        img.setColorFilter(s == 0 ? grey : null);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        float sc = Math.min((float) w / car.getWidth(), (float) h / car.getHeight());
        float bw = car.getWidth() * sc, bh = car.getHeight() * sc;
        dst.set((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2);

        if (state == 3) {
            // faisceaux des phares devant la voiture
            for (float[] p : HEAD) spot(c, p, bw * 0.30f, Color.argb(70, 180, 230, 255), 0, -bw * 0.18f);
        }
        c.drawBitmap(car, null, dst, img);
        if (state < 2) return;

        float k = (float) ((System.currentTimeMillis() - t0) % 2400) / 2400f;
        float pulse = 0.75f + 0.25f * (float) Math.sin(k * Math.PI * 2);
        spot(c, SCREEN, bw * 0.16f * pulse, Color.argb((int) (200 * pulse), 34, 211, 238), 0, 0);
        spot(c, SCREEN, bw * 0.05f, Color.argb(255, 200, 250, 255), 0, 0);
        postInvalidateOnAnimation();
        if (state < 3) return;
        for (float[] p : HEAD) {
            spot(c, p, bw * 0.12f, Color.argb(230, 235, 248, 255), 0, 0);
            spot(c, p, bw * 0.05f, Color.argb(255, 255, 255, 255), 0, 0);
        }
        for (float[] p : TAIL) {
            spot(c, p, bw * 0.12f, Color.argb(220, 255, 40, 50), 0, 0);
            spot(c, p, bw * 0.045f, Color.argb(255, 255, 120, 120), 0, 0);
        }
    }

    private void spot(Canvas c, float[] p, float r, int color, float dx, float dy) {
        float x = dst.left + p[0] * dst.width() + dx, y = dst.top + p[1] * dst.height() + dy;
        if (r < 1) return;
        glow.setShader(new RadialGradient(x, y, r, color, color & 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r, glow);
    }
}
