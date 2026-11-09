package com.jk.bletest;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.le.ScanResult;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity implements BleManager.Listener {

    private static final int REQ_PERM = 1001;

    // 配色
    private static final int C_BG      = 0xFFF4F7FB;
    private static final int C_TEXT    = 0xFF16181D;
    private static final int C_SUB     = 0xFF8A9099;
    private static final int C_ACCENT  = 0xFF2E7CF6;
    private static final int C_GREEN   = 0xFF16A34A;
    private static final int C_RED     = 0xFFE5484D;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private BleManager ble;

    // 页面
    private FrameLayout host;
    private View pageConnect, pageData, pageLog;
    private LinearLayout tabBar;
    private final List<LinearLayout> tabItems = new ArrayList<LinearLayout>();
    private int curTab = 0;

    // 连接页
    private LinearLayout deviceList;
    private TextView tvConnectHint;
    private View btnRefresh;
    private android.animation.ObjectAnimator spinAnim;
    private final Map<String, View> cards = new LinkedHashMap<String, View>();
    private final Map<String, ScanResult> found = new LinkedHashMap<String, ScanResult>();
    private String connectedMac = "";
    private String connectedName = "";

    // 数据页
    private TextView tvVolt, tvCurr, tvSoc, tvSoh;
    // 其他信息字段
    private TextView tvPower, tvRemain, tvNominal, tvCycles, tvRuntime,
                     tvT1, tvT2, tvMos, tvChgMos, tvDisMos, tvBal, tvAlarm;
    // 设备信息字段
    private TextView tvDevModel, tvDevSw, tvDevSn, tvDevBrand, tvLinkPwd, tvSetPwd;
    private GridLayout gridCells, gridResist;
    private TextView tvCellsEmpty, tvResistEmpty;
    private TextView tvConnState;

    // 日志页
    private TextView tvLogBody;
    private ScrollView logScroll;
    private ScrollView dataScroll;   // 数据页滚动容器（供收缩动画的 ChangeScroll 用）
    private FrameLayout tabWrap;              // 底栏容器
    private BlurBackdropView blurBg;          // 底栏模糊背板
    private long lastBackdropMs = 0L;
    private volatile boolean firstBackdropDone = false;
    private volatile boolean hasData02 = false;   // 是否收到过 02 实时帧

    /** 滚动停止后的收尾刷新：保证最终画面一定是最新的 */
    private final Runnable settleBackdrop = new Runnable() {
        @Override public void run() {
            lastBackdropMs = 0L;
            refreshBackdrop();
        }
    };

    // ==================== 生命周期 ====================

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Logger.init(this);
        if (Build.VERSION.SDK_INT >= 21) {
            // 状态栏用透明（已验证在小米上生效）
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            // 导航栏：小米对 TRANSPARENT 支持不佳，直接刷成页面底色，视觉上等效沉浸
            getWindow().setNavigationBarColor(C_BG);
            getWindow().addFlags(
                    android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);

            // Android 11+ 强制边到边（小米对旧 FLAG_LAYOUT_HIDE_NAVIGATION 兼容差）
            if (Build.VERSION.SDK_INT >= 30) {
                getWindow().setDecorFitsSystemWindows(false);
            }

            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                      | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                      | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (Build.VERSION.SDK_INT >= 23) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            if (Build.VERSION.SDK_INT >= 26) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
        ble = new BleManager(this, this);
        buildRoot();
        requestPerms();
        Logger.i("APP", "启动 v2");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (ble != null) ble.disconnect();
    }

    // ==================== 根布局 ====================

    private void buildRoot() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(C_BG);
        // 沉浸式：背景铺满全屏（含系统栏区域），内容用 insets 避让
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets insets) {
                int top = insets.getSystemWindowInsetTop();
                int bottom = insets.getSystemWindowInsetBottom();
                v.setPadding(0, top, 0, bottom);
                return insets;
            }
        });

        host = new FrameLayout(this);
        host.setId(1001);
        // 页面容器铺满全屏（不再给底栏让位），内容才能滚到底栏背后透出来
        FrameLayout.LayoutParams lpHost = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        root.addView(host, lpHost);

        pageConnect = buildConnectPage();
        pageData = buildDataPage();
        pageLog = buildLogPage();
        host.addView(pageConnect);
        host.addView(pageData);
        host.addView(pageLog);
        pageData.setVisibility(View.GONE);
        pageLog.setVisibility(View.GONE);

        // 底栏：纯半透明玻璃（已移除背景模糊，延迟太高）
        tabBar = buildTabBar();
        FrameLayout.LayoutParams lpBar = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassUi.dp(this, 68));
        lpBar.gravity = Gravity.BOTTOM;
        lpBar.leftMargin = GlassUi.dp(this, 16);
        lpBar.rightMargin = GlassUi.dp(this, 16);
        lpBar.bottomMargin = GlassUi.dp(this, 14);
        tabBar.setBackground(GlassUi.tabBar(this));
        GlassUi.applyShadow(tabBar, 30, 10);
        root.addView(tabBar, lpBar);

        setContentView(root);
        switchTab(0, false);
        Logger.i("BLUR", "背景模糊已移除（半透明底栏模式）");
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // 窗口拿到焦点时 Surface 才真正就绪，这时才能 PixelCopy
        if (hasFocus && !firstBackdropDone && tabWrap != null) {
            firstBackdropDone = true;
            tabWrap.postDelayed(new Runnable() {
                @Override public void run() {
                    lastBackdropMs = 0L;
                    refreshBackdrop();
                }
            }, 120);
        }
    }

    // ==================== 底栏背景模糊 ====================

    /**
     * 截取底栏「背后」的内容并模糊。
     *
     * 不用 PixelCopy —— 小米的窗口拿不到 backing surface。
     * 改成把页面容器 host 直接软件绘制到 Bitmap（host 在底栏下层，
     * 天然不含底栏自身），同步完成、不闪烁。
     */
    private void refreshBackdrop() {
        // 已弃用：背景模糊在小米上截取开销太大（~20ms/次），滚动掉帧。
        // 改为纯半透明底栏，这里直接返回。保留结构以便将来换设备再启用。
        if (true) return;
        if (blurBg == null || tabWrap == null || host == null) return;

        long now = System.currentTimeMillis();
        if (now - lastBackdropMs < 70L) return;
        lastBackdropMs = now;

        final int w = tabWrap.getWidth();
        final int h = tabWrap.getHeight();
        if (w <= 0 || h <= 0) return;

        final int[] tabLoc = new int[2];
        final int[] hostLoc = new int[2];
        tabWrap.getLocationInWindow(tabLoc);
        host.getLocationInWindow(hostLoc);

        try {
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                    w, h, android.graphics.Bitmap.Config.ARGB_8888);
            bmp.setDensity(android.util.DisplayMetrics.DENSITY_DEFAULT);
            android.graphics.Canvas c = new android.graphics.Canvas(bmp);
            c.clipRect(0, 0, w, h);
            // 把「窗口坐标」换算成「以底栏左上角为原点的坐标」
            c.translate(hostLoc[0] - tabLoc[0], hostLoc[1] - tabLoc[1]);
            host.draw(c);
            blurBg.setContent(bmp);
        } catch (Throwable t) {
            Logger.i("BLUR", "底栏背景截取失败 " + t.getClass().getSimpleName()
                    + " w=" + w + " h=" + h + " tab=" + tabLoc[0] + "," + tabLoc[1]
                    + " host=" + hostLoc[0] + "," + hostLoc[1]);
        }
    }

    // ==================== 底栏 ====================

    private LinearLayout buildTabBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        bar.setPadding(GlassUi.dp(this, 8), GlassUi.dp(this, 6),
                GlassUi.dp(this, 8), GlassUi.dp(this, 6));

        String[] icons = {"🔗", "📊", "📋"};
        String[] names = {"连接", "数据", "日志"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            lp.setMargins(GlassUi.dp(this, 4), 0, GlassUi.dp(this, 4), 0);
            item.setLayoutParams(lp);

            TextView icon = new TextView(this);
            icon.setText(icons[i]);
            icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            icon.setGravity(Gravity.CENTER);

            TextView label = new TextView(this);
            label.setText(names[i]);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            label.setTextColor(C_SUB);
            label.setGravity(Gravity.CENTER);

            item.addView(icon);
            item.addView(label);
            item.setTag(new Object[]{icon, label});

            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    GlassUi.pressFeedback(v);
                    switchTab(idx, true);
                }
            });
            tabItems.add(item);
            bar.addView(item);
        }
        return bar;
    }

    private void switchTab(int idx, boolean animate) {
        curTab = idx;
        View[] pages = {pageConnect, pageData, pageLog};
        for (int i = 0; i < pages.length; i++) {
            if (i == idx) {
                pages[i].setVisibility(View.VISIBLE);
                if (animate) GlassUi.pageIn(pages[i], idx > 0);
            } else {
                pages[i].setVisibility(View.GONE);
            }
        }
        for (int i = 0; i < tabItems.size(); i++) {
            LinearLayout item = tabItems.get(i);
            boolean on = (i == idx);
            item.setBackground(on ? GlassUi.pill(this) : null);
            Object[] tags = (Object[]) item.getTag();
            ((TextView) tags[0]).setAlpha(on ? 1f : 0.55f);
            ((TextView) tags[1]).setTextColor(on ? C_ACCENT : C_SUB);
            ((TextView) tags[1]).setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
            if (on && animate) {
                item.animate().scaleX(1.04f).scaleY(1.04f).setDuration(140)
                        .withEndAction(new Runnable() {
                            @Override public void run() {
                                item.animate().scaleX(1f).scaleY(1f).setDuration(180).start();
                            }
                        }).start();
            }
        }
        if (idx == 2) refreshLog();
        if (tabWrap != null) {
            lastBackdropMs = 0L;   // 切页后强制刷新一次
            tabWrap.post(new Runnable() {
                @Override public void run() { refreshBackdrop(); }
            });
        }
    }

    // ==================== 通用卡片 ====================

    private LinearLayout glassCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(GlassUi.card(this, 24));
        GlassUi.applyShadow(c, 24, 5);
        c.setPadding(GlassUi.dp(this, 18), GlassUi.dp(this, 16),
                GlassUi.dp(this, 18), GlassUi.dp(this, 16));
        return c;
    }

    private TextView title(String t, float sp) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(C_SUB);
        return v;
    }

    // ==================== 页面一：连接 ====================

    private View buildConnectPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(C_BG);

        // 标题栏
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(GlassUi.dp(this, 22), GlassUi.dp(this, 18),
                GlassUi.dp(this, 22), GlassUi.dp(this, 8));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lpTitle = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        TextView h1 = new TextView(this);
        h1.setText("选择保护板");
        h1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        h1.setTypeface(null, Typeface.BOLD);
        h1.setTextColor(C_TEXT);
        TextView h2 = new TextView(this);
        h2.setText("仅显示识别到的极空 JK BMS");
        h2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        h2.setTextColor(C_SUB);
        titles.addView(h1);
        titles.addView(h2);
        head.addView(titles, lpTitle);

        // 刷新按钮（玻璃圆钮）
        final FrameLayout refreshWrap = new FrameLayout(this);
        int sz = GlassUi.dp(this, 52);
        LinearLayout.LayoutParams lpR = new LinearLayout.LayoutParams(sz, sz);
        refreshWrap.setLayoutParams(lpR);
        refreshWrap.setBackground(GlassUi.circle(this, sz));
        GlassUi.applyShadow(refreshWrap, 26, 6);
        RefreshIconView ico = new RefreshIconView(this);
        int iconSize = GlassUi.dp(this, 26);
        FrameLayout.LayoutParams lpi = new FrameLayout.LayoutParams(iconSize, iconSize);
        lpi.gravity = Gravity.CENTER;
        refreshWrap.addView(ico, lpi);
        btnRefresh = refreshWrap;
        refreshWrap.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doRefresh(refreshWrap); }
        });
        head.addView(refreshWrap);
        page.addView(head);

        tvConnectHint = new TextView(this);
        tvConnectHint.setText("点右上角按钮开始扫描");
        tvConnectHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvConnectHint.setTextColor(C_SUB);
        tvConnectHint.setPadding(GlassUi.dp(this, 24), 0, GlassUi.dp(this, 24), GlassUi.dp(this, 8));
        page.addView(tvConnectHint);

        ScrollView sv = new ScrollView(this);
        LinearLayout.LayoutParams lpSv = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        sv.setLayoutParams(lpSv);
        sv.setClipToPadding(false);
        sv.setPadding(0, 0, 0, 0);
        sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override
            public void onScrollChange(View v, int sx, int sy, int ox, int oy) {
                refreshBackdrop();
                ui.removeCallbacks(settleBackdrop);
                ui.postDelayed(settleBackdrop, 180);
            }
        });

        deviceList = new LinearLayout(this);
        deviceList.setOrientation(LinearLayout.VERTICAL);
        deviceList.setPadding(GlassUi.dp(this, 16), 0, GlassUi.dp(this, 16), GlassUi.dp(this, 8));
        // 末尾留一块真实占位：内容能滚过底栏，滚到底时又不被遮挡
        View tabSpacer1 = new View(this);
        tabSpacer1.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassUi.dp(this, 92)));
        deviceList.addView(tabSpacer1);
        sv.addView(deviceList, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(sv);
        return page;
    }

    private void doRefresh(final View btn) {
        if (ble.isConnected()) ble.disconnect();
        cards.clear();
        found.clear();
        deviceList.removeAllViews();
        connectedMac = "";
        tvConnectHint.setText("扫描中，请稍候…");
        // 扫描期间持续旋转，扫描结束才停（OnScanFinished 里复位）
        GlassUi.stopSpin(btn, spinAnim);
        spinAnim = GlassUi.spinForever(btn);
        ble.startScan();
    }

    private View buildDeviceCard(final ScanResult r) {
        final String mac = r.getDevice().getAddress();
        String name = null;
        try { name = r.getDevice().getName(); } catch (Exception ignored) { }
        if (name == null || name.trim().isEmpty()) name = "JK BMS";
        final String devName = name;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(GlassUi.card(this, 22));
        GlassUi.applyShadow(card, 22, 4);
        card.setPadding(GlassUi.dp(this, 16), GlassUi.dp(this, 14),
                GlassUi.dp(this, 16), GlassUi.dp(this, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = GlassUi.dp(this, 12);
        card.setLayoutParams(lp);

        // 勾选圈
        final TextView check = new TextView(this);
        int cs = GlassUi.dp(this, 30);
        LinearLayout.LayoutParams lpc = new LinearLayout.LayoutParams(cs, cs);
        lpc.rightMargin = GlassUi.dp(this, 14);
        check.setLayoutParams(lpc);
        check.setGravity(Gravity.CENTER);
        check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        check.setText("");
        check.setBackground(GlassUi.circle(this, cs));
        card.addView(check);

        // 文本
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lpm = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        TextView n = new TextView(this);
        n.setText(devName);
        n.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        n.setTypeface(null, Typeface.BOLD);
        n.setTextColor(C_TEXT);
        TextView s = new TextView(this);
        s.setText(mac + "   " + r.getRssi() + " dBm");
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        s.setTextColor(C_SUB);
        mid.addView(n);
        mid.addView(s);
        card.addView(mid, lpm);

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        arrow.setTextColor(0xFFC7CBD1);
        card.addView(arrow);

        card.setTag(new Object[]{check, n, s, mac});
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                GlassUi.pressFeedback(v);
                tvConnectHint.setText("正在连接 " + devName + " …");
                ble.connect(mac);
            }
        });
        return card;
    }

    // ==================== 页面二：数据 ====================

    private View buildDataPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(C_BG);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(GlassUi.dp(this, 22), GlassUi.dp(this, 18),
                GlassUi.dp(this, 22), GlassUi.dp(this, 8));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lpt = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        TextView h1 = new TextView(this);
        h1.setText("实时数据");
        h1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        h1.setTypeface(null, Typeface.BOLD);
        h1.setTextColor(C_TEXT);
        tvConnState = new TextView(this);
        tvConnState.setText("未连接");
        tvConnState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvConnState.setTextColor(C_SUB);
        titles.addView(h1);
        titles.addView(tvConnState);
        head.addView(titles, lpt);
        page.addView(head);

        ScrollView sv = new ScrollView(this);
        LinearLayout.LayoutParams lpsv = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        sv.setLayoutParams(lpsv);
        sv.setClipToPadding(false);
        sv.setPadding(0, 0, 0, 0);
        dataScroll = sv;
        sv.setTransitionName("dataScroll");
        sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override
            public void onScrollChange(View v, int sx, int sy, int oldX, int oldY) {
                Logger.i("SCROLL", "y=" + sy + " (was " + oldY + ")");
                refreshBackdrop();
                // 停下后再补一次，避免最后一帧是旧的
                ui.removeCallbacks(settleBackdrop);
                ui.postDelayed(settleBackdrop, 180);
            }
        });

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(GlassUi.dp(this, 16), 0, GlassUi.dp(this, 16), GlassUi.dp(this, 8));

        // 第一排：电压 / 电流
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        tvVolt = bigValueCard(row1, "总电压", "--", "V", C_ACCENT, true);
        tvCurr = bigValueCard(row1, "电流", "--", "A", C_GREEN, false);
        LinearLayout.LayoutParams lpRow1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpRow1.bottomMargin = GlassUi.dp(this, 12);
        col.addView(row1, lpRow1);

        // 第二排：SOC / 功率（SOH 挪到「其他信息」里，不那么显眼）
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        tvSoc = bigValueCard(row2, "SOC", "--", "%", 0xFFF59E0B, true);
        tvPower = bigValueCard(row2, "功率", "--", "W", 0xFF7C3AED, false);
        LinearLayout.LayoutParams lpRow2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpRow2.bottomMargin = GlassUi.dp(this, 12);
        col.addView(row2, lpRow2);

        // 第三排：其他信息
        col.addView(collapsible("其他信息", true, new BodyFiller() {
            @Override public View fill() {
                LinearLayout wrap = new LinearLayout(MainActivity.this);
                wrap.setOrientation(LinearLayout.VERTICAL);
                wrap.setPadding(0, GlassUi.dp(MainActivity.this, 6), 0, 0);

                tvSoh     = valText();
                tvRemain  = valText();
                tvNominal = valText();
                tvCycles  = valText();
                tvRuntime = valText();
                tvT1      = valText();
                tvT2      = valText();
                tvMos     = valText();
                tvChgMos  = valText();
                tvDisMos  = valText();
                tvBal     = valText();
                tvAlarm   = valText();

                wrap.addView(pairRow("SOH", tvSoh, "剩余", tvRemain));
                wrap.addView(pairRow("标称", tvNominal, "循环", tvCycles));
                wrap.addView(pairRow("运行", tvRuntime, "温度 T1", tvT1));
                wrap.addView(pairRow("温度 T2", tvT2, "MOS 温度", tvMos));
                wrap.addView(pairRow("充电 MOS", tvChgMos, "放电 MOS", tvDisMos));
                wrap.addView(pairRow("均衡", tvBal, "告警", tvAlarm));
                return wrap;
            }
        }));

        // 第四排：每串电压
        col.addView(collapsible("每串电压", true, new BodyFiller() {
            @Override public View fill() {
                LinearLayout wrap = new LinearLayout(MainActivity.this);
                wrap.setOrientation(LinearLayout.VERTICAL);
                tvCellsEmpty = bodyText();
                tvCellsEmpty.setText("单体电压  --");
                wrap.addView(tvCellsEmpty);
                gridCells = new GridLayout(MainActivity.this);
                gridCells.setColumnCount(4);
                wrap.addView(gridCells);
                return wrap;
            }
        }));

        // 第五排：均衡线电阻
        col.addView(collapsible("均衡线电阻", true, new BodyFiller() {
            @Override public View fill() {
                LinearLayout wrap = new LinearLayout(MainActivity.this);
                wrap.setOrientation(LinearLayout.VERTICAL);
                tvResistEmpty = bodyText();
                tvResistEmpty.setText("线阻  --");
                wrap.addView(tvResistEmpty);
                gridResist = new GridLayout(MainActivity.this);
                gridResist.setColumnCount(4);
                wrap.addView(gridResist);
                return wrap;
            }
        }));

        // 第六排：设备信息 / 参数 / 密码
        col.addView(collapsible("设备信息与密码", false, new BodyFiller() {
            @Override public View fill() {
                LinearLayout wrap = new LinearLayout(MainActivity.this);
                wrap.setOrientation(LinearLayout.VERTICAL);
                wrap.setPadding(0, GlassUi.dp(MainActivity.this, 6), 0, 0);

                tvDevModel = valText();
                tvDevSw    = valText();
                tvDevSn    = valText();
                tvDevBrand = valText();
                tvLinkPwd  = valText();
                tvSetPwd   = valText();
                tvLinkPwd.setTextColor(C_ACCENT);
                tvSetPwd.setTextColor(C_ACCENT);

                wrap.addView(singleRow("型号", tvDevModel));
                wrap.addView(singleRow("软件", tvDevSw));
                wrap.addView(singleRow("序列号", tvDevSn));
                wrap.addView(singleRow("品牌", tvDevBrand));
                wrap.addView(divider());
                wrap.addView(singleRow("连接密码", tvLinkPwd));
                wrap.addView(singleRow("设置密码", tvSetPwd));
                return wrap;
            }
        }));

        col.addView(tabSpacer());   // 底部占位

        sv.addView(col, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(sv);
        return page;
    }

    /** 末尾占位，避免最后一张卡被底栏遮挡（同时保留内容穿透效果） */
    private View tabSpacer() {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassUi.dp(this, 92)));
        return v;
    }

    private interface BodyFiller { View fill(); }

    /** 字段值文本 */
    private TextView valText() {
        TextView t = new TextView(this);
        t.setText("--");
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTextColor(0xFF25303B);
        t.setTypeface(null, Typeface.BOLD);
        return t;
    }

    /** 一行两个字段：标签固定宽，值左对齐 */
    private View pairRow(String l1, TextView v1, String l2, TextView v2) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = GlassUi.dp(this, 7);
        row.setLayoutParams(lp);
        row.addView(field(l1, v1), new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(field(l2, v2), new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    /** 单个字段：标签 + 值 */
    private View field(String label, TextView value) {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.HORIZONTAL);
        f.setGravity(Gravity.CENTER_VERTICAL);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        l.setTextColor(C_SUB);
        l.setWidth(GlassUi.dp(this, 62));
        f.addView(l);
        f.addView(value);
        return f;
    }

    /** 整行单字段（设备信息用） */
    private View singleRow(String label, TextView value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = GlassUi.dp(this, 7);
        row.setLayoutParams(lp);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        l.setTextColor(C_SUB);
        l.setWidth(GlassUi.dp(this, 62));
        row.addView(l);
        row.addView(value, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    /** 分隔线 */
    private View divider() {
        View v = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, GlassUi.dp(this, 0.7f)));
        lp.topMargin = GlassUi.dp(this, 4);
        lp.bottomMargin = GlassUi.dp(this, 10);
        v.setLayoutParams(lp);
        v.setBackgroundColor(0x14000000);
        return v;
    }

    private TextView bodyText() {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTextColor(0xFF4B5563);
        t.setLineSpacing(GlassUi.dp(this, 3), 1f);
        t.setPadding(0, GlassUi.dp(this, 10), 0, 0);
        return t;
    }

    private TextView bigValueCard(LinearLayout row, String title, String val,
                                  String unit, int accent, boolean first) {
        LinearLayout card = glassCard();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (first) lp.rightMargin = GlassUi.dp(this, 12);
        card.setLayoutParams(lp);

        TextView t = title(title, 11);
        card.addView(t);

        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.BOTTOM);
        line.setPadding(0, GlassUi.dp(this, 6), 0, 0);

        TextView v = new TextView(this);
        v.setText(val);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        v.setTypeface(null, Typeface.BOLD);
        v.setTextColor(accent);
        TextView u = new TextView(this);
        u.setText(unit);
        u.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        u.setTextColor(C_SUB);
        u.setPadding(GlassUi.dp(this, 4), 0, 0, GlassUi.dp(this, 5));

        line.addView(v);
        line.addView(u);
        card.addView(line);
        row.addView(card);
        return v;
    }

    private View collapsible(String titleText, boolean expanded, final BodyFiller filler) {
        final LinearLayout card = glassCard();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = GlassUi.dp(this, 12);
        card.setLayoutParams(lp);

        final LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        // 放大点击热区（原来只有文字那么高，很难点中）
        header.setMinimumHeight(GlassUi.dp(this, 46));
        header.setPadding(GlassUi.dp(this, 4), GlassUi.dp(this, 12),
                GlassUi.dp(this, 4), GlassUi.dp(this, 12));
        header.setClickable(true);

        TextView t = new TextView(this);
        t.setText(titleText);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(C_TEXT);
        LinearLayout.LayoutParams lpt = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(t, lpt);

        final TextView arrow = new TextView(this);
        arrow.setText("︾");
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        arrow.setTextColor(C_SUB);
        arrow.setGravity(Gravity.CENTER);
        arrow.setRotation(expanded ? 180f : 0f);
        header.addView(arrow);

        final View body = filler.fill();
        body.setVisibility(expanded ? View.VISIBLE : View.GONE);

        card.addView(header);
        card.addView(body);

        header.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean show = body.getVisibility() != View.VISIBLE;

                // 过渡作用域要是 ScrollView 的父容器，
                // 这样 ScrollView 才是被过渡的 target，ChangeScroll 才能捕捉到它的滚动修正。
                ViewGroup scope = null;
                if (dataScroll != null && dataScroll.getParent() instanceof ViewGroup) {
                    scope = (ViewGroup) dataScroll.getParent();
                } else if (card.getParent() instanceof ViewGroup) {
                    scope = (ViewGroup) card.getParent();
                }
                if (scope != null) {
                    android.transition.TransitionSet ts = new android.transition.TransitionSet();
                    ts.addTransition(new android.transition.ChangeBounds());
                    ts.addTransition(new android.transition.ChangeScroll());
                    ts.addTransition(new android.transition.Fade());
                    ts.setDuration(320);
                    ts.setInterpolator(new android.view.animation.DecelerateInterpolator(1.1f));
                    android.transition.TransitionManager.beginDelayedTransition(scope, ts);
                }
                body.setVisibility(show ? View.VISIBLE : View.GONE);
                arrow.animate().rotation(show ? 180f : 0f).setDuration(320)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.1f))
                        .start();
            }
        });
        return card;
    }

    // ==================== 页面三：日志 ====================

    private View buildLogPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(C_BG);
        // 日志页是固定布局（不滚动整页），整体上抬给底栏让位
        page.setPadding(0, 0, 0, GlassUi.dp(this, 96));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(GlassUi.dp(this, 22), GlassUi.dp(this, 18),
                GlassUi.dp(this, 22), GlassUi.dp(this, 8));
        TextView h1 = new TextView(this);
        h1.setText("运行日志");
        h1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        h1.setTypeface(null, Typeface.BOLD);
        h1.setTextColor(C_TEXT);
        TextView h2 = new TextView(this);
        h2.setText("非实时刷新 · 点下方按钮更新");
        h2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        h2.setTextColor(C_SUB);
        head.addView(h1);
        head.addView(h2);
        page.addView(head);

        // 大卡片
        LinearLayout cardWrap = new LinearLayout(this);
        cardWrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lpc = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lpc.setMargins(GlassUi.dp(this, 16), 0, GlassUi.dp(this, 16), GlassUi.dp(this, 12));
        cardWrap.setLayoutParams(lpc);
        cardWrap.setBackground(GlassUi.card(this, 24));
        GlassUi.applyShadow(cardWrap, 24, 5);
        cardWrap.setPadding(GlassUi.dp(this, 14), GlassUi.dp(this, 12),
                GlassUi.dp(this, 14), GlassUi.dp(this, 12));

        logScroll = new ScrollView(this);
        LinearLayout.LayoutParams lps = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        logScroll.setLayoutParams(lps);
        tvLogBody = new TextView(this);
        tvLogBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        tvLogBody.setTextColor(0xFF5B6470);
        tvLogBody.setTypeface(Typeface.MONOSPACE);
        tvLogBody.setLineSpacing(GlassUi.dp(this, 2), 1f);
        tvLogBody.setText("点下方「刷新」加载日志");
        logScroll.addView(tvLogBody);
        cardWrap.addView(logScroll);
        page.addView(cardWrap);

        // 底部刷新按钮
        TextView btn = new TextView(this);
        btn.setText("刷新日志");
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setTextColor(Color.WHITE);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(pillSolid(C_ACCENT));
        GlassUi.applyShadow(btn, 25, 6);
        LinearLayout.LayoutParams lpb = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassUi.dp(this, 50));
        lpb.setMargins(GlassUi.dp(this, 16), 0, GlassUi.dp(this, 16), GlassUi.dp(this, 16));
        btn.setLayoutParams(lpb);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                GlassUi.pressFeedback(v);
                refreshLog();
            }
        });
        // 长按清空日志（内存 + 文件）
        btn.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("清空日志")
                        .setMessage("会删除已记录的日志文件，确定吗？")
                        .setPositiveButton("清空", new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int w) {
                                Logger.clear();
                                refreshLog();
                                Toast("日志已清空");
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
                return true;
            }
        });
        page.addView(btn);
        return page;
    }

    private android.graphics.drawable.Drawable pillSolid(int color) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        g.setCornerRadius(GlassUi.dp(this, 25));
        g.setColor(color);
        return g;
    }

    private void refreshLog() {
        if (tvLogBody == null) return;
        String s = Logger.recent();
        if (s == null || s.trim().isEmpty()) s = "暂无日志";
        tvLogBody.setText(s);
        if (logScroll != null) {
            logScroll.post(new Runnable() {
                @Override public void run() { logScroll.fullScroll(View.FOCUS_DOWN); }
            });
        }
    }

    // ==================== 权限 ====================

    private void requestPerms() {
        List<String> need = new ArrayList<String>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.BLUETOOTH_SCAN);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ_PERM);
        else Logger.i("PERM", "权限已具备");
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        super.onRequestPermissionsResult(req, p, r);
        if (req == REQ_PERM) {
            for (int i = 0; i < p.length; i++) {
                Logger.i("PERM", p[i] + "=" + (r[i] == PackageManager.PERMISSION_GRANTED ? "授予" : "拒绝"));
            }
        }
    }

    // ==================== BleManager.Listener ====================

    @Override
    public void onBleLog(String tag, String msg) {
        if (tvLogBody != null && curTab == 2) {
            // 日志页非实时刷新，这里不动
        }
    }

    @Override
    public void onDeviceFound(final ScanResult r) {
        final String mac = r.getDevice().getAddress();
        if (found.containsKey(mac)) return;
        found.put(mac, r);

        View card = buildDeviceCard(r);
        cards.put(mac, card);
        // 插在末尾占位之前，保证占位始终在最下面
        deviceList.addView(card, Math.max(0, deviceList.getChildCount() - 1));
        GlassUi.staggerIn(card, cards.size() - 1);
        tvConnectHint.setText("已发现 " + cards.size() + " 个保护板，点击连接");
    }

    @Override
    public void onScanFinished(int count) {
        // 扫描结束 → 停止旋转并复位
        if (btnRefresh != null) {
            GlassUi.stopSpin(btnRefresh, spinAnim);
            spinAnim = null;
        }
        // 注意：count 是扫到的全部 BLE 设备数（含非极空设备），
        // 界面文案必须用 cards.size()——即通过筛选、真正显示了卡片的数量。
        final int n = cards.size();
        if (n == 0) {
            tvConnectHint.setText("未发现保护板，请确认板子已上电且蓝牙广播中");
            Toast("未发现保护板");
        } else {
            tvConnectHint.setText("发现 " + n + " 个保护板");
        }
    }

    @Override
    public void onConnected(final String mac, final String name) {
        connectedMac = mac;
        connectedName = name;
        ui.post(new Runnable() {
            @Override public void run() {
                if (btnRefresh != null) {
                    GlassUi.stopSpin(btnRefresh, spinAnim);
                    spinAnim = null;
                }
                tvConnState.setText("已连接 " + name + " · 等待数据…");
                tvConnState.setTextColor(C_GREEN);
                // 卡片打勾
                View c = cards.get(mac);
                if (c != null) {
                    Object[] tags = (Object[]) c.getTag();
                    TextView check = (TextView) tags[0];
                    check.setText("✓");
                    check.setTextColor(Color.WHITE);
                    android.graphics.drawable.GradientDrawable g =
                            new android.graphics.drawable.GradientDrawable();
                    g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                    g.setColor(C_GREEN);
                    check.setBackground(g);
                    check.setScaleX(0.6f);
                    check.setScaleY(0.6f);
                    check.animate().scaleX(1f).scaleY(1f).setDuration(320)
                            .setInterpolator(new android.view.animation.OvershootInterpolator(2f))
                            .start();
                }
                // 跳到数据页
                switchTab(1, true);
            }
        });
    }

    @Override
    public void onDisconnected(final String reason) {
        ui.post(new Runnable() {
            @Override public void run() {
                tvConnState.setText("已断开：" + reason);
                tvConnState.setTextColor(C_RED);
            }
        });
    }

    @Override
    public void onReady(int mtu) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (tvConnState != null) {
                    tvConnState.setText("已连接 · MTU " + mtu + " · 接收中");
                    tvConnState.setTextColor(C_GREEN);
                }
            }
        });
    }

    @Override
    public void onData(final JkParser.Result r) {
        ui.post(new Runnable() {
            @Override public void run() {
                hasData02 = true;
                if (tvConnState != null) {
                    tvConnState.setText("已连接 · 实时数据接收中");
                    tvConnState.setTextColor(C_GREEN);
                }
                tvVolt.setText(String.format(Locale.US, "%.2f", r.packV));
                tvCurr.setText(String.format(Locale.US, "%.2f", r.currentA));
                tvCurr.setTextColor(r.currentA >= 0 ? C_GREEN : C_RED);
                tvSoc.setText(String.valueOf(r.soc));
                if (tvSoh != null) tvSoh.setText(r.soh + " %");   // 小列表里自带单位

                if (tvPower != null) {
                    // tvPower 现在是大卡片，单位由卡片自身的 "W" 标签提供
                    tvPower.setText(String.format(Locale.US, "%.1f", r.powerW));
                    tvRemain.setText(String.format(Locale.US, "%.2f Ah", r.remainAh));
                    tvNominal.setText(String.format(Locale.US, "%.2f Ah", r.nominalAh));
                    tvCycles.setText(r.cycles + " 次");
                    tvRuntime.setText((r.runtimeSec / 3600) + " h");
                    tvT1.setText(String.format(Locale.US, "%.1f °C", r.temp1));
                    tvT2.setText(String.format(Locale.US, "%.1f °C", r.temp2));
                    tvMos.setText(String.format(Locale.US, "%.1f °C", r.tempMos));
                    tvChgMos.setText(r.chargeMos ? "开" : "关");
                    tvChgMos.setTextColor(r.chargeMos ? C_GREEN : C_SUB);
                    tvDisMos.setText(r.dischargeMos ? "开" : "关");
                    tvDisMos.setTextColor(r.dischargeMos ? C_GREEN : C_SUB);
                    tvBal.setText(r.balancing ? "开" : "关");
                    tvBal.setTextColor(r.balancing ? C_GREEN : C_SUB);
                    tvAlarm.setText(r.alarms == 0 ? "无" : String.format("0x%04X", r.alarms));
                    tvAlarm.setTextColor(r.alarms == 0 ? C_GREEN : C_RED);
                }

                if (gridCells != null && tvCellsEmpty != null) {
                    tvCellsEmpty.setVisibility(View.GONE);
                    gridCells.removeAllViews();
                    for (int i = 0; i < r.cellV.length; i++) {
                        if (r.cellV[i] <= 0) continue;
                        gridCells.addView(cellChip("C" + (i + 1),
                                String.format(Locale.US, "%.3f", r.cellV[i]), C_ACCENT));
                    }
                }
                if (gridResist != null && tvResistEmpty != null) {
                    tvResistEmpty.setVisibility(View.GONE);
                    gridResist.removeAllViews();
                    for (int i = 0; i < r.cellR.length; i++) {
                        if (r.cellR[i] <= 0) continue;
                        gridResist.addView(cellChip("R" + (i + 1),
                                String.format(Locale.US, "%.3f", r.cellR[i]), 0xFF7C3AED));
                    }
                }
                refreshBackdrop();   // 数据变了，底栏背后的画面也要跟着更新
            }
        });
    }

    private View cellChip(String label, String value, int color) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        g.setCornerRadius(GlassUi.dp(this, 12));
        g.setColor(0x0D000000);
        box.setBackground(g);
        box.setPadding(GlassUi.dp(this, 4), GlassUi.dp(this, 8),
                GlassUi.dp(this, 4), GlassUi.dp(this, 8));
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = 0;
        lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        lp.setMargins(GlassUi.dp(this, 3), GlassUi.dp(this, 3),
                GlassUi.dp(this, 3), GlassUi.dp(this, 3));
        box.setLayoutParams(lp);

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        l.setTextColor(C_SUB);
        l.setGravity(Gravity.CENTER);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        v.setTypeface(null, Typeface.BOLD);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        box.addView(l);
        box.addView(v);
        return box;
    }

    @Override
    public void onDeviceInfo(final JkParser.DeviceInfo info, byte[] raw) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (tvDevModel == null) return;
                tvDevModel.setText(info.model.isEmpty() ? "--" : info.model);
                tvDevSw.setText(info.swVersion.isEmpty() ? "--" : info.swVersion);
                tvDevSn.setText(info.serial.isEmpty() ? "--" : info.serial);
                tvDevBrand.setText(info.brand.isEmpty() ? "--" : info.brand);
                tvLinkPwd.setText(info.linkPassword.isEmpty() ? "--" : info.linkPassword);
                tvSetPwd.setText(info.settingPassword.isEmpty() ? "--" : info.settingPassword);

                // 只收到设备信息、迟迟没有实时数据 → 明确提示检查电池
                if (!hasData02 && tvConnState != null) {
                    tvConnState.setText("已连上板子，但收不到实时数据：请检查电池组是否接入/上电");
                    tvConnState.setTextColor(0xFFE08A00);
                }
            }
        });
    }

    private void Toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
