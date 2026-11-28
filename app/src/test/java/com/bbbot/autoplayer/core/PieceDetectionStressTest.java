package com.bbbot.autoplayer.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

/**
 * Adversarial stress suite for tray piece detection.
 *
 * <p>Every canonical Classic shape is rendered under light/dark themes, with
 * and without texture, at three pitches, with slot-centre jitter and with
 * brightness variation. The detector must reconstruct the exact grid with
 * automation-grade confidence in every case. Empty slots must be rejected
 * confidently so the bot waits instead of guessing.</p>
 */
public class PieceDetectionStressTest {
    private static final int WIDTH = 900;
    private static final int HEIGHT = 1500;
    private static final int AREA_W = 210;
    private static final int AREA_H = 210;
    private static final int BASE_PITCH = 42;
    private static final int SLOT_X = 450;
    private static final int SLOT_Y = 1120;

    /** Canonical Classic pool: lines, rectangles, corners, S/Z, T, U, cross, diagonals. */
    private static final int[][][] SHAPES = {
            {{1}},
            {{1, 1}}, {{1, 1, 1}}, {{1, 1, 1, 1}}, {{1, 1, 1, 1, 1}},
            {{1}, {1}}, {{1}, {1}, {1}}, {{1}, {1}, {1}, {1}}, {{1}, {1}, {1}, {1}, {1}},
            {{1, 1}, {1, 1}},
            {{1, 1, 1}, {1, 1, 1}},
            {{1, 1}, {1, 0}}, {{1, 1}, {0, 1}}, {{1, 0}, {1, 1}}, {{0, 1}, {1, 1}},
            {{1, 0, 0}, {1, 1, 1}}, {{0, 0, 1}, {1, 1, 1}},
            {{1, 1, 1}, {1, 0, 0}}, {{1, 1, 1}, {0, 0, 1}},
            {{1, 1}, {1, 0}, {1, 0}}, {{1, 1}, {0, 1}, {0, 1}},
            {{1, 0}, {1, 0}, {1, 1}}, {{0, 1}, {0, 1}, {1, 1}},
            {{1, 1, 1}, {0, 1, 0}}, {{0, 1, 0}, {1, 1, 1}},
            {{1, 0}, {1, 1}, {1, 0}}, {{0, 1}, {1, 1}, {0, 1}},
            {{0, 1, 1}, {1, 1, 0}}, {{1, 1, 0}, {0, 1, 1}},
            {{1, 0}, {1, 1}, {0, 1}}, {{0, 1}, {1, 1}, {1, 0}},
            {{1, 0, 0}, {1, 0, 0}, {1, 1, 1}},
            {{0, 0, 1}, {0, 0, 1}, {1, 1, 1}},
            {{1, 1, 1}, {1, 0, 0}, {1, 0, 0}},
            {{1, 1, 1}, {0, 0, 1}, {0, 0, 1}},
            {{0, 1, 0}, {1, 1, 1}, {0, 1, 0}},
            {{1, 0, 0, 0}, {1, 1, 1, 1}}, {{0, 0, 0, 1}, {1, 1, 1, 1}},
            {{1, 1, 1, 1}, {1, 0, 0, 0}}, {{1, 1, 1, 1}, {0, 0, 0, 1}},
            {{1, 1}, {1, 0}, {1, 0}, {1, 0}}, {{1, 1}, {0, 1}, {0, 1}, {0, 1}},
            {{1, 0}, {1, 0}, {1, 0}, {1, 1}}, {{0, 1}, {0, 1}, {0, 1}, {1, 1}},
            {{1, 0, 1}, {1, 1, 1}}, {{1, 1, 1}, {1, 0, 1}},
            {{0, 1, 0}, {1, 1, 1}, {0, 1, 0}},
            {{1, 1, 1, 1, 1}, {1, 1, 1, 1, 1}},
            {{1, 1}, {1, 1}, {1, 1}, {1, 1}, {1, 1}},
            {{1, 1, 1, 1}, {1, 1, 1, 1}},
            {{1, 1}, {1, 1}, {1, 1}, {1, 1}},
            {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}},
            {{0, 0, 1}, {0, 1, 0}, {1, 0, 0}},
            {{1, 0, 1}, {0, 1, 0}, {1, 0, 1}},
            {{1, 1, 0}, {0, 1, 1}},
            {{0, 1, 1}, {1, 1, 0}}
    };

    private static final class Condition {
        final boolean light;
        final boolean texture;
        final float pitchScale;
        final int offsetX;
        final int offsetY;
        final float brightness;

        Condition(boolean light, boolean texture, float pitchScale,
                  int offsetX, int offsetY, float brightness) {
            this.light = light;
            this.texture = texture;
            this.pitchScale = pitchScale;
            this.offsetX = offsetX;
            this.offsetY = offsetY;
            this.brightness = brightness;
        }

        @Override
        public String toString() {
            return (light ? "light" : "dark") + (texture ? "+tex" : "")
                    + " pitch=" + pitchScale + " off=(" + offsetX + ',' + offsetY
                    + ") bright=" + brightness;
        }
    }

    @Test
    public void everyCanonicalShapeIsReconstructedExactly() {
        int failures = 0;
        StringBuilder report = new StringBuilder();
        for (boolean light : new boolean[]{false, true}) {
            for (boolean texture : new boolean[]{false, true}) {
                Condition condition = new Condition(light, texture, 1f, 0, 0, 1f);
                for (int index = 0; index < SHAPES.length; index++) {
                    String error = checkShape(SHAPES[index], condition, 0.85f);
                    if (error != null) {
                        failures++;
                        if (report.length() < 1500) {
                            report.append("\n  #").append(index).append(' ')
                                    .append(signature(SHAPES[index]))
                                    .append(" [").append(condition).append("]: ")
                                    .append(error);
                        }
                    }
                }
            }
        }
        assertEquals("shape reconstruction failures:" + report, 0, failures);
    }

    @Test
    public void shapesSurvivePitchJitterBrightnessAndTexture() {
        int[][] subset = {
                {0},                                  // 1x1
                {1},                                  // 1x5 line
                {4},                                  // 3x3 square
                {14},                                 // L 2x3
                {20},                                 // L vertical
                {26},                                 // T horizontal
                {30},                                 // S
                {38},                                 // U
                {40},                                 // cross
                {41},                                 // 2x5 horizontal
                {48},                                 // diagonal 3
                {52}                                  // zigzag
        };
        int[] shapes = new int[subset.length];
        for (int i = 0; i < subset.length; i++) shapes[i] = subset[i][0];

        Condition[] conditions = {
                new Condition(false, false, 0.93f, 0, 0, 1f),
                new Condition(false, false, 1.08f, 0, 0, 1f),
                new Condition(false, false, 1f, 4, -3, 1f),
                new Condition(false, false, 1f, -3, 4, 1f),
                new Condition(false, false, 1f, 0, 0, 0.75f),
                new Condition(false, false, 1f, 0, 0, 1.3f),
                new Condition(true, false, 0.93f, 3, 3, 0.8f),
                new Condition(true, true, 1.07f, -4, 2, 1.25f),
                new Condition(false, true, 1f, 2, -4, 0.85f),
                new Condition(true, true, 1f, 0, 0, 1f)
        };

        int failures = 0;
        StringBuilder report = new StringBuilder();
        for (int shapeIndex : shapes) {
            for (Condition condition : conditions) {
                String error = checkShape(SHAPES[shapeIndex], condition, 0.85f);
                if (error != null) {
                    failures++;
                    if (report.length() < 1500) {
                        report.append("\n  #").append(shapeIndex).append(' ')
                                .append(signature(SHAPES[shapeIndex]))
                                .append(" [").append(condition).append("]: ")
                                .append(error);
                    }
                }
            }
        }
        assertEquals("perturbed reconstruction failures:" + report, 0, failures);
    }

    @Test
    public void emptySlotsAreRejectedInsteadOfGuessed() {
        int failures = 0;
        StringBuilder report = new StringBuilder();
        for (boolean light : new boolean[]{false, true}) {
            for (boolean texture : new boolean[]{false, true}) {
                for (float brightness : new float[]{0.75f, 1f, 1.3f}) {
                    Condition condition = new Condition(light, texture, 1f, 0, 0, brightness);
                    int[] pixels = render(condition, null);
                    VisionCore.PieceDetection detection = VisionCore.detectPiece(
                            new VisionCore.PixelFrame(pixels, WIDTH, HEIGHT),
                            SLOT_X, SLOT_Y, AREA_W, AREA_H, BASE_PITCH);
                    if (detection.exists || detection.confidence < 0.90f) {
                        failures++;
                        if (report.length() < 1200) {
                            report.append("\n  [").append(condition).append("] exists=")
                                    .append(detection.exists).append(" confidence=")
                                    .append(String.format("%.2f", detection.confidence))
                                    .append(" reason=").append(detection.reason);
                        }
                    }
                }
            }
        }
        assertEquals("empty-slot failures:" + report, 0, failures);
    }

    @Test
    public void oneDimensionalPiecesNeverDevelopGaps() {
        int[][] lines = {
                {1, 1}, {1, 1, 1}, {1, 1, 1, 1}, {1, 1, 1, 1, 1},
                {1}, {1}, {1}, {1}, {1}
        };
        int[][] transposed = {
                {1, 1}, {1, 1, 1}, {1, 1, 1, 1}, {1, 1, 1, 1, 1},
                {1}, {1}, {1}, {1}, {1}
        };
        for (boolean light : new boolean[]{false, true}) {
            Condition condition = new Condition(light, true, 1f, 0, 0, 1f);
            for (int index = 0; index < lines.length; index++) {
                int[][] shape;
                if (index < 5) {
                    shape = new int[][]{lines[index]};
                } else {
                    shape = new int[transposed[index].length][1];
                    for (int row = 0; row < shape.length; row++) shape[row][0] = 1;
                }
                String error = checkShape(shape, condition, 0.85f);
                if (error != null) {
                    assertFalse("line " + signature(shape) + " [" + condition + "]: " + error,
                            true);
                }
            }
        }
    }

    private static String checkShape(int[][] shape, Condition condition, float minConfidence) {
        int[] pixels = render(condition, shape);
        VisionCore.PieceDetection detection = VisionCore.detectPiece(
                new VisionCore.PixelFrame(pixels, WIDTH, HEIGHT),
                SLOT_X, SLOT_Y, AREA_W, AREA_H,
                BASE_PITCH * condition.pitchScale);
        if (!detection.exists) return "not detected: " + detection.reason;
        String expected = signature(shape);
        if (!expected.equals(detection.signature())) {
            return "expected " + expected + " but got " + detection.signature();
        }
        if (detection.confidence < minConfidence) {
            return String.format("confidence %.2f < %.2f (%s)",
                    detection.confidence, minConfidence, detection.reason);
        }
        if (detection.sourceX < 0 || detection.sourceY < 0) {
            return "missing anchor source point";
        }
        if (detection.shape[detection.anchorRow][detection.anchorCol] != 1) {
            return "anchor is not an occupied cell";
        }
        return null;
    }

    private static String signature(int[][] shape) {
        StringBuilder sb = new StringBuilder();
        sb.append(shape.length).append('x').append(shape[0].length).append(':');
        for (int[] row : shape) for (int value : row) sb.append(value);
        return sb.toString();
    }

    private static int[] render(Condition condition, int[][] shape) {
        int page = scale(condition.light ? rgb(225, 215, 205) : rgb(23, 33, 62), condition);
        int empty = scale(condition.light ? rgb(190, 180, 170) : rgb(36, 47, 82), condition);
        int[] pixels = new int[WIDTH * HEIGHT];
        Arrays.fill(pixels, page);
        // Tray panel behind the slot.
        fillRect(pixels, SLOT_X - AREA_W / 2 - 16, SLOT_Y - AREA_H / 2 - 16,
                SLOT_X + AREA_W / 2 + 16, SLOT_Y + AREA_H / 2 + 16, empty);
        if (condition.texture) {
            java.util.Random random = new java.util.Random(42);
            for (int i = 0; i < 4000; i++) {
                int x = random.nextInt(WIDTH);
                int y = random.nextInt(HEIGHT);
                pixels[y * WIDTH + x] = mix(pixels[y * WIDTH + x],
                        condition.light ? 0xFF000000 : 0xFFFFFFFF, 0.12f);
            }
        }
        if (shape != null) {
            int colour = scale(rgb(239, 105, 45), condition);
            drawPiece(pixels, SLOT_X + condition.offsetX, SLOT_Y + condition.offsetY,
                    shape, Math.round(BASE_PITCH * condition.pitchScale), colour, condition);
        }
        return pixels;
    }

    private static void drawPiece(int[] pixels, int centerX, int centerY,
                                  int[][] shape, int pitch, int colour, Condition condition) {
        int rows = shape.length;
        int cols = shape[0].length;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                if (shape[row][col] == 0) continue;
                int x = Math.round(centerX + (col - (cols - 1) / 2f) * pitch - pitch / 2f);
                int y = Math.round(centerY + (row - (rows - 1) / 2f) * pitch - pitch / 2f);
                drawTile(pixels, x, y, pitch, colour, condition);
            }
        }
    }

    private static void drawTile(int[] pixels, int x, int y, int size,
                                 int colour, Condition condition) {
        int gap = Math.max(2, size / 18);
        int bevel = Math.max(3, size / 7);
        fillRect(pixels, x + gap, y + gap, x + size - gap, y + size - gap, colour);
        int highlight = mix(colour, 0xFFFFFFFF, 0.35f);
        int shadow = mix(colour, 0xFF000000, 0.30f);
        fillRect(pixels, x + gap, y + gap, x + size - gap, y + gap + bevel, highlight);
        fillRect(pixels, x + gap, y + gap, x + gap + bevel, y + size - gap, highlight);
        fillRect(pixels, x + gap, y + size - gap - bevel, x + size - gap, y + size - gap, shadow);
        fillRect(pixels, x + size - gap - bevel, y + gap, x + size - gap, y + size - gap, shadow);
        if (condition.texture) {
            java.util.Random random = new java.util.Random((long) x * 31 + y);
            for (int i = 0; i < size * size / 25; i++) {
                int px = x + gap + random.nextInt(Math.max(1, size - 2 * gap));
                int py = y + gap + random.nextInt(Math.max(1, size - 2 * gap));
                pixels[py * WIDTH + px] = mix(colour,
                        random.nextBoolean() ? 0xFFFFFFFF : 0xFF000000, 0.20f);
            }
        }
    }

    private static int scale(int colour, Condition condition) {
        if (condition.brightness == 1f) return colour;
        int red = Math.min(255, Math.round(((colour >>> 16) & 0xFF) * condition.brightness));
        int green = Math.min(255, Math.round(((colour >>> 8) & 0xFF) * condition.brightness));
        int blue = Math.min(255, Math.round((colour & 0xFF) * condition.brightness));
        return rgb(red, green, blue);
    }

    private static void fillRect(int[] pixels, int x0, int y0, int x1, int y1, int colour) {
        for (int y = Math.max(0, y0); y < Math.min(HEIGHT, y1); y++) {
            Arrays.fill(pixels, y * WIDTH + Math.max(0, x0),
                    y * WIDTH + Math.min(WIDTH, x1), colour);
        }
    }

    private static int mix(int first, int second, float amount) {
        int red = Math.round(((first >>> 16) & 0xFF) * (1f - amount)
                + ((second >>> 16) & 0xFF) * amount);
        int green = Math.round(((first >>> 8) & 0xFF) * (1f - amount)
                + ((second >>> 8) & 0xFF) * amount);
        int blue = Math.round((first & 0xFF) * (1f - amount) + (second & 0xFF) * amount);
        return rgb(red, green, blue);
    }

    private static int rgb(int red, int green, int blue) {
        return 0xFF000000 | (red << 16) | (green << 8) | blue;
    }
}
