package android.graphics;
public class Typeface {
    public static final int NORMAL = 0, BOLD = 1, ITALIC = 2, BOLD_ITALIC = 3;
    public static final Typeface DEFAULT = new Typeface("sans-serif", NORMAL);
    public final String name;
    public final int style;
    private Typeface(String n, int s) { name = n; style = s; }
    public static Typeface create(String family, int style) { return new Typeface(family, style); }
}
