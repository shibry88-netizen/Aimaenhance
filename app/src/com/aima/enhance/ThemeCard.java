package com.aima.enhance;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * 主题卡片 —— 真实主题渲染缩略图 + 取景框角标。
 *
 * 视觉：缩略图铺满、底部渐隐压字、未选中细边、选中琥珀描边 + 四角取景框。
 * 点按由外部 setOnClickListener 处理，卡片本身只负责画。
 */
final class ThemeCard extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint img = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF r = new RectF();
    private final Path clip = new Path();

    private Bitmap bmp;
    private String index = "01";
    private String name = "";
    private boolean selected;
    private boolean loading = true;

    // 角标长度
    private final float bracket;

    ThemeCard(Context c) {
        super(c);
        bracket = dp(7);
        setClickable(true);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    void setTheme(String index, String name) {
        this.index = index;
        this.name = name == null ? "" : name;
        invalidate();
    }

    @Override
    public void setSelected(boolean s) {
        super.setSelected(s);
        if (selected != s) {
            selected = s;
            invalidate();
        }
    }

    void setBitmap(Bitmap b) {
        bmp = b;
        loading = false;
        invalidate();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        if (MeasureSpec.getMode(wSpec) == MeasureSpec.UNSPECIFIED) {
            w = (int) dp(160);
        }
        // 2.56:1 缩略图 + 底部 26dp 文字条
        int h = Math.round(w / 2.56f) + Math.round(dp(26));
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        float imgH = h - dp(26);
        float rad = dp(2);

        // ---- 缩略图（圆角裁剪）----
        clip.reset();
        clip.addRoundRect(0, 0, w, h, rad, rad, Path.Direction.CW);
        c.save();
        c.clipPath(clip);

        if (bmp != null && !bmp.isRecycled()) {
            r.set(0, 0, w, imgH);
            c.drawBitmap(bmp, null, r, img);
        } else {
            // 占位：深灰底 + 呼吸格纹
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF11161C);
            c.drawRect(0, 0, w, imgH, p);
            p.setColor(0x0AFFFFFF);
            float step = dp(10);
            for (float y = 0; y < imgH; y += step) {
                c.drawRect(0, y, w, y + Math.max(1, dp(0.6f)), p);
            }
            if (loading) {
                p.setColor(Ui.T3);
                p.setTextSize(dp(8));
                p.setTypeface(Ui.MONO);
                String s = "RENDERING";
                c.drawText(s, (w - p.measureText(s)) / 2f, imgH / 2f, p);
            }
        }

        // 底部文字区
        p.setShader(null);
        p.setColor(0xF00A0E12);
        c.drawRect(0, imgH, w, h, p);

        // 缩略图底部渐隐，压住明暗差
        Shader scrim = new LinearGradient(0, imgH - dp(22), 0, imgH,
                new int[]{0x00000000, 0xCC05070A}, null, Shader.TileMode.CLAMP);
        p.setShader(scrim);
        c.drawRect(0, imgH - dp(22), w, imgH, p);
        p.setShader(null);

        // ---- 文字 ----
        p.setTypeface(Ui.MONO);
        p.setColor(selected ? Ui.AMBER : Ui.T3);
        p.setTextSize(dp(7.5f));
        c.drawText(index, dp(8), imgH + dp(15), p);

        p.setTypeface(Ui.MED);
        p.setColor(selected ? Ui.T1 : Ui.T2);
        p.setTextSize(dp(10));
        c.drawText(name, dp(8) + dp(15), imgH + dp(15.5f), p);

        c.restore();

        // ---- 边框 ----
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1, dp(1)));
        p.setColor(selected ? Ui.AMBER : Ui.LINE);
        r.set(dp(0.5f), dp(0.5f), w - dp(0.5f), h - dp(0.5f));
        c.drawRoundRect(r, rad, rad, p);

        // ---- 选中：四角取景框（唯一强视觉锚点）----
        if (selected) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(2, dp(1.6f)));
            p.setColor(Ui.AMBER);
            float o = dp(3), l = bracket;
            // 左上
            c.drawLine(o, o, o + l, o, p);
            c.drawLine(o, o, o, o + l, p);
            // 右上
            c.drawLine(w - o, o, w - o - l, o, p);
            c.drawLine(w - o, o, w - o, o + l, p);
            // 左下
            c.drawLine(o, h - o, o + l, h - o, p);
            c.drawLine(o, h - o, o, h - o - l, p);
            // 右下
            c.drawLine(w - o, h - o, w - o - l, h - o, p);
            c.drawLine(w - o, h - o, w - o, h - o - l, p);
        }

        // ---- 选中：右上角实心标 ----
        if (selected) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(Ui.AMBER);
            float cx = w - dp(11), cy = dp(11), rr = dp(2);
            c.drawRect(cx - rr, cy - rr, cx + rr, cy + rr, p);
        }
        p.setStyle(Paint.Style.FILL);
        p.setShader(null);
    }
}
