package com.bbbot.autoplayer.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;

import org.junit.Test;

/**
 * Regression coverage on real game frames captured from the target skins:
 * wood with multicolour blocks, wood with purple/orange blocks and blue with
 * green blocks. The reader must reproduce every cell exactly; frames that
 * genuinely contain an uncleared full line (caught mid-clear) must still be
 * rejected as unstable instead of being played.
 */
public class RealBoardRegressionTest {

    /** Wood theme, purple/blue/green/cyan blocks; row 4 is a real full line. */
    private static final String[] MULTICOLOR = {
            "###.###.",
            "..##.##.",
            "#.#.####",
            ".#######",
            "########",
            "#.######",
            "#.####..",
            "##...#.#",
    };

    /** Wood theme, purple/orange blocks; row 0 is a real full line. */
    private static final String[] WOOD_ORANGE = {
            "########",
            "..##.##.",
            "###...##",
            ".#.#####",
            "###.####",
            "#.#..###",
            "######..",
            ".####.##",
    };

    /** Blue theme, green blocks; a mid-game board with no full line. */
    private static final String[] BLUE_GREEN = {
            ".......#",
            "...#....",
            "...#.#.#",
            "...#.###",
            ".....###",
            ".....#.#",
            ".....#.#",
            ".......#",
    };

    /**
     * Reads a palette-packed frame: gzip([width:4][height:4][128*RGB palette][pixel indices]).
     * Android unit tests have no java.awt/ImageIO, and a palette snapshot keeps
     * the exact pixels the offline calibration was run against.
     */
    private static VisionCore.PixelFrame load(String resource) throws IOException {
        try (InputStream raw = RealBoardRegressionTest.class.getResourceAsStream(resource)) {
            try (DataInputStream in = new DataInputStream(new GZIPInputStream(raw))) {
                int width = in.readInt();
                int height = in.readInt();
                byte[] palette = new byte[128 * 3];
                in.readFully(palette);
                byte[] indices = new byte[width * height];
                in.readFully(indices);
                int[] pixels = new int[width * height];
                for (int i = 0; i < pixels.length; i++) {
                    int p = indices[i] & 0xFF;
                    pixels[i] = 0xFF000000
                            | ((palette[3 * p] & 0xFF) << 16)
                            | ((palette[3 * p + 1] & 0xFF) << 8)
                            | (palette[3 * p + 2] & 0xFF);
                }
                return new VisionCore.PixelFrame(pixels, width, height);
            }
        }
    }

    private static BoardGeometry fullFrameGeometry(VisionCore.PixelFrame frame) {
        float w = frame.width;
        float h = frame.height;
        return new BoardGeometry(0f, 0f, w, 0f, 0f, h, w, h);
    }

    private static void assertCells(String[] expected, VisionCore.BoardDetection board) {
        for (int row = 0; row < 8; row++) {
            int[] want = new int[8];
            for (int col = 0; col < 8; col++) {
                want[col] = expected[row].charAt(col) == '#' ? 1 : 0;
            }
            assertArrayEquals("row " + row + " of\n" + String.join("\n", expected)
                    + "\nbut was\n" + grid(board), want, board.cells[row]);
        }
    }

    private static String grid(VisionCore.BoardDetection board) {
        StringBuilder sb = new StringBuilder();
        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                sb.append(board.cells[row][col] == 1 ? '#' : '.');
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    @Test
    public void detectorFindsGeometryOnEveryRealSkin() throws IOException {
        String[] resources = {"/realboard/multicolor.pal.gz", "/realboard/wood_orange.pal.gz",
                "/realboard/blue_green.pal.gz"};
        for (String resource : resources) {
            VisionCore.PixelFrame frame = load(resource);
            BoardGeometryDetector.Detection d =
                    BoardGeometryDetector.detect(frame.pixels, frame.width, frame.height);
            assertTrue(resource + " usable: " + d.reason, d.isUsable());
            assertTrue(resource + " confidence " + d.confidence, d.confidence >= 0.70f);
            BoardGeometry g = d.geometry;
            assertEquals(resource + " left edge", 0f, g.topLeftX, 24f);
            assertEquals(resource + " top edge", 0f, g.topLeftY, 24f);
            assertEquals(resource + " right edge", (float) frame.width, g.topRightX, 24f);
            assertEquals(resource + " bottom edge", (float) frame.height, g.bottomLeftY, 24f);
        }
    }

    @Test
    public void readsMulticolorWoodFrameCellByCell() throws IOException {
        VisionCore.PixelFrame frame = load("/realboard/multicolor.pal.gz");
        VisionCore.BoardDetection board = VisionCore.detectBoard(frame, fullFrameGeometry(frame));
        assertCells(MULTICOLOR, board);
        // The frame was captured while completed lines were still on screen;
        // the reader must see the cells and the stability gate must reject it.
        assertEquals("На стабильном кадре обнаружена неочищенная полная линия", board.reason);
        assertTrue(!board.valid);
    }

    @Test
    public void readsPurpleOrangeWoodFrameCellByCell() throws IOException {
        VisionCore.PixelFrame frame = load("/realboard/wood_orange.pal.gz");
        VisionCore.BoardDetection board = VisionCore.detectBoard(frame, fullFrameGeometry(frame));
        assertCells(WOOD_ORANGE, board);
        assertEquals("На стабильном кадре обнаружена неочищенная полная линия", board.reason);
        assertTrue(!board.valid);
    }

    @Test
    public void readsBlueThemeFrameWithHighConfidence() throws IOException {
        VisionCore.PixelFrame frame = load("/realboard/blue_green.pal.gz");
        VisionCore.BoardDetection board = VisionCore.detectBoard(frame, fullFrameGeometry(frame));
        assertCells(BLUE_GREEN, board);
        assertTrue("must be playable, reason=" + board.reason, board.valid);
        assertTrue("confidence " + board.confidence, board.confidence >= 0.90f);
    }
}
