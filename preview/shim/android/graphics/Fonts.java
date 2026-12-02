package android.graphics;

/** Google 的垫片：把 Android 的字体参数翻译成 Java2D 的 Font */
final class Fonts {

    private static final java.awt.image.BufferedImage IMG =
            new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB);
    static final java.awt.Graphics2D G = IMG.createGraphics();

    /** 优先选一个能显示中文的族 */
    private static final String CJK = pickCjk();

    private static String pickCjk() {
        String[] prefer = {"Noto Sans CJK SC", "Noto Sans SC", "Source Han Sans SC",
                "WenQuanYi Zen Hei", "WenQuanYi Micro Hei", "Noto Sans CJK JP", "SansSerif"};
        for (String f : prefer) {
            try {
                java.awt.Font t = new java.awt.Font(f, java.awt.Font.PLAIN, 20);
                if (t.canDisplay('\u8f66') && t.canDisplay('\u901f')) {
                    return f;
                }
            } catch (Throwable ignored) {
            }
        }
        return "SansSerif";
    }

    private static float weight(String family) {
        if (family == null) {
            return 1.0f;
        }
        String f = family.toLowerCase(java.util.Locale.US);
        if (f.contains("thin") || f.contains("extralight")) {
            return 0.5f;
        }
        if (f.contains("light")) {
            return 0.75f;
        }
        if (f.contains("medium")) {
            return 1.5f;
        }
        if (f.contains("bold")) {
            return 2.0f;
        }
        return 1.0f;
    }

    static java.awt.Font awt(Typeface tf, float size) {
        String fam = CJK;
        String src = tf == null ? "sans-serif" : tf.name;
        java.awt.Font base = new java.awt.Font(fam, java.awt.Font.PLAIN, 1);
        java.util.Map<java.awt.font.TextAttribute, Object> m =
                new java.util.HashMap<java.awt.font.TextAttribute, Object>();
        m.put(java.awt.font.TextAttribute.WEIGHT, Float.valueOf(weight(src)));
        java.awt.Font f = base.deriveFont(m);
        return f.deriveFont(size);
    }

    static java.awt.FontMetrics metrics(java.awt.Font f) {
        G.setFont(f);
        return G.getFontMetrics();
    }
}
