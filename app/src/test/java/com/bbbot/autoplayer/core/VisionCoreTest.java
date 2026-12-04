package com.bbbot.autoplayer.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Random;

public class VisionCoreTest {
    private static final int WIDTH = 900;
    private static final int HEIGHT = 1500;
    private static final int LEFT = 100;
    private static final int TOP = 180;
    private static final int SIDE = 700;
    private static final int BOARD_PITCH = SIDE / 8;
    private static final int PIECE_Y = 1120;
    private static final int PIECE_PITCH = 42;
    private static final int[] PIECE_X = {217, 450, 683};

    private static final int[][] EXPECTED_BOARD = {
            {1, 1, 0, 0, 0, 0, 0, 0},
            {0, 1, 0, 0, 0, 0, 0, 0},
            {0, 0, 0, 0, 0, 1, 0, 0},
            {0, 0, 0, 0, 0, 1, 0, 0},
            {1, 1, 1, 0, 0, 0, 0, 0},
            {0, 0, 0, 0, 0, 0, 0, 0},
            {0, 0, 0, 0, 0, 0, 0, 1},
            {0, 0, 0, 0, 1, 0, 0, 0}
    };

    private static final int[][][] EXPECTED_PIECES = {
            {{1, 1}, {1, 1}, {1, 1}},
            {{1, 1, 1, 1, 1}},
            {{1, 0, 0}, {1, 1, 1}}
    };

    @Test
    public void detectsDifferentColoursTexturesAndParticles() {
        for (Theme theme : new Theme[]{
                new Theme(false, false, false),
                new Theme(true, true, false),
                new Theme(false, true, true)
        }) {
            int[] pixels = render(theme);
            VisionCore.PixelFrame frame = new VisionCore.PixelFrame(pixels, WIDTH, HEIGHT);
            BoardGeometry geometry = exactGeometry();
            VisionCore.BoardDetection board = VisionCore.detectBoard(frame, geometry);

            assertTrue(theme.toString(), board.valid);
            assertTrue(theme.toString(), board.confidence >= 0.90f);
            for (int row = 0; row < 8; row++) {
                assertArrayEquals(theme.toString(), EXPECTED_BOARD[row], board.cells[row]);
            }

            for (int index = 0; index < 3; index++) {
                VisionCore.PieceDetection piece = VisionCore.detectPiece(frame,
                        PIECE_X[index], PIECE_Y, 210, 210, PIECE_PITCH);
                assertTrue(theme + " piece " + index, piece.exists);
                assertTrue(theme + " piece confidence " + index, piece.confidence >= 0.85f);
                assertGridEquals(EXPECTED_PIECES[index], piece.shape);
                assertEquals(1, piece.shape[piece.anchorRow][piece.anchorCol]);
            }
        }
    }

    @Test
    public void geometryDetectorUsesPeriodicityInsteadOfThemeColour() {
        for (Theme theme : new Theme[]{new Theme(false, false, false), new Theme(true, true, true)}) {
            BoardGeometryDetector.Detection detection =
                    BoardGeometryDetector.detect(render(theme), WIDTH, HEIGHT);
            assertTrue(theme.toString(), detection.isUsable());
            assertNotNull(detection.geometry);
            assertEquals(LEFT, detection.geometry.minX(), BOARD_PITCH * 0.16f);
            assertEquals(TOP, detection.geometry.minY(), BOARD_PITCH * 0.16f);
            assertEquals(SIDE, detection.geometry.maxX() - detection.geometry.minX(),
                    BOARD_PITCH * 0.20f);
        }
    }

    @Test
    public void keepsFiveCellLineContiguousWhenOneTileHasLowerContrast() {
        int[] pixels = render(new Theme(false, false, false));
        int page = rgb(23, 33, 62);
        fillRect(pixels, PIECE_X[1] - 110, PIECE_Y - 120,
                PIECE_X[1] + 110, PIECE_Y + 120, page);
        for (int row = 0; row < 5; row++) {
            int color = row == 2 ? rgb(72, 92, 120) : rgb(170, 40, 210);
            drawTile(pixels, PIECE_X[1] - PIECE_PITCH / 2,
                    Math.round(PIECE_Y + (row - 2f) * PIECE_PITCH - PIECE_PITCH / 2f),
                    PIECE_PITCH, color, false);
        }
        VisionCore.PieceDetection detection = VisionCore.detectPiece(
                new VisionCore.PixelFrame(pixels, WIDTH, HEIGHT),
                PIECE_X[1], PIECE_Y, 210, 250, PIECE_PITCH);
        assertTrue(detection.exists);
        assertEquals("5x1:11111", detection.signature());
    }

    @Test
    public void rejectsGappedOneDimensionalPieceCandidates() {
        assertFalse(VisionCore.isPlausibleCandidateGrid(new int[][]{{1}, {1}, {0}, {1}}));
        assertFalse(VisionCore.isPlausibleCandidateGrid(new int[][]{{1, 0, 1, 1, 1}}));
        assertTrue(VisionCore.isPlausibleCandidateGrid(new int[][]{{1}, {1}, {1}, {1}, {1}}));
        assertTrue(VisionCore.isPlausibleCandidateGrid(new int[][]{{1, 0, 0}, {1, 1, 1}}));
    }

    @Test
    public void rejectsAStableFrameWithAnUnclearedFullLine() {
        int[] pixels = render(new Theme(false, false, false));
        for (int col = 0; col < 8; col++) {
            drawTile(pixels, LEFT + col * BOARD_PITCH, TOP + 5 * BOARD_PITCH,
                    BOARD_PITCH, rgb(235, 80, 35), false);
        }
        VisionCore.BoardDetection detection = VisionCore.detectBoard(
                new VisionCore.PixelFrame(pixels, WIDTH, HEIGHT), exactGeometry());
        assertFalse(detection.valid);
        assertTrue(detection.reason.contains("полная линия"));
    }

    private static BoardGeometry exactGeometry() {
        return new BoardGeometry(LEFT, TOP, LEFT + SIDE, TOP,
                LEFT, TOP + SIDE, LEFT + SIDE, TOP + SIDE);
    }

    private static int[] render(Theme theme) {
        int page = theme.light ? rgb(225, 215, 205) : rgb(23, 33, 62);
        int empty = theme.light ? rgb(190, 180, 170) : rgb(36, 47, 82);
        int line = theme.light ? rgb(155, 145, 140) : rgb(24, 31, 58);
        int block = theme.light ? rgb(35, 80, 180) : rgb(239, 105, 45);
        int[] pixels = new int[WIDTH * HEIGHT];
        Arrays.fill(pixels, page);
        fillRect(pixels, LEFT - 8, TOP - 8, LEFT + SIDE + 8, TOP + SIDE + 8, line);
        fillRect(pixels, LEFT, TOP, LEFT + SIDE, TOP + SIDE, empty);
        for (int index = 0; index <= 8; index++) {
            fillRect(pixels, LEFT + index * BOARD_PITCH - 2, TOP,
                    LEFT + index * BOARD_PITCH + 2, TOP + SIDE, line);
            fillRect(pixels, LEFT, TOP + index * BOARD_PITCH - 2,
                    LEFT + SIDE, TOP + index * BOARD_PITCH + 2, line);
        }
        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                if (EXPECTED_BOARD[row][col] == 1) {
                    drawTile(pixels, LEFT + col * BOARD_PITCH,
                            TOP + row * BOARD_PITCH, BOARD_PITCH, block, theme.texture);
                }
            }
        }
        drawPiece(pixels, PIECE_X[0], PIECE_Y, EXPECTED_PIECES[0], rgb(80, 220, 100), theme.texture);
        drawPiece(pixels, PIECE_X[1], PIECE_Y, EXPECTED_PIECES[1], rgb(170, 40, 210), theme.texture);
        drawPiece(pixels, PIECE_X[2], PIECE_Y, EXPECTED_PIECES[2], rgb(20, 170, 230), theme.texture);
        if (theme.effects) {
            Random random = new Random(7);
            for (int index = 0; index < 500; index++) {
                int x = LEFT + random.nextInt(SIDE);
                int y = TOP + random.nextInt(SIDE);
                pixels[y * WIDTH + x] = index % 2 == 0 ? 0xFFFFFFFF : rgb(255, 0, 200);
            }
        }
        return pixels;
    }

    private static void drawPiece(int[] pixels, int centerX, int centerY,
                                  int[][] shape, int colour, boolean texture) {
        int rows = shape.length;
        int cols = shape[0].length;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                if (shape[row][col] == 0) continue;
                int x = Math.round(centerX + (col - (cols - 1) / 2f) * PIECE_PITCH
                        - PIECE_PITCH / 2f);
                int y = Math.round(centerY + (row - (rows - 1) / 2f) * PIECE_PITCH
                        - PIECE_PITCH / 2f);
                drawTile(pixels, x, y, PIECE_PITCH, colour, texture);
            }
        }
    }

    private static void drawTile(int[] pixels, int x, int y, int size,
                                 int colour, boolean texture) {
        int gap = Math.max(2, size / 18);
        int bevel = Math.max(3, size / 7);
        fillRect(pixels, x + gap, y + gap, x + size - gap, y + size - gap, colour);
        int highlight = mix(colour, 0xFFFFFFFF, 0.35f);
        int shadow = mix(colour, 0xFF000000, 0.30f);
        fillRect(pixels, x + gap, y + gap, x + size - gap, y + gap + bevel, highlight);
        fillRect(pixels, x + gap, y + gap, x + gap + bevel, y + size - gap, highlight);
        fillRect(pixels, x + gap, y + size - gap - bevel, x + size - gap, y + size - gap, shadow);
        fillRect(pixels, x + size - gap - bevel, y + gap, x + size - gap, y + size - gap, shadow);
        if (texture) {
            Random random = new Random(x * 31L + y);
            for (int index = 0; index < size * size / 25; index++) {
                int px = x + gap + random.nextInt(Math.max(1, size - 2 * gap));
                int py = y + gap + random.nextInt(Math.max(1, size - 2 * gap));
                pixels[py * WIDTH + px] = mix(colour,
                        random.nextBoolean() ? 0xFFFFFFFF : 0xFF000000, 0.20f);
            }
        }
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

    private static void assertGridEquals(int[][] expected, int[][] actual) {
        assertEquals(expected.length, actual.length);
        for (int row = 0; row < expected.length; row++) assertArrayEquals(expected[row], actual[row]);
    }

    private static final class Theme {
        final boolean light;
        final boolean texture;
        final boolean effects;

        Theme(boolean light, boolean texture, boolean effects) {
            this.light = light;
            this.texture = texture;
            this.effects = effects;
        }

        @Override
        public String toString() {
            return "Theme{light=" + light + ", texture=" + texture + ", effects=" + effects + '}';
        }
    }
}
