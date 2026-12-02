package android.graphics;
public class Path {

    public enum Direction { CW, CCW }

    public final java.util.List<float[]> cmds = new java.util.ArrayList<float[]>();
    /** addRoundRect 这类"整体形状"直接落在 Java2D 路径上，便于 clipPath 使用 */
    public final java.awt.geom.Path2D.Float area = new java.awt.geom.Path2D.Float();

    public void reset() {
        cmds.clear();
        area.reset();
    }

    public void moveTo(float x, float y) { cmds.add(new float[]{0, x, y}); }
    public void lineTo(float x, float y) { cmds.add(new float[]{1, x, y}); }

    public void cubicTo(float a, float b, float c, float d, float e, float f) {
        cmds.add(new float[]{2, a, b, c, d, e, f});
    }

    public void close() { cmds.add(new float[]{3}); }

    public void addRoundRect(RectF r, float rx, float ry, Direction d) {
        area.append(new java.awt.geom.RoundRectangle2D.Float(
                r.left, r.top, r.width(), r.height(), rx * 2f, ry * 2f), false);
    }

    public void addRect(RectF r, Direction d) {
        area.append(new java.awt.geom.Rectangle2D.Float(
                r.left, r.top, r.width(), r.height()), false);
    }

    /** 转成 Java2D 路径（优先用 area，否则按 cmds 拼） */
    public java.awt.geom.Path2D.Float toAwt() {
        if (area.getCurrentPoint() != null) {
            return area;
        }
        java.awt.geom.Path2D.Float a = new java.awt.geom.Path2D.Float();
        for (float[] c : cmds) {
            switch ((int) c[0]) {
                case 0: a.moveTo(c[1], c[2]); break;
                case 1: a.lineTo(c[1], c[2]); break;
                case 2: a.curveTo(c[1], c[2], c[3], c[4], c[5], c[6]); break;
                case 3: a.closePath(); break;
                default: break;
            }
        }
        return a;
    }
}
