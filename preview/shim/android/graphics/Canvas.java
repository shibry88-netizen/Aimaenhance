package android.graphics;

public class Canvas {

    java.awt.Graphics2D g;
    private final java.util.ArrayDeque<java.awt.Graphics2D> stack =
            new java.util.ArrayDeque<java.awt.Graphics2D>();

    public Canvas(java.awt.Graphics2D g) { this.g = g; }

    public void save() {
        stack.push(g);
        g = (java.awt.Graphics2D) g.create();
    }

    public void restore() {
        if (stack.isEmpty()) {
            return;
        }
        java.awt.Graphics2D old = stack.pop();
        g.dispose();
        g = old;
    }

    public void scale(float sx, float sy, float px, float py) {
        g.translate(px, py);
        g.scale(sx, sy);
        g.translate(-px, -py);
    }

    public void clipPath(Path path) {
        g.clip(path.toAwt());
    }

    public void clipRect(RectF r) {
        g.clip(new java.awt.geom.Rectangle2D.Float(r.left, r.top, r.width(), r.height()));
    }

    public void clipRect(float l, float t, float r, float b) {
        g.clip(new java.awt.geom.Rectangle2D.Float(l, t, r - l, b - t));
    }

    /** 反向裁剪：挖洞 */
    public void clipOutRect(RectF r) {
        java.awt.Rectangle cb = g.getClipBounds();
        if (cb == null) {
            cb = new java.awt.Rectangle(0, 0, 100000, 100000);
        }
        java.awt.geom.Area a = new java.awt.geom.Area(cb);
        a.subtract(new java.awt.geom.Area(
                new java.awt.geom.Rectangle2D.Float(r.left, r.top, r.width(), r.height())));
        g.setClip(a);
    }

    private java.awt.Paint awtPaint(Paint p) {
        Shader sh = p.getShader();
        if (sh instanceof LinearGradient) {
            LinearGradient lg = (LinearGradient) sh;
            int n = lg.colors.length;
            float[] fr = new float[n];
            for (int i = 0; i < n; i++) {
                fr[i] = lg.positions != null ? lg.positions[i]
                        : (n == 1 ? 0f : (float) i / (n - 1));
            }
            fr[0] = 0f;
            fr[n - 1] = 1f;
            java.awt.Color[] cs = new java.awt.Color[n];
            for (int i = 0; i < n; i++) {
                cs[i] = new java.awt.Color(lg.colors[i], true);
            }
            if (lg.x0 == lg.x1 && lg.y0 == lg.y1) {
                return cs[0];
            }
            try {
                return new java.awt.LinearGradientPaint(
                        new java.awt.geom.Point2D.Float(lg.x0, lg.y0),
                        new java.awt.geom.Point2D.Float(lg.x1, lg.y1), fr, cs);
            } catch (Throwable t) {
                return cs[0];
            }
        }
        if (sh instanceof RadialGradient) {
            RadialGradient rg = (RadialGradient) sh;
            int n = rg.colors.length;
            float[] fr = new float[n];
            for (int i = 0; i < n; i++) {
                fr[i] = rg.positions != null ? rg.positions[i]
                        : (n == 1 ? 0f : (float) i / (n - 1));
            }
            fr[0] = 0f;
            fr[n - 1] = 1f;
            java.awt.Color[] cs = new java.awt.Color[n];
            for (int i = 0; i < n; i++) {
                cs[i] = new java.awt.Color(rg.colors[i], true);
            }
            if (rg.radius <= 0f) {
                return cs[0];
            }
            try {
                return new java.awt.RadialGradientPaint(
                        new java.awt.geom.Point2D.Float(rg.cx, rg.cy), rg.radius, fr, cs);
            } catch (Throwable t) {
                return cs[0];
            }
        }
        return new java.awt.Color(p.getColor(), true);
    }

    private void apply(Paint p) {
        g.setPaint(awtPaint(p));
        g.setFont(Fonts.awt(p.getTypeface(), p.getTextSize()));
        if (p.getStyle() == Paint.Style.FILL) {
            g.setStroke(new java.awt.BasicStroke(1f));
        } else {
            int cap = p.getStrokeCap() == Paint.Cap.ROUND ? java.awt.BasicStroke.CAP_ROUND
                    : (p.getStrokeCap() == Paint.Cap.SQUARE ? java.awt.BasicStroke.CAP_SQUARE
                    : java.awt.BasicStroke.CAP_BUTT);
            int join = p.getStrokeJoin() == Paint.Join.ROUND ? java.awt.BasicStroke.JOIN_ROUND
                    : (p.getStrokeJoin() == Paint.Join.BEVEL ? java.awt.BasicStroke.JOIN_BEVEL
                    : java.awt.BasicStroke.JOIN_MITER);
            if (p.getDashArray() != null) {
                g.setStroke(new java.awt.BasicStroke(p.getStrokeWidth(), cap, join, 10f,
                        p.getDashArray(), 0f));
            } else {
                g.setStroke(new java.awt.BasicStroke(p.getStrokeWidth(), cap, join, 10f));
            }
        }
    }

    private void shape(java.awt.Shape s, Paint p) {
        apply(p);
        if (p.getStyle() == Paint.Style.FILL) {
            g.fill(s);
        } else {
            g.draw(s);
        }
    }

    public void drawRect(float l, float t, float r, float b, Paint p) {
        shape(new java.awt.geom.Rectangle2D.Float(l, t, r - l, b - t), p);
    }

    public void drawRect(RectF r, Paint p) {
        drawRect(r.left, r.top, r.right, r.bottom, p);
    }

    public void drawRoundRect(RectF r, float rx, float ry, Paint p) {
        shape(new java.awt.geom.RoundRectangle2D.Float(
                r.left, r.top, r.width(), r.height(), rx * 2f, ry * 2f), p);
    }

    public void drawCircle(float cx, float cy, float radius, Paint p) {
        shape(new java.awt.geom.Ellipse2D.Float(cx - radius, cy - radius, radius * 2f, radius * 2f), p);
    }

    public void drawLine(float x0, float y0, float x1, float y1, Paint p) {
        apply(p);
        g.draw(new java.awt.geom.Line2D.Float(x0, y0, x1, y1));
    }

    public void drawPath(Path path, Paint p) {
        shape(path.toAwt(), p);
    }

    public void drawBitmap(Bitmap b, RectF src, RectF dst, Paint p) {
        if (b == null || b.img == null || dst == null) {
            return;
        }
        g.drawImage(b.img, (int) dst.left, (int) dst.top,
                (int) dst.width(), (int) dst.height(), null);
    }

    public void drawText(String s, float x, float y, Paint p) {
        if (s == null || s.isEmpty()) {
            return;
        }
        apply(p);
        float w = g.getFontMetrics().stringWidth(s);
        float dx = 0f;
        if (p.getTextAlign() == Paint.Align.CENTER) {
            dx = -w / 2f;
        } else if (p.getTextAlign() == Paint.Align.RIGHT) {
            dx = -w;
        }
        g.drawString(s, x + dx, y);
    }
}
