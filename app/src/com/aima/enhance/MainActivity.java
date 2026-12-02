package com.aima.enhance;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * AimaEnhance 控制台 —— "仪表台"视觉语言（v2.0）
 *
 * 版式：
 *   HERO     品牌区 + 模块状态
 *   01/02    输出模式 + 主题库（ModePanel）
 *   03       投屏控制（试一次 / 自动开 / 自动关）
 *   04       运行参数
 *   05       装机步骤
 *
 * 设计约束：纯系统字体、无图片资源、无第三方库，保证 APK 极小且任何 ROM 可渲染。
 */
public class MainActivity extends Activity {

    private static final String TARGET = "com.adb.useroperation";
    private static final String PREF = "aima_enhance";

    private TextView hint;
    private TextView statusValue;
    private View statusDot;
    private TextView autoOnBtn;
    private TextView autoOffBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 18), Ui.dp(this, 26), Ui.dp(this, 18), Ui.dp(this, 36));
        sv.addView(root);

        // ================================================== HERO
        root.addView(hero());

        // ================================================== 01 / 02（模式 + 主题）
        root.addView(Ui.spacer(this, 26));
        try {
            root.addView(ModePanel.build(this));
        } catch (Throwable t) {
            root.addView(Ui.text(this, "面板加载失败：" + t, 11, Ui.DANGER, Ui.MONO));
        }

        // ================================================== 03 / 投屏控制
        root.addView(Ui.spacer(this, 26));
        root.addView(Ui.section(this, "03", "投屏控制", "CAST"));
        root.addView(Ui.spacer(this, 10));

        root.addView(primaryButton("试一次投屏", new Runnable() {
            @Override
            public void run() {
                send("com.aima.enhance.TRY_CAST");
                setHint("已发出「试一次投屏」· 看日志确认入口", Ui.AMBER);
            }
        }));

        root.addView(Ui.spacer(this, 8));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpL.rightMargin = Ui.dp(this, 5);
        LinearLayout.LayoutParams lpR = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpR.leftMargin = Ui.dp(this, 5);
        autoOnBtn = (TextView) ghostButton("自动投屏 开", Ui.MINT, new Runnable() {
            @Override
            public void run() {
                setAutoCast(true);
                setHint("自动投屏已开启 · 车连上后自动起投屏", Ui.MINT);
            }
        });
        row.addView(autoOnBtn, lpL);
        autoOffBtn = (TextView) ghostButton("自动投屏 关", Ui.T2, new Runnable() {
            @Override
            public void run() {
                setAutoCast(false);
                setHint("自动投屏已关闭 · 只能手动「试一次投屏」", Ui.T2);
            }
        });
        row.addView(autoOffBtn, lpR);
        root.addView(row);

        hint = Ui.text(this, "", 10, Ui.T3, Ui.COND);
        hint.setPadding(0, Ui.dp(this, 9), 0, 0);
        root.addView(hint);

        // 行程统计清零：想单看某一段（换车 / 充满电再跑 / 对了下表）时用
        root.addView(Ui.spacer(this, 10));
        root.addView(ghostButton("重置行程 · 极速 / 均速 / 里程", Ui.T2, new Runnable() {
            @Override
            public void run() {
                send("com.aima.enhance.TRIP_RESET");
                setHint("行程统计已重置 · 从下一帧车速重新累计", Ui.T2);
            }
        }));

        // ================================================== 04 / 运行参数
        root.addView(Ui.spacer(this, 26));
        root.addView(Ui.section(this, "04", "运行参数", "RUNTIME"));
        root.addView(Ui.spacer(this, 10));

        LinearLayout rt = Ui.panel(this);
        rt.addView(Ui.kv(this, "VIRTUAL DISPLAY", "ext-display0", Ui.T1));
        rt.addView(Ui.spacer(this, 7));
        rt.addView(Ui.kv(this, "RESOLUTION", "1024 × 400 @ 212dpi", Ui.T1));
        rt.addView(Ui.spacer(this, 7));
        rt.addView(Ui.kv(this, "ENCODER", "c2.qti.avc.encoder", Ui.T1));
        rt.addView(Ui.spacer(this, 7));
        rt.addView(Ui.kv(this, "TRANSPORT", "Wi-Fi Direct · p2p0", Ui.T1));
        rt.addView(Ui.spacer(this, 7));
        rt.addView(Ui.kv(this, "PROBE LOG", "AimaEnhance_probe.log", Ui.T2));
        root.addView(rt);

        // ================================================== 05 / 装机步骤
        root.addView(Ui.spacer(this, 26));
        root.addView(Ui.section(this, "05", "装机步骤", "SETUP"));
        root.addView(Ui.spacer(this, 10));

        LinearLayout setup = Ui.panel(this);
        addStep(setup, "01", "激活模块", "LSPosed 模块列表勾选 AimaEnhance");
        addStep(setup, "02", "限定作用域", "只勾「爱玛出行」，避免影响其它应用");
        addStep(setup, "03", "强行停止并重开", "让模块注入到新进程");
        addStep(setup, "04", "在本页选模式 / 主题", "然后回爱玛出行点投屏");
        root.addView(setup);

        // ================================================== FOOTER
        root.addView(Ui.spacer(this, 22));
        TextView foot = Ui.text(this,
                "仅替换投屏画面 · 不改固件 · 不写车辆控制指令",
                9.5f, Ui.T3, Ui.MONO);
        foot.setGravity(Gravity.CENTER);
        foot.setLetterSpacing(0.06f);
        root.addView(foot);

        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 模块可能刚重启，把当前模式与主题重推一遍
        try {
            ModePanel.pushCurrent(this);
        } catch (Throwable ignored) {
        }
        // 自动投屏开关同样是「以手机端为准」：每次回前台重推，防止模块重启后回默认
        refreshAuto();
        try {
            send(isAutoCast() ? "com.aima.enhance.AUTO_ON" : "com.aima.enhance.AUTO_OFF");
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------- 自动投屏开关

    private boolean isAutoCast() {
        return getSharedPreferences(PREF, MODE_PRIVATE).getBoolean("auto_cast", true);
    }

    private void setAutoCast(boolean on) {
        getSharedPreferences(PREF, MODE_PRIVATE).edit()
                .putBoolean("auto_cast", on).apply();
        send(on ? "com.aima.enhance.AUTO_ON" : "com.aima.enhance.AUTO_OFF");
        refreshAuto();
    }

    /** 开 = 薄荷高亮 + 薄荷描边；关 = 灰字 + 普通描边 */
    private void refreshAuto() {
        boolean on = isAutoCast();
        paintGhost(autoOnBtn, on, Ui.MINT);
        paintGhost(autoOffBtn, !on, Ui.AMBER);
        if (hint != null && hint.getText().length() == 0) {
            hint.setText(on
                    ? "自动投屏：开启 · 车连上后自动起投屏"
                    : "自动投屏：关闭 · 只能手动「试一次投屏」");
            hint.setTextColor(on ? Ui.MINT : Ui.T3);
        }
    }

    private void paintGhost(TextView t, boolean active, int color) {
        if (t == null) {
            return;
        }
        t.setTextColor(active ? color : Ui.T2);
        GradientDrawable g = new GradientDrawable();
        g.setColor(active ? (color == Ui.AMBER ? 0x1AFFB320 : 0x1A9CFFB0) : Ui.PANEL);
        g.setCornerRadius(Ui.dp(this, 2));
        g.setStroke(Math.max(1, Ui.dp(this, 1)), active ? color : Ui.LINE);
        t.setBackground(g);
    }

    // ---------------------------------------------------------------- HERO

    private View hero() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        // 品牌行：AIMA / ENHANCE + 版本徽章
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.HORIZONTAL);
        brand.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout nameCol = new LinearLayout(this);
        nameCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        brand.addView(nameCol, nameLp);

        TextView a1 = Ui.text(this, "AIMA", 30, Ui.T1, Ui.BLACK);
        a1.setLetterSpacing(-0.02f);
        a1.setIncludeFontPadding(false);
        nameCol.addView(a1);

        TextView a2 = Ui.text(this, "E N H A N C E", 11, Ui.AMBER, Ui.MONO_BOLD);
        a2.setLetterSpacing(0.26f);
        a2.setPadding(0, Ui.dp(this, 3), 0, 0);
        nameCol.addView(a2);

        // 版本徽章
        TextView ver = Ui.text(this, "v1.2", 9.5f, Ui.T2, Ui.MONO);
        ver.setLetterSpacing(0.1f);
        ver.setPadding(Ui.dp(this, 8), Ui.dp(this, 5), Ui.dp(this, 8), Ui.dp(this, 5));
        GradientDrawable vg = new GradientDrawable();
        vg.setColor(0x00000000);
        vg.setCornerRadius(Ui.dp(this, 2));
        vg.setStroke(Math.max(1, Ui.dp(this, 1)), Ui.LINE_STRONG);
        ver.setBackground(vg);
        brand.addView(ver);

        box.addView(brand);
        box.addView(Ui.spacer(this, 16));

        // 状态条：琥珀刻度 + 主状态 + 副说明
        LinearLayout stat = Ui.panel(this);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        statusDot = new View(this);
        GradientDrawable dg = new GradientDrawable();
        dg.setShape(GradientDrawable.OVAL);
        dg.setColor(Ui.AMBER);
        statusDot.setBackground(dg);
        head.addView(statusDot, new LinearLayout.LayoutParams(Ui.dp(this, 6), Ui.dp(this, 6)));

        TextView lbl = Ui.label(this, "MODULE STATUS", Ui.T3);
        LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lblLp.leftMargin = Ui.dp(this, 8);
        head.addView(lbl, lblLp);

        statusValue = Ui.text(this, "已安装", 10, Ui.MINT, Ui.MONO);
        head.addView(statusValue);
        stat.addView(head);

        stat.addView(Ui.spacer(this, 11));

        TextView main = Ui.text(this, "等待 LSPosed 勾选作用域", 17, Ui.T1, Ui.MED);
        main.setLetterSpacing(0.01f);
        stat.addView(main);

        stat.addView(Ui.spacer(this, 9));
        stat.addView(Ui.tick(this, Ui.AMBER));
        stat.addView(Ui.spacer(this, 9));

        stat.addView(Ui.kv(this, "SCOPE", TARGET, Ui.T2));
        stat.addView(Ui.spacer(this, 6));
        stat.addView(Ui.kv(this, "FRAMEWORK", "libxposed API 102", Ui.T2));
        stat.addView(Ui.spacer(this, 6));
        stat.addView(Ui.kv(this, "TARGET", "爱玛出行", Ui.T2));

        box.addView(stat);
        return box;
    }

    // ---------------------------------------------------------------- 控件

    private View primaryButton(String label, final Runnable click) {
        TextView t = Ui.text(this, label, 14, 0xFF08090B, Ui.MED);
        t.setGravity(Gravity.CENTER);
        t.setLetterSpacing(0.08f);
        t.setPadding(0, Ui.dp(this, 15), 0, Ui.dp(this, 15));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Ui.AMBER);
        g.setCornerRadius(Ui.dp(this, 2));
        t.setBackground(g);
        t.setClickable(true);
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                click.run();
            }
        });
        return t;
    }

    private View ghostButton(String label, int color, final Runnable click) {
        TextView t = Ui.text(this, label, 12.5f, color, Ui.MED);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(this, 13), 0, Ui.dp(this, 13));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Ui.PANEL);
        g.setCornerRadius(Ui.dp(this, 2));
        g.setStroke(Math.max(1, Ui.dp(this, 1)), Ui.LINE);
        t.setBackground(g);
        t.setClickable(true);
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                click.run();
            }
        });
        return t;
    }

    private void addStep(LinearLayout parent, String no, String title, String sub) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);

        TextView n = Ui.text(this, no, 11, Ui.AMBER, Ui.MONO_BOLD);
        n.setLetterSpacing(0.08f);
        n.setWidth(Ui.dp(this, 30));
        r.addView(n);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(Ui.text(this, title, 12.5f, Ui.T1, Ui.MED));
        TextView s = Ui.text(this, sub, 10, Ui.T3, Ui.COND);
        s.setPadding(0, Ui.dp(this, 3), 0, 0);
        col.addView(s);
        r.addView(col);

        if (parent.getChildCount() > 0) {
            parent.addView(Ui.spacer(this, 12));
        }
        parent.addView(r);
    }

    // ---------------------------------------------------------------- 工具

    private void send(String action) {
        try {
            Intent i = new Intent(action);
            i.setPackage(TARGET);
            sendBroadcast(i);
        } catch (Throwable ignored) {
        }
    }

    private void setHint(String s, int color) {
        if (hint != null) {
            hint.setText(s);
            hint.setTextColor(color);
        }
    }
}
