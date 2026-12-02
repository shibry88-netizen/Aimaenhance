package android.graphics;

/** 预览器 shim：只需要把虚线间隔带过去给 Java2D 的 BasicStroke */
public class DashPathEffect {
    public final float[] intervals;
    public final float phase;

    public DashPathEffect(float[] intervals, float phase) {
        this.intervals = intervals;
        this.phase = phase;
    }
}
