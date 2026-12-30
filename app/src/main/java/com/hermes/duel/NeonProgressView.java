package com.hermes.duel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

/**
 * Neon progress bar used by the in-app update screen: a rounded track, a cyan→magenta gradient
 * fill with a soft glow, and the percentage drawn in the middle.
 */
public class NeonProgressView extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private int progress = 0;

    public NeonProgressView(Context ctx) {
        super(ctx);
        tp.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        tp.setTextAlign(Paint.Align.CENTER);
    }

    public void setProgress(int pct) {
        int v = Math.max(0, Math.min(100, pct));
        if (v != progress) {
            progress = v;
            invalidate();
        }
    }

    public int getProgress() { return progress; }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        float barH = Math.min(h * 0.42f, w * 0.11f);
        float top = h * 0.5f - barH / 2f;
        float rad = barH / 2f;
        float inset = barH * 0.6f;

        // track
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x14FFFFFF);
        rect.set(inset, top, w - inset, top + barH);
        c.drawRoundRect(rect, rad, rad, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(barH * 0.07f);
        p.setColor(0x3335F0FF);
        c.drawRoundRect(rect, rad, rad, p);

        // fill
        float fillW = (w - 2 * inset) * progress / 100f;
        if (fillW > 0.5f) {
            float left = inset;
            float right = inset + Math.max(fillW, barH);
            // glow first, with no shader: setColor() is ignored while a shader is installed, so
            // drawing the glow after setShader() painted a second solid gradient instead of a glow
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
            p.setColor(0x3335F0FF);
            rect.set(left - 1, top - barH * 0.16f, right + 1, top + barH + barH * 0.16f);
            c.drawRoundRect(rect, rad, rad, p);
            // gradient fill
            p.setShader(new LinearGradient(left, 0, right, 0,
                    new int[]{0xFF35F0FF, 0xFFFF3FA4}, null, Shader.TileMode.CLAMP));
            rect.set(left, top, right, top + barH);
            c.drawRoundRect(rect, rad, rad, p);
            p.setShader(null);
            // highlight
            p.setColor(0x40FFFFFF);
            rect.set(left + barH * 0.3f, top + barH * 0.16f, right - barH * 0.3f, top + barH * 0.42f);
            c.drawRoundRect(rect, barH * 0.13f, barH * 0.13f, p);
        }

        // percentage
        tp.setTextSize(barH * 0.78f);
        tp.setColor(0xFFFFFFFF);
        c.drawText(progress + "%", w / 2f, top + barH * 0.68f, tp);
    }
}
