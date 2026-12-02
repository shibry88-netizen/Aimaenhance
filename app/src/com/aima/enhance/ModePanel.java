package com.aima.enhance;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 输出模式 + 主题库 —— 手机端唯一的操作面板。
 *
 * 视觉语言：仪表台分段开关（选中实心琥珀）+ 真实主题渲染缩略图网格。
 * 车机屏不可触控，所有交互都在这里完成，结果通过广播推给模块进程。
 */
public final class ModePanel {

    public static final String MODE = "com.aima.enhance.MODE";
    public static final String THEME = "com.aima.enhance.THEME";
    public static final String TARGET = "com.adb.useroperation";
    public static final String PREF = "aima_panel";

    /** 14 套主题（顺序与 AimaThemePack.THEME_IDS / THEME_NAMES 一致） */
    static final String[] THEME_IDS = {
            "cyber", "track", "daylight", "motosport", "hyper", "blade", "kinetik",
            "cockpit", "navhud", "warp", "apex", "moon", "pocketarcade", "lightdots"
    };
    static final String[] THEME_NAMES = {
            "运动霓虹", "赛道遥测", "极简高亮", "Moto Sport", "超维引擎", "锋线竞速", "动能竞速",
            "超跑座舱", "战机导航", "曲速穿梭", "钛曜巨盘", "月球", "掌上街机", "光点"
    };
    private static final String[] MODE_KEYS = {"hud", "theme", "player"};
    private static final String[] MODE_TITLES = {"仪表 HUD", "主题仪表", "播放界面"};
    private static final String[] MODE_SUBS = {"真实地图", "14 套主题", "媒体会话"};

    private static final int IDX_HUD = 0;
    private static final int IDX_THEME = 1;
    private static final int IDX_PLAYER = 2;

    private static String mode = "hud";
    private static String theme = "cyber";

    // 视图句柄（刷新用）
    private static final LinearLayout[] modeTiles = new LinearLayout[3];
    private static final TextView[] modeLabels = new TextView[3];
    private static final TextView[] modeSubs = new TextView[3];
    private static final ThemeCard[] cards = new ThemeCard[THEME_IDS.length];
    private static TextView statusLine;
    private static TextView modeHint;

    private ModePanel() {
    }

    // ---------------------------------------------------------------- 构建

    public static View build(final Activity a) {
        SharedPreferences sp = a.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        mode = sp.getString("mode", "hud");
        theme = sp.getString("theme", "cyber");

        LinearLayout wrap = new LinearLayout(a);
        wrap.setOrientation(LinearLayout.VERTICAL);

        // ================= 01 / 输出模式 =================
        wrap.addView(Ui.section(a, "01", "输出模式", "3 MODES"));
        wrap.addView(Ui.spacer(a, 10));

        LinearLayout seg = new LinearLayout(a);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 3; i++) {
            LinearLayout tile = modeTile(a, i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) {
                lp.leftMargin = Ui.dp(a, 6);
            }
            seg.addView(tile, lp);
            modeTiles[i] = tile;
        }
        wrap.addView(seg);

        modeHint = Ui.text(a, "", 10.5f, Ui.T3, Ui.COND);
        modeHint.setPadding(Ui.dp(a, 2), Ui.dp(a, 9), Ui.dp(a, 2), 0);
        wrap.addView(modeHint);

        // ================= 02 / 主题库 =================
        wrap.addView(Ui.spacer(a, 22));
        wrap.addView(Ui.section(a, "02", "主题库", "14 THEMES"));
        wrap.addView(Ui.spacer(a, 10));

        LinearLayout grid = new LinearLayout(a);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int row = 0; row < THEME_IDS.length; row += 2) {
            LinearLayout line = new LinearLayout(a);
            line.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 2; col++) {
                final int idx = row + col;
                if (idx >= THEME_IDS.length) {
                    // 占位，保持左列宽度
                    line.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
                    continue;
                }
                final ThemeCard card = new ThemeCard(a);
                card.setTheme(String.format("%02d", idx + 1), THEME_NAMES[idx]);
                card.setSelected(THEME_IDS[idx].equals(theme));
                card.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        selectTheme(a, idx);
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.rightMargin = col == 0 ? Ui.dp(a, 6) : 0;
                lp.bottomMargin = Ui.dp(a, 6);
                line.addView(card, lp);
                cards[idx] = card;
            }
            grid.addView(line);
        }
        wrap.addView(grid);

        TextView note = Ui.text(a,
                "缩略图为引擎实时渲染 · 点选即切换并自动转到「主题仪表」",
                10, Ui.T3, Ui.COND);
        note.setPadding(Ui.dp(a, 2), Ui.dp(a, 2), Ui.dp(a, 2), 0);
        wrap.addView(note);

        // ================= 底部状态 =================
        wrap.addView(Ui.spacer(a, 18));
        wrap.addView(Ui.hairline(a));
        wrap.addView(Ui.spacer(a, 10));

        LinearLayout st = new LinearLayout(a);
        st.setOrientation(LinearLayout.HORIZONTAL);
        st.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(a);
        GradientDrawable dg = new GradientDrawable();
        dg.setShape(GradientDrawable.OVAL);
        dg.setColor(Ui.AMBER);
        dg.setSize(Ui.dp(a, 5), Ui.dp(a, 5));
        dot.setBackground(dg);
        st.addView(dot, new LinearLayout.LayoutParams(Ui.dp(a, 5), Ui.dp(a, 5)));
        statusLine = Ui.text(a, "", 10, Ui.T3, Ui.MONO);
        statusLine.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        slp.leftMargin = Ui.dp(a, 8);
        st.addView(statusLine, slp);
        wrap.addView(st);

        refresh(a);
        // 预热缩略图
        try {
            ThemePreview.warmUp(THEME_IDS, new ThemePreview.Listener() {
                @Override
                public void onReady(String themeId, final Bitmap thumb) {
                    a.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            ThemeCard card = cardOf(themeId);
                            if (card != null) {
                                card.setBitmap(thumb);
                            }
                        }
                    });
                }
            });
        } catch (Throwable ignored) {
        }
        return wrap;
    }

    /** 三段式开关中的一段 */
    private static LinearLayout modeTile(final Activity a, final int idx) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(Ui.dp(a, 6), Ui.dp(a, 11), Ui.dp(a, 6), Ui.dp(a, 11));
        col.setClickable(true);

        TextView t = Ui.text(a, MODE_TITLES[idx], 12.5f, Ui.T2, Ui.MED);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        col.addView(t);
        modeLabels[idx] = t;

        TextView s = Ui.text(a, MODE_SUBS[idx], 9, Ui.T3, Ui.MONO);
        s.setGravity(Gravity.CENTER);
        s.setSingleLine(true);
        s.setLetterSpacing(0.08f);
        s.setPadding(0, Ui.dp(a, 4), 0, 0);
        col.addView(s);
        modeSubs[idx] = s;

        col.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                select(a, MODE_KEYS[idx]);
            }
        });
        return col;
    }

    private static void select(Activity a, String m) {
        mode = m;
        a.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putString("mode", m).apply();
        pushMode(a);
        // 选主题模式时顺带把当前主题再推一次，避免模块刚重启记的还是旧值
        if ("theme".equals(m)) {
            pushTheme(a);
        }
        refresh(a);
    }

    private static void selectTheme(Activity a, int idx) {
        theme = THEME_IDS[idx];
        mode = "theme";
        a.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putString("theme", theme).putString("mode", "theme").apply();
        pushTheme(a);
        pushMode(a);
        refresh(a);
        flash(a, "已切换：" + THEME_NAMES[idx]);
    }

    private static void refresh(Activity a) {
        int active = IDX_HUD;
        if ("theme".equals(mode)) {
            active = IDX_THEME;
        } else if ("player".equals(mode)) {
            active = IDX_PLAYER;
        }

        for (int i = 0; i < 3; i++) {
            boolean on = i == active;
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Ui.dp(a, 2));
            if (on) {
                g.setColor(Ui.AMBER);
                g.setStroke(Math.max(1, Ui.dp(a, 1)), Ui.AMBER);
            } else {
                g.setColor(0xFF0A0E12);
                g.setStroke(Math.max(1, Ui.dp(a, 1)), Ui.LINE);
            }
            if (modeTiles[i] != null) {
                modeTiles[i].setBackground(g);
            }
            if (modeLabels[i] != null) {
                modeLabels[i].setTextColor(on ? 0xFF08090B : Ui.T2);
            }
            if (modeSubs[i] != null) {
                modeSubs[i].setTextColor(on ? 0xB308090B : Ui.T3);
            }
        }

        if (modeHint != null) {
            if (active == IDX_HUD) {
                modeHint.setText("车速 / 导航 / 通知 + 中间透出真实百度地图");
            } else if (active == IDX_THEME) {
                modeHint.setText("整屏自绘主题 · 下方任选一套，导航信息由主题自带视口显示");
            } else {
                modeHint.setText("读手机媒体会话（封面 / 歌名 / 进度），无会话显示空态");
            }
        }

        for (int i = 0; i < cards.length; i++) {
            if (cards[i] != null) {
                cards[i].setSelected(THEME_IDS[i].equals(theme) && active == IDX_THEME);
            }
        }

        if (statusLine != null) {
            statusLine.setText("MODE=" + MODE_KEYS[active].toUpperCase()
                    + " · THEME=" + theme + " · → " + TARGET);
        }
    }

    private static ThemeCard cardOf(String id) {
        for (int i = 0; i < THEME_IDS.length; i++) {
            if (THEME_IDS[i].equals(id)) {
                return cards[i];
            }
        }
        return null;
    }

    private static void flash(final Activity a, String s) {
        if (modeHint != null) {
            modeHint.setText(s);
            modeHint.setTextColor(Ui.AMBER);
            modeHint.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (modeHint != null) {
                        modeHint.setTextColor(Ui.T3);
                        refresh(a);
                    }
                }
            }, 2200L);
        }
    }

    // ---------------------------------------------------------------- 推送

    /** 供 Activity 在 onResume 时重新推一遍：模块重启后也能同步回来 */
    public static void pushCurrent(Activity a) {
        try {
            SharedPreferences sp = a.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            mode = sp.getString("mode", "hud");
            if (mode == null || mode.length() == 0) {
                mode = "hud";
            }
            theme = sp.getString("theme", "cyber");
            if (theme == null || theme.length() == 0) {
                theme = "cyber";
            }
        } catch (Throwable ignored) {
        }
        pushMode(a);
        pushTheme(a);
        refresh(a);
    }

    private static void pushMode(Activity a) {
        try {
            Intent i = new Intent(MODE);
            i.setPackage(TARGET);
            i.putExtra("mode", mode);
            a.sendBroadcast(i);
        } catch (Throwable ignored) {
        }
    }

    private static void pushTheme(Activity a) {
        try {
            Intent i = new Intent(THEME);
            i.setPackage(TARGET);
            i.putExtra("theme", theme);
            a.sendBroadcast(i);
        } catch (Throwable ignored) {
        }
    }
}
