package android.graphics;

/** 预览器 shim：只够给播放页画封面用 */
public class Bitmap {
    public final java.awt.image.BufferedImage img;
    public final int width;
    public final int height;

    public Bitmap(java.awt.image.BufferedImage img) {
        this.img = img;
        this.width = img == null ? 0 : img.getWidth();
        this.height = img == null ? 0 : img.getHeight();
    }

    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public boolean isRecycled() { return false; }
    public void recycle() { }
}
