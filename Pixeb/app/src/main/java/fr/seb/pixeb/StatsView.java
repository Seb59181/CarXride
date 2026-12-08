package fr.seb.pixeb;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/** Graphique en barres : temps de conduite des 8 dernières semaines (la plus récente à droite). */
public class StatsView extends View {

    private long[] weeks = new long[8];
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint empty = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    public StatsView(Context c) {
        super(c);
        empty.setColor(Color.parseColor("#1E293B"));
        label.setColor(Color.parseColor("#64748B"));
        label.setTextAlign(Paint.Align.CENTER);
        label.setTextSize(10 * c.getResources().getDisplayMetrics().scaledDensity);
    }

    void setWeeks(long[] w) {
        weeks = w;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int n = weeks.length;
        float w = getWidth(), h = getHeight(), lh = label.getTextSize() * 1.6f;
        float gap = w * 0.03f, bw = (w - gap * (n - 1)) / n, top = 4, bottom = h - lh;
        long max = 1;
        for (long v : weeks) max = Math.max(max, v);
        bar.setShader(new LinearGradient(0, top, 0, bottom,
                Color.parseColor("#22D3EE"), Color.parseColor("#6366F1"), Shader.TileMode.CLAMP));
        float rad = bw * 0.25f;
        for (int i = 0; i < n; i++) {
            float x = i * (bw + gap);
            r.set(x, top, x + bw, bottom);
            c.drawRoundRect(r, rad, rad, empty);
            if (weeks[i] > 0) {
                float hh = Math.max(rad * 2, (bottom - top) * weeks[i] / (float) max);
                r.set(x, bottom - hh, x + bw, bottom);
                c.drawRoundRect(r, rad, rad, bar);
            }
            String t = i == n - 1 ? "cette sem." : "-" + (n - 1 - i);
            c.drawText(t, x + bw / 2, h - label.getTextSize() * 0.3f, label);
        }
    }
}
