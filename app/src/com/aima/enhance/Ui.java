package com.aima.enhance;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 设计令牌与轻量控件工厂 —— "仪表台"视觉语言。
 *
 * 基调：近黑底 / 钠灯琥珀强调 / 细描边直角面板 / 等宽数字。
 * 全部用系统字体族（sans-serif-black、sans-serif-condensed、monospace），
 * 不引外部字体，保证模块体积极小、任何 ROM 都能渲染。
 */
final class Ui {

    private Ui() {
    }

    // ---- 底色 ----
    static final int BG = 0xFF06080A;
    static final int PANEL = 0xFF0A0E12;
    static final int PANEL_HI = 0xFF10161C;

    // ---- 描边 ----
    static final int LINE = 0x1AFFFFFF;        // 10%
    static final int LINE_STRONG = 0x38FFFFFF; // 22%

    // ---- 强调：钠灯琥珀 ----
    static final int AMBER = 0xFFFFB320;
    static final int AMBER_FILL = 0x14FFB320;
    static final int AMBER_LINE = 0x66FFB320;

    // ---- 辅助 ----
    static final int ICE = 0xFF9FE8FF;
    static final int MINT = 0xFF9CFFB0;
    static final int DANGER = 0xFFFF6B5E;

    // ---- 文字 ----
    static final int T1 = 0xFFF5F7F8;
    static final int T2 = 0xFF93A0AC;
    static final int T3 = 0xFF55606B;

    // ---- 字体族 ----
    static final Typeface BLACK = Typeface.create("sans-serif-black", Typeface.NORMAL);
    static final Typeface MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    static final Typeface COND = Typeface.create("sans-serif-condensed", Typeface.NORMAL);
    static final Typeface COND_BOLD = Typeface.create("sans-serif-condensed", Typeface.BOLD);
    static final Typeface MONO = Typeface.create("monospace", Typeface.NORMAL);
    static final Typeface MONO_BOLD = Typeface.create("monospace", Typeface.BOLD);

    static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    // ---------------------------------------------------------------- 文本

    static TextView text(Context c, CharSequence s, float sp, int color, Typeface tf) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(tf);
        t.setIncludeFontPadding(false);
        t.setLineSpacing(dp(c, 3), 1f);
        return t;
    }

    /** 微型等宽标签：全大写 + 字距，用作分区编号 / 字段名 */
    static TextView label(Context c, String s, int color) {
        TextView t = text(c, s, 9.5f, color, MONO);
        t.setLetterSpacing(0.14f);
        return t;
    }

    /** 中文小标题 */
    static TextView title(Context c, String s, float sp, int color) {
        TextView t = text(c, s, sp, color, MED);
        t.setLetterSpacing(0.04f);
        return t;
    }

    // ---------------------------------------------------------------- 容器

    /** 直角薄边面板（仪表台面板的骨架） */
    static LinearLayout panel(Context c) {
        LinearLayout ll = new LinearLayout(c);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        GradientDrawable g = new GradientDrawable();
        g.setColor(PANEL);
        g.setCornerRadius(dp(c, 2));
        g.setStroke(Math.max(1, dp(c, 1)), LINE);
        ll.setBackground(g);
        return ll;
    }

    /** 分区标题行： 01 ── 输出模式 ─────────── 右侧备注 */
    static LinearLayout section(Context c, String idx, String name, String right) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView n = text(c, idx, 9.5f, AMBER, MONO_BOLD);
        n.setLetterSpacing(0.08f);
        row.addView(n);

        TextView t = title(c, name, 11.5f, T2);
        t.setLetterSpacing(0.16f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(c, 10);
        row.addView(t, tlp);

        View line = new View(c);
        line.setBackgroundColor(LINE);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                0, Math.max(1, dp(c, 1)), 1f);
        llp.leftMargin = dp(c, 10);
        llp.rightMargin = dp(c, 10);
        row.addView(line, llp);

        if (right != null && right.length() > 0) {
            row.addView(label(c, right, T3));
        }
        return row;
    }

    static View spacer(Context c, int dp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(c, dp)));
        return v;
    }

    static View hairline(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1))));
        return v;
    }

    /** 强调短线（仪表盘刻度感） */
    static View tick(Context c, int color) {
        View v = new View(c);
        v.setBackgroundColor(color);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 26), Math.max(2, dp(c, 2))));
        return v;
    }

    /** 键值行：左字段名，右值（等宽） */
    static LinearLayout kv(Context c, String k, String v, int valueColor) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);

        TextView kt = label(c, k, T3);
        r.addView(kt, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView vt = text(c, v, 10.5f, valueColor, MONO);
        vt.setGravity(Gravity.RIGHT);
        vt.setSingleLine(true);
        r.addView(vt);
        return r;
    }

    static GradientDrawable box(Context c, int fill, int stroke, int strokeDp, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) {
            g.setStroke(Math.max(1, dp(c, strokeDp)), stroke);
        }
        return g;
    }
}
