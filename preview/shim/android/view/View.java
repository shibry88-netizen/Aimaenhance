package android.view;

public class View {

    public static final int NO_ID = -1;
    public static final int VISIBLE = 0, INVISIBLE = 4, GONE = 8;

    private android.content.Context ctx;
    private int w, h;
    private int id = NO_ID;
    private Object tag;

    public View() { this(null); }

    public View(android.content.Context c) { ctx = c; }

    public android.content.Context getContext() { return ctx; }

    public int getWidth() { return w; }

    public int getHeight() { return h; }

    public void measureSize(int width, int height) { w = width; h = height; }

    public int getId() { return id; }

    public void setId(int i) { id = i; }

    public Object getTag() { return tag; }

    public void setTag(Object t) { tag = t; }

    public void invalidate() {}

    public void post(Runnable r) {}

    public boolean postDelayed(Runnable r, long delay) { return true; }

    public void setClickable(boolean b) {}

    public void setFocusable(boolean b) {}

    public void setVisibility(int v) {}

    protected void onAttachedToWindow() {}

    protected void onDetachedFromWindow() {}

    protected void onDraw(android.graphics.Canvas c) {}
}
