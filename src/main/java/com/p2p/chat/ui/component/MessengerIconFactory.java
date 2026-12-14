package com.p2p.chat.ui.component;

import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.RadialGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Renders vibrant, full-color Messenger-style icons on JavaFX Canvas
 * so emojis/reactions display in rich color across all OSes (including Linux).
 */
public final class MessengerIconFactory {

    public record IconDef(String token, String label, String category) {}

    private static final List<IconDef> SUPPORTED_ICONS = List.of(
            new IconDef("👍", "Like", "Reactions"),
            new IconDef("❤️", "Love", "Reactions"),
            new IconDef("😂", "Haha", "Expressions"),
            new IconDef("😍", "Heart Eyes", "Expressions"),
            new IconDef("🥰", "Care", "Expressions"),
            new IconDef("😮", "Wow", "Expressions"),
            new IconDef("😢", "Sad", "Expressions"),
            new IconDef("😡", "Angry", "Expressions"),
            new IconDef("😎", "Cool", "Expressions"),
            new IconDef("🥳", "Party", "Expressions"),
            new IconDef("🔥", "Fire", "Vibes"),
            new IconDef("🎉", "Celebrate", "Vibes"),
            new IconDef("👏", "Clap", "Vibes"),
            new IconDef("🙏", "Thanks", "Vibes"),
            new IconDef("💯", "100", "Vibes"),
            new IconDef("🚀", "Rocket", "Vibes"),
            new IconDef("✨", "Sparkles", "Vibes"),
            new IconDef("🤝", "Handshake", "Vibes")
    );

    private static final Map<String, IconDef> TOKEN_MAP = new LinkedHashMap<>();

    static {
        for (IconDef def : SUPPORTED_ICONS) {
            TOKEN_MAP.put(def.token(), def);
        }
    }

    private MessengerIconFactory() {
    }

    public static List<IconDef> getSupportedIcons() {
        return SUPPORTED_ICONS;
    }

    public static boolean isSupportedToken(String token) {
        return TOKEN_MAP.containsKey(token);
    }

    public static Node createIcon(String token, double size) {
        Canvas canvas = new Canvas(size, size);
        drawIcon(canvas.getGraphicsContext2D(), token, size);
        return canvas;
    }

    private static void drawIcon(GraphicsContext gc, String token, double s) {
        gc.clearRect(0, 0, s, s);
        switch (token) {
            case "👍" -> drawThumbsUp(gc, s);
            case "❤️" -> drawHeart(gc, s);
            case "😂" -> drawHaha(gc, s);
            case "😍" -> drawHeartEyes(gc, s);
            case "🥰" -> drawCare(gc, s);
            case "😮" -> drawWow(gc, s);
            case "😢" -> drawSad(gc, s);
            case "😡" -> drawAngry(gc, s);
            case "😎" -> drawCool(gc, s);
            case "🥳" -> drawParty(gc, s);
            case "🔥" -> drawFire(gc, s);
            case "🎉" -> drawCelebrate(gc, s);
            case "👏" -> drawClap(gc, s);
            case "🙏" -> drawThanks(gc, s);
            case "💯" -> draw100(gc, s);
            case "🚀" -> drawRocket(gc, s);
            case "✨" -> drawSparkles(gc, s);
            case "🤝" -> drawHandshake(gc, s);
            default -> drawYellowFaceBase(gc, s);
        }
    }

    private static void drawYellowFaceBase(GraphicsContext gc, double s) {
        double pad = s * 0.06;
        double d = s - pad * 2;
        RadialGradient grad = new RadialGradient(
                0, 0, 0.35, 0.30, 0.75, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.web("#FFE866")),
                new Stop(0.65, Color.web("#FFC83D")),
                new Stop(1.0, Color.web("#F59E0B"))
        );
        gc.setFill(grad);
        gc.fillOval(pad, pad, d, d);
        gc.setStroke(Color.web("#D97706", 0.55));
        gc.setLineWidth(Math.max(1.0, s * 0.025));
        gc.strokeOval(pad, pad, d, d);
    }

    private static void drawThumbsUp(GraphicsContext gc, double s) {
        LinearGradient blueGrad = new LinearGradient(0, 0, 1, 1, true, CycleMethod.NO_CYCLE,
                new Stop(0, Color.web("#60A5FA")),
                new Stop(0.5, Color.web("#2563EB")),
                new Stop(1, Color.web("#1D4ED8")));

        // Cuff
        gc.setFill(Color.web("#1E3A8A"));
        gc.fillRoundRect(s * 0.12, s * 0.48, s * 0.18, s * 0.38, s * 0.06, s * 0.06);

        // Hand & Thumb body
        gc.setFill(blueGrad);
        gc.beginPath();
        gc.moveTo(s * 0.32, s * 0.48);
        gc.lineTo(s * 0.46, s * 0.16);
        gc.quadraticCurveTo(s * 0.56, s * 0.10, s * 0.58, s * 0.24);
        gc.lineTo(s * 0.54, s * 0.42);
        gc.lineTo(s * 0.80, s * 0.42);
        gc.quadraticCurveTo(s * 0.90, s * 0.43, s * 0.88, s * 0.54);
        gc.lineTo(s * 0.84, s * 0.78);
        gc.quadraticCurveTo(s * 0.82, s * 0.86, s * 0.72, s * 0.86);
        gc.lineTo(s * 0.32, s * 0.86);
        gc.closePath();
        gc.fill();

        // Highlight
        gc.setStroke(Color.web("#BFDBFE", 0.7));
        gc.setLineWidth(Math.max(1.0, s * 0.03));
        gc.setLineCap(StrokeLineCap.ROUND);
        gc.strokeLine(s * 0.48, s * 0.22, s * 0.42, s * 0.38);
    }

    private static void drawHeart(GraphicsContext gc, double s) {
        LinearGradient redGrad = new LinearGradient(0, 0, 0, 1, true, CycleMethod.NO_CYCLE,
                new Stop(0, Color.web("#FB7185")),
                new Stop(0.45, Color.web("#EF4444")),
                new Stop(1, Color.web("#B91C1C")));
        drawHeartShape(gc, s * 0.5, s * 0.54, s * 0.42, redGrad);

        // Glossy highlight
        gc.setFill(Color.web("#FFFFFF", 0.38));
        gc.fillOval(s * 0.23, s * 0.23, s * 0.16, s * 0.10);
    }

    private static void drawHeartShape(GraphicsContext gc, double cx, double cy, double r, javafx.scene.paint.Paint fill) {
        gc.setFill(fill);
        gc.beginPath();
        gc.moveTo(cx, cy + r * 0.82);
        gc.bezierCurveTo(cx - r * 1.25, cy + r * 0.15, cx - r * 1.05, cy - r * 0.90, cx, cy - r * 0.32);
        gc.bezierCurveTo(cx + r * 1.05, cy - r * 0.90, cx + r * 1.25, cy + r * 0.15, cx, cy + r * 0.82);
        gc.closePath();
        gc.fill();
    }

    private static void drawHaha(GraphicsContext gc, double s) {
        drawYellowFaceBase(gc, s);

        // Squinting happy eyes (> <)
        gc.setStroke(Color.web("#451A03"));
        gc.setLineWidth(Math.max(1.5, s * 0.06));
        gc.setLineCap(StrokeLineCap.ROUND);
        gc.setLineJoin(StrokeLineJoin.ROUND);

        gc.strokePolyline(new double[]{s * 0.26, s * 0.38, s * 0.26},
                new double[]{s * 0.32, s * 0.39, s * 0.46}, 3);
        gc.strokePolyline(new double[]{s * 0.74, s * 0.62, s * 0.74},
                new double[]{s * 0.32, s * 0.39, s * 0.46}, 3);

        // Open laughing mouth
        gc.setFill(Color.web("#7F1D1D"));
        gc.fillArc(s * 0.24, s * 0.42, s * 0.52, s * 0.44, 180, 180, ArcType.CHORD);
        // Tongue
        gc.setFill(Color.web("#FB7185"));
        gc.fillArc(s * 0.36, s * 0.66, s * 0.28, s * 0.16, 0, 180, ArcType.CHORD);

        // Tears of joy
        gc.setFill(Color.web("#38BDF8"));
        gc.fillOval(s * 0.10, s * 0.48, s * 0.14, s * 0.18);
        gc.fillOval(s * 0.76, s * 0.48, s * 0.14, s * 0.18);
    }

    private static void drawHeartEyes(GraphicsContext gc, double s) {
        drawYellowFaceBase(gc, s);
        Color heartRed = Color.web("#EF4444");
        drawHeartShape(gc, s * 0.34, s * 0.39, s * 0.14, heartRed);
        drawHeartShape(gc, s * 0.66, s * 0.39, s * 0.14, heartRed);

        gc.setFill(Color.web("#7F1D1D"));
        gc.fillArc(s * 0.28, s * 0.48, s * 0.44, s * 0.34, 180, 180, ArcType.CHORD);
    }

    private static void drawCare(GraphicsContext gc, double s) {
        drawYellowFaceBase(gc, s);
        // Soft rosy cheeks
        gc.setFill(Color.web("#FB7185", 0.42));
        gc.fillOval(s * 0.16, s * 0.48, s * 0.18, s * 0.12);
        gc.fillOval(s * 0.66, s * 0.48, s * 0.18, s * 0.12);

        // Happy eyes
        gc.setStroke(Color.web("#451A03"));
        gc.setLineWidth(Math.max(1.4, s * 0.055));
        gc.setLineCap(StrokeLineCap.ROUND);
        gc.strokeArc(s * 0.27, s * 0.33, s * 0.14, s * 0.12, 0, 180, ArcType.OPEN);
        gc.strokeArc(s * 0.59, s * 0.33, s * 0.14, s * 0.12, 0, 180, ArcType.OPEN);

        // Smile
        gc.strokeArc(s * 0.36, s * 0.46, s * 0.28, s * 0.20, 195, 150, ArcType.OPEN);

        // Floating hearts
        drawHeartShape(gc, s * 0.22, s * 0.24, s * 0.10, Color.web("#EF4444"));
        drawHeartShape(gc, s * 0.78, s * 0.24, s * 0.10, Color.web("#EF4444"));
    }

    private static void drawWow(GraphicsContext gc, double s) {
        drawYellowFaceBase(gc, s);
        // Raised brows
        gc.setStroke(Color.web("#451A03"));
        gc.setLineWidth(Math.max(1.2, s * 0.045));
        gc.setLineCap(StrokeLineCap.ROUND);
        gc.strokeArc(s * 0.24, s * 0.22, s * 0.18, s * 0.10, 20, 140, ArcType.OPEN);
        gc.strokeArc(s * 0.58, s * 0.22, s * 0.18, s * 0.10, 20, 140, ArcType.OPEN);

        // Eyes
        gc.setFill(Color.web("#451A03"));
        gc.fillOval(s * 0.29, s * 0.34, s * 0.11, s * 0.15);
        gc.fillOval(s * 0.60, s * 0.34, s * 0.11, s * 0.15);

        // O mouth
        gc.setFill(Color.web("#7F1D1D"));
        gc.fillOval(s * 0.40, s * 0.55, s * 0.20, s * 0.25);
    }

    private static void drawSad(GraphicsContext gc, double s) {
        drawYellowFaceBase(gc, s);
        gc.setFill(Color.web("#451A03"));
        gc.fillOval(s * 0.29, s * 0.36, s * 0.11, s * 0.13);
        gc.fillOval(s * 0.60, s * 0.36, s * 0.11, s * 0.13);

        gc.setStroke(Color.web("#451A03"));
        gc.setLineWidth(Math.max(1.4, s * 0.055));
        gc.setLineCap(StrokeLineCap.ROUND);
        gc.strokeArc(s * 0.34, s * 0.62, s * 0.32, s * 0.20, 20, 140, ArcType.OPEN);

        // Tear drop
        gc.setFill(Color.web("#38BDF8"));
        gc.fillOval(s * 0.24, s * 0.54, s * 0.12, s * 0.18);
    }

    private static void drawAngry(GraphicsContext gc, double s) {
        double pad = s * 0.06;
        double d = s - pad * 2;
        LinearGradient angryGrad = new LinearGradient(0, 0, 0, 1, true, CycleMethod.NO_CYCLE,
                new Stop(0, Color.web("#F87171")),
                new Stop(0.55, Color.web("#EF4444")),
                new Stop(1, Color.web("#B91C1C")));
        gc.setFill(angryGrad);
        gc.fillOval(pad, pad, d, d);

        gc.setStroke(Color.web("#450A0A"));
        gc.setLineWidth(Math.max(1.6, s * 0.06));
        gc.setLineCap(StrokeLineCap.ROUND);
        // Furrowed brows
        gc.strokeLine(s * 0.25, s * 0.32, s * 0.42, s * 0.40);
        gc.strokeLine(s * 0.75, s * 0.32, s * 0.58, s * 0.40);

        // Eyes
        gc.setFill(Color.web("#450A0A"));
        gc.fillOval(s * 0.30, s * 0.43, s * 0.10, s * 0.10);
        gc.fillOval(s * 0.60, s * 0.43, s * 0.10, s * 0.10);

        // Frown
        gc.strokeArc(s * 0.34, s * 0.64, s * 0.32, s * 0.18, 20, 140, ArcType.OPEN);
    }

    private static void drawCool(GraphicsContext gc, double s) {
        drawYellowFaceBase(gc, s);

        // Sunglasses
        gc.setFill(Color.web("#0F172A"));
        gc.fillRoundRect(s * 0.18, s * 0.32, s * 0.28, s * 0.18, s * 0.06, s * 0.06);
        gc.fillRoundRect(s * 0.54, s * 0.32, s * 0.28, s * 0.18, s * 0.06, s * 0.06);
        gc.setStroke(Color.web("#0F172A"));
        gc.setLineWidth(Math.max(1.5, s * 0.05));
        gc.strokeLine(s * 0.46, s * 0.38, s * 0.54, s * 0.38);

        // Lens glare
        gc.setStroke(Color.web("#94A3B8", 0.8));
        gc.setLineWidth(Math.max(1.0, s * 0.03));
        gc.strokeLine(s * 0.23, s * 0.36, s * 0.28, s * 0.44);
        gc.strokeLine(s * 0.59, s * 0.36, s * 0.64, s * 0.44);

        // Confident smile
        gc.setStroke(Color.web("#451A03"));
        gc.setLineWidth(Math.max(1.4, s * 0.055));
        gc.setLineCap(StrokeLineCap.ROUND);
        gc.strokeArc(s * 0.32, s * 0.52, s * 0.36, s * 0.22, 200, 140, ArcType.OPEN);
    }

    private static void drawParty(GraphicsContext gc, double s) {
        drawYellowFaceBase(gc, s);
        // Party hat
        gc.setFill(Color.web("#3B82F6"));
        gc.fillPolygon(new double[]{s * 0.26, s * 0.50, s * 0.12},
                new double[]{s * 0.26, s * 0.06, s * 0.08}, 3);
        gc.setFill(Color.web("#EC4899"));
        gc.fillOval(s * 0.08, s * 0.05, s * 0.10, s * 0.10);

        // Happy eyes
        gc.setStroke(Color.web("#451A03"));
        gc.setLineWidth(Math.max(1.4, s * 0.055));
        gc.setLineCap(StrokeLineCap.ROUND);
        gc.strokeArc(s * 0.27, s * 0.34, s * 0.14, s * 0.12, 0, 180, ArcType.OPEN);
        gc.strokeArc(s * 0.59, s * 0.34, s * 0.14, s * 0.12, 0, 180, ArcType.OPEN);

        // Party horn
        gc.setFill(Color.web("#22C55E"));
        gc.fillPolygon(new double[]{s * 0.52, s * 0.86, s * 0.82},
                new double[]{s * 0.64, s * 0.54, s * 0.68}, 3);
    }

    private static void drawFire(GraphicsContext gc, double s) {
        LinearGradient fireGrad = new LinearGradient(0, 0, 0, 1, true, CycleMethod.NO_CYCLE,
                new Stop(0, Color.web("#FACC15")),
                new Stop(0.5, Color.web("#F97316")),
                new Stop(1, Color.web("#DC2626")));
        gc.setFill(fireGrad);
        gc.beginPath();
        gc.moveTo(s * 0.50, s * 0.08);
        gc.bezierCurveTo(s * 0.78, s * 0.34, s * 0.86, s * 0.60, s * 0.72, s * 0.82);
        gc.quadraticCurveTo(s * 0.50, s * 0.94, s * 0.28, s * 0.82);
        gc.bezierCurveTo(s * 0.14, s * 0.60, s * 0.22, s * 0.34, s * 0.50, s * 0.08);
        gc.closePath();
        gc.fill();

        // Inner yellow flame
        gc.setFill(Color.web("#FEF08A"));
        gc.fillOval(s * 0.38, s * 0.54, s * 0.24, s * 0.30);
    }

    private static void drawCelebrate(GraphicsContext gc, double s) {
        // Party popper cone
        gc.setFill(Color.web("#F59E0B"));
        gc.fillPolygon(new double[]{s * 0.14, s * 0.42, s * 0.60},
                new double[]{s * 0.86, s * 0.40, s * 0.58}, 3);
        // Confetti bursts
        gc.setFill(Color.web("#EF4444"));
        gc.fillOval(s * 0.52, s * 0.18, s * 0.12, s * 0.12);
        gc.setFill(Color.web("#3B82F6"));
        gc.fillOval(s * 0.72, s * 0.32, s * 0.12, s * 0.12);
        gc.setFill(Color.web("#22C55E"));
        gc.fillOval(s * 0.68, s * 0.62, s * 0.10, s * 0.10);
        gc.setFill(Color.web("#A855F7"));
        gc.fillOval(s * 0.34, s * 0.16, s * 0.10, s * 0.10);
    }

    private static void drawClap(GraphicsContext gc, double s) {
        gc.setFill(Color.web("#FBBF24"));
        gc.fillRoundRect(s * 0.20, s * 0.30, s * 0.30, s * 0.52, s * 0.12, s * 0.12);
        gc.setFill(Color.web("#F59E0B"));
        gc.fillRoundRect(s * 0.46, s * 0.24, s * 0.30, s * 0.54, s * 0.12, s * 0.12);

        // Motion rays
        gc.setStroke(Color.web("#3B82F6"));
        gc.setLineWidth(Math.max(1.2, s * 0.04));
        gc.setLineCap(StrokeLineCap.ROUND);
        gc.strokeLine(s * 0.24, s * 0.18, s * 0.16, s * 0.10);
        gc.strokeLine(s * 0.50, s * 0.14, s * 0.50, s * 0.06);
        gc.strokeLine(s * 0.76, s * 0.18, s * 0.84, s * 0.10);
    }

    private static void drawThanks(GraphicsContext gc, double s) {
        gc.setFill(Color.web("#FBBF24"));
        gc.fillPolygon(new double[]{s * 0.48, s * 0.22, s * 0.48},
                new double[]{s * 0.18, s * 0.80, s * 0.84}, 3);
        gc.setFill(Color.web("#F59E0B"));
        gc.fillPolygon(new double[]{s * 0.52, s * 0.78, s * 0.52},
                new double[]{s * 0.18, s * 0.80, s * 0.84}, 3);
        gc.setStroke(Color.web("#38BDF8"));
        gc.setLineWidth(Math.max(1.2, s * 0.04));
        gc.strokeLine(s * 0.50, s * 0.06, s * 0.50, s * 0.13);
    }

    private static void draw100(GraphicsContext gc, double s) {
        gc.setFill(Color.web("#EF4444"));
        gc.fillRoundRect(s * 0.10, s * 0.22, s * 0.80, s * 0.54, s * 0.14, s * 0.14);
        gc.setFill(Color.WHITE);
        gc.setFont(javafx.scene.text.Font.font("Inter", javafx.scene.text.FontWeight.EXTRA_BOLD, s * 0.34));
        gc.setTextAlign(javafx.scene.text.TextAlignment.CENTER);
        gc.fillText("100", s * 0.50, s * 0.60);
    }

    private static void drawRocket(GraphicsContext gc, double s) {
        // Flame
        gc.setFill(Color.web("#F97316"));
        gc.fillPolygon(new double[]{s * 0.22, s * 0.12, s * 0.34},
                new double[]{s * 0.66, s * 0.88, s * 0.78}, 3);
        // Body
        gc.setFill(Color.web("#E2E8F0"));
        gc.fillOval(s * 0.26, s * 0.22, s * 0.52, s * 0.52);
        // Nose cone
        gc.setFill(Color.web("#EF4444"));
        gc.fillPolygon(new double[]{s * 0.64, s * 0.86, s * 0.78},
                new double[]{s * 0.22, s * 0.14, s * 0.36}, 3);
        // Window
        gc.setFill(Color.web("#38BDF8"));
        gc.fillOval(s * 0.46, s * 0.40, s * 0.18, s * 0.18);
    }

    private static void drawSparkles(GraphicsContext gc, double s) {
        draw4PointStar(gc, s * 0.46, s * 0.48, s * 0.34, Color.web("#FACC15"));
        draw4PointStar(gc, s * 0.76, s * 0.24, s * 0.16, Color.web("#38BDF8"));
        draw4PointStar(gc, s * 0.22, s * 0.74, s * 0.14, Color.web("#FB7185"));
    }

    private static void draw4PointStar(GraphicsContext gc, double cx, double cy, double r, Color color) {
        gc.setFill(color);
        gc.beginPath();
        gc.moveTo(cx, cy - r);
        gc.quadraticCurveTo(cx, cy, cx + r, cy);
        gc.quadraticCurveTo(cx, cy, cx, cy + r);
        gc.quadraticCurveTo(cx, cy, cx - r, cy);
        gc.quadraticCurveTo(cx, cy, cx, cy - r);
        gc.closePath();
        gc.fill();
    }

    private static void drawHandshake(GraphicsContext gc, double s) {
        gc.setFill(Color.web("#FBBF24"));
        gc.fillRoundRect(s * 0.14, s * 0.38, s * 0.44, s * 0.28, s * 0.12, s * 0.12);
        gc.setFill(Color.web("#F59E0B"));
        gc.fillRoundRect(s * 0.42, s * 0.34, s * 0.44, s * 0.28, s * 0.12, s * 0.12);
    }
}

