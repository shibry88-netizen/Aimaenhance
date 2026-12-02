import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** HUD 离线预览：用 Java2D 垫片把 HudView 直接渲染成 PNG（不需要手机、不需要车） */
public class HudPreview {

    static class PreviewView extends com.aima.enhance.HudView {
        PreviewView(android.content.Context c) {
            super(c);
        }

        public void render(android.graphics.Canvas c) {
            onDraw(c);
        }
    }

    private static void feed(String mode) {
        if ("player".equals(mode)) {
            com.aima.enhance.DataHub.mode = "player";
            com.aima.enhance.MediaReader.has = true;
            com.aima.enhance.MediaReader.title = "X-COOL! (高手如云的时代)";
            com.aima.enhance.MediaReader.artist = "LPlayer";
            com.aima.enhance.MediaReader.pkg = "com.lucifer.lplayer";
            com.aima.enhance.MediaReader.playing = true;
            com.aima.enhance.MediaReader.state = "正在播放";
            com.aima.enhance.MediaReader.durMs = 253000L;
            com.aima.enhance.MediaReader.baseMs = 74000L;
            com.aima.enhance.MediaReader.baseAt = System.currentTimeMillis();
            return;
        }
        if ("player-empty".equals(mode)) {
            com.aima.enhance.DataHub.mode = "player";
            com.aima.enhance.MediaReader.has = false;
            com.aima.enhance.MediaReader.state = "手机未在播放";
            return;
        }
        if (!"live".equals(mode)) {
            return;
        }
        com.aima.enhance.DataHub.setSpeed(28f, "仪表");
        com.aima.enhance.DataHub.setBattery(76f, "BatteryView");
        com.aima.enhance.DataHub.setNaviIcon(3);
        com.aima.enhance.DataHub.setNextDist(320f);
        com.aima.enhance.DataHub.setRemainRaw(5090, 577);
        com.aima.enhance.DataHub.setRoad("淮河路");
        com.aima.enhance.DataHub.setNextRoad("解放路");
        com.aima.enhance.DataHub.setTurnName("右转");
        com.aima.enhance.DataHub.setGuideText("右转进入解放路");
        com.aima.enhance.DataHub.setSpeedLimit(25);
        com.aima.enhance.DataHub.setRemainLights(9);
        com.aima.enhance.DataHub.setNaviDest("万达广场");
        com.aima.enhance.DataHub.pushNotif("微信", "母后：没回来吗", "com.tencent.mm");
        com.aima.enhance.DataHub.pushNotif("短信", "快递已放在门口", "com.android.mms");
        com.aima.enhance.DataHub.pushNotif("日历", "19:00 和朋友吃饭", "com.android.calendar");
        for (int i = 0; i < 128; i++) {
            com.aima.enhance.DataHub.hit("导航");
        }
        for (int i = 0; i < 36; i++) {
            com.aima.enhance.DataHub.hit("车速");
        }
        // 模拟"实测到的底层地图控件边界"（比默认面板略大一点，用于验证边框跟着真地图走）
        com.aima.enhance.DataHub.setMapRect(205, 112, 610, 206, 1024, 400);
    }

    /** 假装是 EasyConn 的百度地图：深底 + 路网 + 蓝色路线 + 定位点 */
    private static void mockMap(Graphics2D g, int W, int H) {
        int l = 205, t = 112, w = 610, h = 206;
        g.setColor(new Color(0xFF14181E));
        g.fillRect(l, t, w, h);
        g.setClip(l, t, w, h);
        // 路网
        g.setColor(new Color(0xFF272E36));
        g.setStroke(new BasicStroke(7f));
        for (int i = 0; i < 6; i++) {
            int y = t + 20 + i * 36;
            g.drawLine(l, y + (i % 2) * 10, l + w, y - (i % 2) * 8);
        }
        for (int i = 0; i < 7; i++) {
            int x = l + 30 + i * 88;
            g.drawLine(x + (i % 2) * 14, t, x - (i % 2) * 10, t + h);
        }
        // 主路
        g.setColor(new Color(0xFF3B444E));
        g.setStroke(new BasicStroke(13f));
        g.drawLine(l, t + 150, l + w, t + 96);
        g.setColor(new Color(0xFF555F6B));
        g.setStroke(new BasicStroke(2f));
        Path2D.Float dash = new Path2D.Float();
        dash.moveTo(l, t + 150);
        dash.lineTo(l + w, t + 96);
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
                new float[]{10f, 12f}, 0f));
        g.draw(dash);
        // 蓝色导航路线
        Path2D.Float route = new Path2D.Float();
        route.moveTo(l + 40, t + h - 26);
        route.lineTo(l + 150, t + h - 70);
        route.lineTo(l + 250, t + 74);
        route.lineTo(l + 400, t + 92);
        route.lineTo(l + 520, t + 40);
        route.lineTo(l + w - 30, t + 26);
        g.setColor(new Color(0x55378CFF));
        g.setStroke(new BasicStroke(15f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(route);
        g.setColor(new Color(0xFF4A9EFF));
        g.setStroke(new BasicStroke(6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(route);
        // 起点 / 终点 / 当前位置
        g.setColor(new Color(0xFFB9FFC4));
        g.fillOval(l + 33, t + h - 33, 14, 14);
        g.setColor(new Color(0xFFFF8A8A));
        g.fillOval(l + w - 38, t + 18, 16, 16);
        g.setColor(Color.WHITE);
        g.fillOval(l + 240, t + 64, 15, 15);
        g.setColor(new Color(0xFF4A9EFF));
        g.fillOval(l + 243, t + 67, 9, 9);
        g.setClip(null);
    }

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "demo";
        final int OW = args.length > 2 ? Integer.parseInt(args[2]) : 1024;
        final int OH = args.length > 3 ? Integer.parseInt(args[3]) : 400;
        // HUD 永远按 1024x400 逻辑尺寸布局，输出尺寸靠缩放，别把坐标也翻倍
        final int W = 1024, H = 400;
        double k = OW / 1024.0;
        feed(mode);

        PreviewView v = new PreviewView(new android.content.Context());
        v.measureSize(W, H);

        BufferedImage img = new BufferedImage(OW, OH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        if (k != 1.0) {
            g.scale(k, k);
        }
        if ("live".equals(mode)) {
            mockMap(g, W, H);
        }
        v.render(new android.graphics.Canvas(g));
        g.dispose();

        File out = new File(args.length > 1 ? args[1] : ("/tmp/hud-" + mode + ".png"));
        ImageIO.write(img, "png", out);
        System.out.println("wrote " + out.getAbsolutePath() + "  " + OW + "x" + OH);
    }
}
