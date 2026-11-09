package com.jk.bletest;

import android.content.Context;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/** 苹果液态玻璃（Liquid Glass）风格素材与动画工具 */
public class GlassUi {

    public static float density(Context c) {
        return c.getResources().getDisplayMetrics().density;
    }

    public static int dp(Context c, float v) {
        return (int) (v * density(c) + 0.5f);
    }

    /**
     * 给卡片套用「圆角轮廓 + 柔和阴影」。
     * LayerDrawable 背景无法让系统推导圆角 outline，必须手动指定，
     * 否则 elevation 阴影会是矩形，视觉上就像被切掉一样。
     */
    public static void applyShadow(final View v, final float radiusDp, float elevationDp) {
        final Context c = v.getContext();
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline o) {
                int w = view.getWidth();
                int h = view.getHeight();
                if (w <= 0 || h <= 0) {
                    o.setRoundRect(0, 0, Math.max(w, 1), Math.max(h, 1), dp(c, radiusDp));
                    return;
                }
                o.setRoundRect(0, 0, w, h, dp(c, radiusDp));
            }
        });
        v.setClipToOutline(false);
        v.setElevation(dp(c, elevationDp));
        if (Build.VERSION.SDK_INT >= 28) {
            // 让阴影更接近 iOS 的柔和灰，而不是纯黑
            v.setOutlineAmbientShadowColor(0x1A0F172A);
            v.setOutlineSpotShadowColor(0x260F172A);
        }
    }

    /** 玻璃卡片：三层叠加（底色 + 顶部高光 + 内描边） */
    public static Drawable card(Context c, float radiusDp) {
        return card(c, radiusDp, 0xF2FFFFFF);
    }

    public static Drawable card(Context c, float radiusDp, int baseColor) {
        float r = dp(c, radiusDp);

        GradientDrawable base = new GradientDrawable();
        base.setShape(GradientDrawable.RECTANGLE);
        base.setCornerRadius(r);
        base.setColor(baseColor);

        // 顶部高光（模拟玻璃折射的镜面反射）
        GradientDrawable hl = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x5AFFFFFF, 0x14FFFFFF, 0x00FFFFFF});
        hl.setShape(GradientDrawable.RECTANGLE);
        hl.setCornerRadius(r);

        // 内描边（玻璃边缘亮线）
        GradientDrawable stroke = new GradientDrawable();
        stroke.setShape(GradientDrawable.RECTANGLE);
        stroke.setCornerRadius(r);
        stroke.setColor(0x00000000);
        stroke.setStroke(Math.max(1, dp(c, 1f)), 0x88FFFFFF);

        return new LayerDrawable(new Drawable[]{base, hl, stroke});
    }

    /** 圆形玻璃按钮 */
    public static Drawable circle(Context c, int sizePx) {
        GradientDrawable base = new GradientDrawable();
        base.setShape(GradientDrawable.OVAL);
        base.setColor(0xF5FFFFFF);

        GradientDrawable hl = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x66FFFFFF, 0x10FFFFFF, 0x00FFFFFF});
        hl.setShape(GradientDrawable.OVAL);

        GradientDrawable stroke = new GradientDrawable();
        stroke.setShape(GradientDrawable.OVAL);
        stroke.setColor(0x00000000);
        stroke.setStroke(Math.max(1, dp(c, 1f)), 0x99FFFFFF);

        LayerDrawable ld = new LayerDrawable(new Drawable[]{base, hl, stroke});
        return ld;
    }

    /** 底栏叠加层：只有高光和描边（不带底色），压在模糊背板上 */
    public static Drawable tabBarOverlay(Context c) {
        GradientDrawable hl = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x3CFFFFFF, 0x08FFFFFF, 0x00FFFFFF});
        hl.setShape(GradientDrawable.RECTANGLE);
        hl.setCornerRadius(dp(c, 30));

        GradientDrawable stroke = new GradientDrawable();
        stroke.setShape(GradientDrawable.RECTANGLE);
        stroke.setCornerRadius(dp(c, 30));
        stroke.setColor(0x00000000);
        stroke.setStroke(Math.max(1, dp(c, 1f)), 0xC8FFFFFF);

        return new LayerDrawable(new Drawable[]{hl, stroke});
    }

    /** 底栏玻璃背景（较实的半透明，内容只是隐约透出） */
    public static Drawable tabBar(Context c) {
        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xE6FFFFFF, 0xDCEDF1F7});
        base.setShape(GradientDrawable.RECTANGLE);
        base.setCornerRadius(dp(c, 30));

        // 轻微压暗层：白底卡片透上来时能看出"下面有东西"
        GradientDrawable dim = new GradientDrawable();
        dim.setShape(GradientDrawable.RECTANGLE);
        dim.setCornerRadius(dp(c, 30));
        dim.setColor(0x080F172A);

        GradientDrawable hl = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x58FFFFFF, 0x00FFFFFF});
        hl.setShape(GradientDrawable.RECTANGLE);
        hl.setCornerRadius(dp(c, 30));

        GradientDrawable stroke = new GradientDrawable();
        stroke.setShape(GradientDrawable.RECTANGLE);
        stroke.setCornerRadius(dp(c, 30));
        stroke.setColor(0x00000000);
        stroke.setStroke(Math.max(1, dp(c, 1f)), 0xC8FFFFFF);

        return new LayerDrawable(new Drawable[]{base, dim, hl, stroke});
    }

    /** 选中胶囊（底栏高亮） */
    public static Drawable pill(Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(c, 22));
        g.setColor(0x1A2E7CF6);
        return g;
    }

    /** 卡片逐个缩放进入 */
    public static void staggerIn(View v, int index) {
        v.setAlpha(0f);
        v.setScaleX(0.86f);
        v.setScaleY(0.86f);
        v.setTranslationY(dp(v.getContext(), 14));
        v.animate()
                .alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setStartDelay(index * 55L)
                .setDuration(430)
                .setInterpolator(new OvershootInterpolator(0.85f))
                .start();
    }

    /**
     * 刷新按钮：持续旋转（扫描期间一直转）。
     * 负角度 = 逆时针，与图标箭头的指向一致。
     */
    public static android.animation.ObjectAnimator spinForever(View v) {
        android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofFloat(
                v, "rotation", 0f, -360f);
        a.setDuration(900);
        a.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        a.setInterpolator(new android.view.animation.LinearInterpolator());
        a.start();
        return a;
    }

    /**
     * 停止旋转：不硬复位，而是从当前角度减速滑行到「最近的整圈位置」，
     * 最多再转 180°，视觉上像转着转着自己收住。
     */
    public static void stopSpin(final View v, android.animation.ObjectAnimator anim) {
        if (anim != null) {
            try { anim.cancel(); } catch (Exception ignored) { }
        }
        if (v == null) return;
        v.animate().cancel();

        float cur = v.getRotation();
        // 归一化到 [-360, 0]
        float norm = cur % 360f;
        if (norm > 0f) norm -= 360f;

        // 回退到 0 与前进到 -360，取更近的那个（最多 180°）
        float toZero = Math.abs(norm);
        float toNext = 360f - Math.abs(norm);
        float target = (toNext <= toZero) ? -360f : 0f;
        float remain = Math.abs(target - norm);

        v.setRotation(norm);
        v.animate()
                .rotation(target)
                .setDuration((long) (170 + remain * 1.25f))
                .setInterpolator(new DecelerateInterpolator(2.4f))
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        v.setRotation(0f);
                    }
                })
                .start();
    }

    /** 立即复位（退出页面等场景用） */
    public static void stopSpinNow(View v, android.animation.ObjectAnimator anim) {
        if (anim != null) {
            try { anim.cancel(); } catch (Exception ignored) { }
        }
        if (v != null) {
            v.animate().cancel();
            v.setRotation(0f);
        }
    }

    /** 按压反馈（液态玻璃的"挤压"感） */
    public static void pressFeedback(final View v) {
        v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90)
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(220)
                                .setInterpolator(new OvershootInterpolator(1.6f)).start();
                    }
                }).start();
    }

    /** 页面切换淡入 */
    public static void pageIn(View v, boolean fromRight) {
        v.setAlpha(0f);
        v.setTranslationX(dp(v.getContext(), fromRight ? 24 : -24));
        v.animate().alpha(1f).translationX(0f)
                .setDuration(260).setInterpolator(new DecelerateInterpolator()).start();
    }
}
