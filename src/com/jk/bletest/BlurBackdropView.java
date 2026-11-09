package com.jk.bletest;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;

/**
 * 液态玻璃背板：把「背后内容」做真·高斯模糊。
 *
 * API 31+ 走 RenderNode + RenderEffect（GPU 硬件高斯，质量最好、开销最小）；
 * 低版本降级为直接绘制（靠缩放带一点糊感）。
 */
public class BlurBackdropView extends View {

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final Rect srcRect = new Rect();
    private final Rect dstRect = new Rect();

    private Bitmap content;
    private RenderNode blurNode;
    private float blurRadiusPx = 22f;
    private float cornerR = 30f;

    public BlurBackdropView(Context c) {
        super(c);
        setWillNotDraw(false);
        paint.setDither(true);
    }

    public void setCornerRadius(float px) {
        cornerR = px;
        invalidate();
    }

    /** 模糊半径（像素），默认 22px ≈ 8dp */
    public void setBlurRadius(float px) {
        blurRadiusPx = px;
        if (blurNode != null && Build.VERSION.SDK_INT >= 31) {
            blurNode.setRenderEffect(RenderEffect.createBlurEffect(
                    blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP));
        }
        invalidate();
    }

    public boolean isHardwareBlur() {
        return Build.VERSION.SDK_INT >= 31;
    }

    public void setContent(Bitmap bmp) {
        if (bmp == null) return;
        Bitmap old = content;
        content = bmp;
        if (old != null && old != bmp && !old.isRecycled()) {
            old.recycle();
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        clipPath.reset();
        clipPath.addRoundRect(0, 0, w, h, cornerR, cornerR, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clipPath);

        if (content == null || content.isRecycled()) {
            paint.setShader(null);
            paint.setColor(0xB8FFFFFF);
            canvas.drawRect(0, 0, w, h, paint);
            canvas.restore();
            return;
        }

        srcRect.set(0, 0, content.getWidth(), content.getHeight());
        dstRect.set(0, 0, w, h);

        if (Build.VERSION.SDK_INT >= 31) {
            drawHardwareBlur(canvas, w, h);
        } else {
            paint.setShader(null);
            canvas.drawBitmap(content, srcRect, dstRect, paint);
        }

        // 边缘柔光（模拟玻璃的镜面反射），不做几何扭曲
        rimPaint.setShader(new RadialGradient(
                w / 2f, h / 2f, Math.max(w, h) * 0.72f,
                new int[]{0x00FFFFFF, 0x00FFFFFF, 0x1AFFFFFF},
                new float[]{0f, 0.68f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, rimPaint);

        canvas.restore();
    }

    private void drawHardwareBlur(Canvas canvas, int w, int h) {
        if (blurNode == null) {
            blurNode = new RenderNode("jk_backdrop");
            blurNode.setRenderEffect(RenderEffect.createBlurEffect(
                    blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP));
        }
        blurNode.setPosition(0, 0, w, h);
        android.graphics.RecordingCanvas rc = blurNode.beginRecording();
        paint.setShader(null);
        rc.drawBitmap(content, srcRect, dstRect, paint);
        blurNode.endRecording();
        canvas.drawRenderNode(blurNode);
    }
}
