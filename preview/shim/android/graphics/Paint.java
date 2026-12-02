package android.graphics;

public class Paint {

    public static final int ANTI_ALIAS_FLAG = 1;

    public enum Style { FILL, STROKE, FILL_AND_STROKE }

    public enum Cap { BUTT, ROUND, SQUARE }

    public enum Join { MITER, ROUND, BEVEL }

    public enum Align { LEFT, CENTER, RIGHT }

    private int color = 0xFF000000;
    private float textSize = 12f;
    private float strokeWidth = 1f;
    private Style style = Style.FILL;
    private Cap cap = Cap.BUTT;
    private Join join = Join.MITER;
    private Align align = Align.LEFT;
    private Typeface typeface = Typeface.DEFAULT;
    private Shader shader;

    public Paint() {}
    public Paint(int flags) {}

    public void setColor(int c) { color = c; }
    public int getColor() { return color; }
    public void setTextSize(float s) { textSize = s; }
    public float getTextSize() { return textSize; }
    public void setStrokeWidth(float w) { strokeWidth = w; }
    public float getStrokeWidth() { return strokeWidth; }
    public void setStyle(Style s) { style = s; }
    public Style getStyle() { return style; }
    public void setStrokeCap(Cap c) { cap = c; }
    public Cap getStrokeCap() { return cap; }
    public void setStrokeJoin(Join j) { join = j; }
    public Join getStrokeJoin() { return join; }
    public void setTextAlign(Align a) { align = a; }
    public Align getTextAlign() { return align; }
    public void setTypeface(Typeface t) { typeface = t; }
    public Typeface getTypeface() { return typeface; }
    public void setShader(Shader s) { shader = s; }

    private float[] dashArray;

    public void setPathEffect(Object pe) {
        dashArray = (pe instanceof DashPathEffect) ? ((DashPathEffect) pe).intervals : null;
    }

    public float[] getDashArray() { return dashArray; }
    public Shader getShader() { return shader; }
    public void setAntiAlias(boolean b) {}
    public void setDither(boolean b) {}
    public void setSubpixelText(boolean b) {}

    public float ascent() {
        return -Fonts.metrics(Fonts.awt(typeface, textSize)).getAscent();
    }

    public float descent() {
        return Fonts.metrics(Fonts.awt(typeface, textSize)).getDescent();
    }

    public float measureText(String s) {
        if (s == null || s.isEmpty()) {
            return 0f;
        }
        return Fonts.metrics(Fonts.awt(typeface, textSize)).stringWidth(s);
    }
}
