package com.jk.bletest;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** 自绘刷新图标：圆弧 + 切线方向箭头，避免字体符号重心偏移 */
public class RefreshIconView extends View {

    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int tint = 0xFF2E7CF6;

    private static final float START = 55f;    // 起始角
    private static final float SWEEP = 285f;   // 弧长（留 75° 缺口）

    public RefreshIconView(Context c) {
        super(c);
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setStrokeWidth(GlassUi.dp(c, 2.4f));
        arcPaint.setColor(tint);
        arrowPaint.setStyle(Paint.Style.FILL);
        arrowPaint.setColor(tint);
        setWillNotDraw(false);
    }

    public void setTint(int color) {
        tint = color;
        arcPaint.setColor(color);
        arrowPaint.setColor(color);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f;
        float cy = h / 2f;
        float r = Math.min(w, h) * 0.25f;
        RectF oval = new RectF(cx - r, cy - r, cx + r, cy + r);

        canvas.drawArc(oval, START, SWEEP, false, arcPaint);

        // 箭头画在起点处，指向逆时针（即弧线"退回"方向）
        double rad = Math.toRadians(START);
        float px = cx + r * (float) Math.cos(rad);
        float py = cy + r * (float) Math.sin(rad);

        float len = GlassUi.dp(getContext(), 6.5f);
        float half = GlassUi.dp(getContext(), 4.2f);

        // 反切向（逆时针方向）
        float tx = (float) Math.sin(rad) * len;
        float ty = (float) -Math.cos(rad) * len;
        // 法向
        float nx = (float) Math.cos(rad) * half;
        float ny = (float) Math.sin(rad) * half;

        Path p = new Path();
        p.moveTo(px + tx, py + ty);
        p.lineTo(px + nx, py + ny);
        p.lineTo(px - nx, py - ny);
        p.close();
        canvas.drawPath(p, arrowPaint);
    }
}
