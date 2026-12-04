package com.bbbot.autoplayer.util;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java placement helper for the compact overlay bubble.
 *
 * <p>The planner first minimises overlap with protected game regions (board and
 * piece tray), then prefers a horizontal screen edge, and only then minimises
 * movement from the user's previous position. Candidate coordinates include
 * every protected-region boundary, so it can find gaps above, below or beside
 * the board instead of assuming one particular device layout.</p>
 */
public final class OverlayPlacementPlanner {
    private OverlayPlacementPlanner() {}

    public static final class Box {
        public final int left;
        public final int top;
        public final int right;
        public final int bottom;

        public Box(int left, int top, int right, int bottom) {
            this.left = Math.min(left, right);
            this.top = Math.min(top, bottom);
            this.right = Math.max(left, right);
            this.bottom = Math.max(top, bottom);
        }

        Box expanded(int amount) {
            int safeAmount = Math.max(0, amount);
            return new Box(left - safeAmount, top - safeAmount,
                    right + safeAmount, bottom + safeAmount);
        }
    }

    public static final class Position {
        public final int x;
        public final int y;
        /** Overlap with clearance-expanded protected regions, in pixels squared. */
        public final long overlapArea;

        Position(int x, int y, long overlapArea) {
            this.x = x;
            this.y = y;
            this.overlapArea = overlapArea;
        }
    }

    public static Position choose(int screenWidth, int screenHeight,
                                  int overlayWidth, int overlayHeight,
                                  int margin, int clearance,
                                  int currentX, int currentY,
                                  Box... protectedRegions) {
        int safeScreenWidth = Math.max(1, screenWidth);
        int safeScreenHeight = Math.max(1, screenHeight);
        int safeOverlayWidth = Math.max(1, Math.min(overlayWidth, safeScreenWidth));
        int safeOverlayHeight = Math.max(1, Math.min(overlayHeight, safeScreenHeight));
        int safeMargin = Math.max(0, Math.min(margin,
                Math.min(safeScreenWidth, safeScreenHeight) / 3));

        int minX = Math.min(safeMargin, Math.max(0, safeScreenWidth - safeOverlayWidth));
        int minY = Math.min(safeMargin, Math.max(0, safeScreenHeight - safeOverlayHeight));
        int maxX = Math.max(minX, safeScreenWidth - safeMargin - safeOverlayWidth);
        int maxY = Math.max(minY, safeScreenHeight - safeMargin - safeOverlayHeight);
        int clampedCurrentX = clamp(currentX, minX, maxX);
        int clampedCurrentY = clamp(currentY, minY, maxY);

        Box[] guarded = expandAll(protectedRegions, clearance);
        List<Integer> candidateX = new ArrayList<>();
        List<Integer> candidateY = new ArrayList<>();
        addCandidate(candidateX, minX, minX, maxX);
        addCandidate(candidateX, maxX, minX, maxX);
        addCandidate(candidateX, clampedCurrentX, minX, maxX);
        addCandidate(candidateY, minY, minY, maxY);
        addCandidate(candidateY, maxY, minY, maxY);
        addCandidate(candidateY, clampedCurrentY, minY, maxY);

        for (Box box : guarded) {
            addCandidate(candidateX, box.left - safeOverlayWidth, minX, maxX);
            addCandidate(candidateX, box.right, minX, maxX);
            addCandidate(candidateY, box.top - safeOverlayHeight, minY, maxY);
            addCandidate(candidateY, box.bottom, minY, maxY);
        }

        int bestX = clampedCurrentX;
        int bestY = clampedCurrentY;
        long bestOverlap = Long.MAX_VALUE;
        int bestEdgeDistance = Integer.MAX_VALUE;
        long bestMovement = Long.MAX_VALUE;

        for (int x : candidateX) {
            for (int y : candidateY) {
                long overlap = overlapArea(x, y, safeOverlayWidth, safeOverlayHeight, guarded);
                int edgeDistance = Math.min(x - minX, maxX - x);
                long dx = (long) x - clampedCurrentX;
                long dy = (long) y - clampedCurrentY;
                long movement = dx * dx + dy * dy;
                if (overlap < bestOverlap
                        || (overlap == bestOverlap && edgeDistance < bestEdgeDistance)
                        || (overlap == bestOverlap && edgeDistance == bestEdgeDistance
                        && movement < bestMovement)) {
                    bestX = x;
                    bestY = y;
                    bestOverlap = overlap;
                    bestEdgeDistance = edgeDistance;
                    bestMovement = movement;
                }
            }
        }
        return new Position(bestX, bestY, bestOverlap == Long.MAX_VALUE ? 0L : bestOverlap);
    }

    private static Box[] expandAll(Box[] boxes, int clearance) {
        if (boxes == null || boxes.length == 0) return new Box[0];
        List<Box> expanded = new ArrayList<>();
        for (Box box : boxes) {
            if (box != null && box.right > box.left && box.bottom > box.top) {
                expanded.add(box.expanded(clearance));
            }
        }
        return expanded.toArray(new Box[0]);
    }

    private static long overlapArea(int x, int y, int width, int height, Box[] boxes) {
        long total = 0L;
        int right = x + width;
        int bottom = y + height;
        for (Box box : boxes) {
            int overlapWidth = Math.max(0, Math.min(right, box.right) - Math.max(x, box.left));
            int overlapHeight = Math.max(0, Math.min(bottom, box.bottom) - Math.max(y, box.top));
            total += (long) overlapWidth * overlapHeight;
        }
        return total;
    }

    private static void addCandidate(List<Integer> values, int value, int min, int max) {
        int clamped = clamp(value, min, max);
        if (!values.contains(clamped)) values.add(clamped);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
