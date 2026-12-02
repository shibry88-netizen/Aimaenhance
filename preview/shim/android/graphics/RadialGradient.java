package android.graphics;
public class RadialGradient extends Shader {
    public final float cx, cy, radius;
    public final int[] colors;
    public final float[] positions;
    public RadialGradient(float cx, float cy, float radius, int c0, int c1, TileMode m) {
        this(cx, cy, radius, new int[]{c0, c1}, null, m);
    }
    public RadialGradient(float cx, float cy, float radius, int[] colors, float[] pos, TileMode m) {
        this.cx = cx; this.cy = cy; this.radius = radius;
        this.colors = colors; this.positions = pos;
    }
}
