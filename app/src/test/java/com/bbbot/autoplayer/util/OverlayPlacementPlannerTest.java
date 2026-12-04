package com.bbbot.autoplayer.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class OverlayPlacementPlannerTest {
    @Test
    public void movesBubbleOutOfBoardAndTray() {
        OverlayPlacementPlanner.Box board =
                new OverlayPlacementPlanner.Box(35, 530, 1045, 1540);
        OverlayPlacementPlanner.Box tray =
                new OverlayPlacementPlanner.Box(20, 1600, 1060, 1970);

        OverlayPlacementPlanner.Position result = OverlayPlacementPlanner.choose(
                1080, 2400, 180, 180,
                8, 16, 8, 800, board, tray);

        assertEquals(0L, result.overlapArea);
        assertTrue(result.x == 8 || result.x == 1080 - 8 - 180);
        assertTrue("bubble must be above the board or below the tray",
                result.y + 180 <= board.top - 16 || result.y >= tray.bottom + 16);
    }

    @Test
    public void movesWideQuickDockOutsideGameRegions() {
        OverlayPlacementPlanner.Box board =
                new OverlayPlacementPlanner.Box(55, 640, 1165, 1760);
        OverlayPlacementPlanner.Box tray =
                new OverlayPlacementPlanner.Box(40, 1950, 1180, 2350);

        OverlayPlacementPlanner.Position result = OverlayPlacementPlanner.choose(
                1220, 2712, 640, 126,
                24, 28, 24, 900, board, tray);

        assertEquals(0L, result.overlapArea);
        assertTrue(result.x == 24 || result.x == 1220 - 24 - 640);
        assertTrue(result.y + 126 <= board.top - 28 || result.y >= tray.bottom + 28);
    }

    @Test
    public void keepsAlreadySafeEdgePositionStable() {
        OverlayPlacementPlanner.Box board =
                new OverlayPlacementPlanner.Box(40, 600, 1040, 1600);
        OverlayPlacementPlanner.Box tray =
                new OverlayPlacementPlanner.Box(40, 1800, 1040, 2150);

        OverlayPlacementPlanner.Position result = OverlayPlacementPlanner.choose(
                1080, 2400, 160, 160,
                8, 12, 912, 200, board, tray);

        assertEquals(0L, result.overlapArea);
        assertEquals(912, result.x);
        assertEquals(200, result.y);
    }

    @Test
    public void clampsPersistedCoordinatesInsideVisibleScreen() {
        OverlayPlacementPlanner.Position result = OverlayPlacementPlanner.choose(
                720, 1280, 150, 150,
                10, 12, 9000, -500);

        assertEquals(0L, result.overlapArea);
        assertEquals(720 - 10 - 150, result.x);
        assertEquals(10, result.y);
    }

    @Test
    public void choosesMinimumOverlapWhenNoClearSpaceExists() {
        OverlayPlacementPlanner.Box fullScreen =
                new OverlayPlacementPlanner.Box(0, 0, 500, 700);

        OverlayPlacementPlanner.Position result = OverlayPlacementPlanner.choose(
                500, 700, 100, 100,
                10, 0, 10, 300, fullScreen);

        assertEquals(10_000L, result.overlapArea);
        assertTrue(result.x == 10 || result.x == 390);
        assertTrue(result.y >= 10 && result.y <= 590);
    }
}
