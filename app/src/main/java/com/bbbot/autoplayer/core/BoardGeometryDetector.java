package com.bbbot.autoplayer.core;

import java.util.Arrays;

/** Finds the square 8x8 lattice from periodic edge energy, not from colour. */
public final class BoardGeometryDetector {
    private BoardGeometryDetector() {}

    public static final class Detection {
        public BoardGeometry geometry;
        public float confidence;
        public float periodicScore;
        public String reason;

        public boolean isUsable() {
            return geometry != null && confidence >= 0.58f;
        }
    }

    private static final class Candidate {
        int start;
        int side;
        double score;
        double lineMean;
        double outerSupport;
    }

    public static Detection detect(int[] pixels, int width, int height) {
        Detection out = new Detection();
        if (pixels == null || width < 160 || height < 240 || pixels.length < width * height) {
            out.reason = "Слишком маленький скриншот";
            return out;
        }

        double[] verticalProjection = new double[width];
        int topScan = Math.max(2, Math.round(height * 0.035f));
        int bottomScan = Math.min(height - 2, Math.round(height * 0.76f));
        int scanStep = Math.max(2, width / 320);
        for (int y = topScan; y < bottomScan; y += scanStep) {
            int offset = y * width;
            for (int x = 2; x < width - 2; x++) {
                verticalProjection[x] += fastColourDistance(
                        pixels[offset + x - 1], pixels[offset + x + 1]);
            }
        }
        verticalProjection = smooth(verticalProjection, Math.max(1, width / 500));

        Candidate xBest = null;
        Candidate xSecond = null;
        // In portrait Block Blast the board is deliberately the dominant
        // square. Smaller periodic regions are usually ads/social overlays or
        // a cropped portion of the board, never a safe calibration target.
        int minSide = Math.round(width * 0.70f);
        int maxSide = Math.min(width - 6, Math.round(width * 0.98f));
        for (int side = minSide; side <= maxSide; side += 2) {
            int centred = (width - side) / 2;
            int searchRadius = Math.round(width * 0.13f);
            int first = Math.max(2, centred - searchRadius);
            int last = Math.min(width - side - 2, centred + searchRadius);
            for (int start = first; start <= last; start += 2) {
                Candidate candidate = scorePeriodic(verticalProjection, start, side);
                if (candidate == null) continue;
                if (xBest == null || candidate.score > xBest.score) {
                    if (xBest != null && distinct(candidate, xBest)) xSecond = xBest;
                    xBest = candidate;
                } else if (distinct(candidate, xBest)
                        && (xSecond == null || candidate.score > xSecond.score)) {
                    xSecond = candidate;
                }
            }
        }
        if (xBest == null) {
            out.reason = "Не найдена вертикальная периодичность 8x8";
            return out;
        }

        int approximateLeft = xBest.start;
        int approximateRight = xBest.start + xBest.side;
        double[] horizontalProjection = new double[height];
        int leftScan = Math.max(2, approximateLeft);
        int rightScan = Math.min(width - 2, approximateRight);
        for (int y = 2; y < height - 2; y++) {
            int above = (y - 1) * width;
            int below = (y + 1) * width;
            for (int x = leftScan; x < rightScan; x += scanStep) {
                horizontalProjection[y] += fastColourDistance(
                        pixels[above + x], pixels[below + x]);
            }
        }
        horizontalProjection = smooth(horizontalProjection, Math.max(1, width / 500));

        Candidate yBest = null;
        Candidate ySecond = null;
        int sideTolerance = Math.max(6, Math.round(xBest.side * 0.045f));
        for (int side = xBest.side - sideTolerance; side <= xBest.side + sideTolerance; side += 2) {
            if (side <= 0 || side >= height) continue;
            int first = Math.max(2, Math.round(height * 0.025f));
            int last = Math.min(height - side - 2, Math.round(height * 0.58f));
            for (int start = first; start <= last; start += 2) {
                Candidate candidate = scorePeriodic(horizontalProjection, start, side);
                if (candidate == null) continue;
                if (yBest == null || candidate.score > yBest.score) {
                    if (yBest != null && distinct(candidate, yBest)) ySecond = yBest;
                    yBest = candidate;
                } else if (distinct(candidate, yBest)
                        && (ySecond == null || candidate.score > ySecond.score)) {
                    ySecond = candidate;
                }
            }
        }
        if (yBest == null) {
            out.reason = "Не найдена горизонтальная периодичность 8x8";
            return out;
        }

        float pitchX = xBest.side / 8f;
        float pitchY = yBest.side / 8f;
        int left = refineOuterEdge(verticalProjection, xBest.start, pitchX);
        int right = refineOuterEdge(verticalProjection, xBest.start + xBest.side, pitchX);
        int top = refineOuterEdge(horizontalProjection, yBest.start, pitchY);
        int bottom = refineOuterEdge(horizontalProjection, yBest.start + yBest.side, pitchY);

        float detectedWidth = right - left;
        float detectedHeight = bottom - top;
        if (detectedWidth < width * 0.68f || detectedHeight < width * 0.68f
                || detectedWidth / detectedHeight < 0.86f
                || detectedWidth / detectedHeight > 1.16f) {
            out.reason = "Периодическая область не похожа на квадрат";
            return out;
        }

        // The board itself is square. The lower border is normally isolated
        // from score/glow UI, while the upper border may be crossed by effects.
        // Use the reliable horizontal width to remove that one-sided bias.
        int squareTop = bottom - Math.round(detectedWidth);
        if (squareTop >= 1 && Math.abs(squareTop - top) <= detectedWidth * 0.08f) {
            top = squareTop;
            detectedHeight = bottom - top;
        }

        // The border can be several pixels thick. Preserve both independently;
        // the four-corner mapper no longer needs to force a lossy integer cell size.
        out.geometry = new BoardGeometry(left, top, right, top,
                left, bottom, right, bottom);
        double xRatio = xSecond == null ? 1.35 : xBest.score / Math.max(1.0, xSecond.score);
        double yRatio = ySecond == null ? 1.35 : yBest.score / Math.max(1.0, ySecond.score);
        double outerQuality = Math.min(xBest.outerSupport, yBest.outerSupport);
        float confidence = 0.54f
                + (float) Math.min(0.18, Math.max(0.0, xRatio - 1.0) * 0.45)
                + (float) Math.min(0.18, Math.max(0.0, yRatio - 1.0) * 0.45)
                + (float) Math.min(0.10, outerQuality * 0.10);
        out.confidence = clamp01(confidence);
        out.periodicScore = (float) Math.sqrt(Math.max(0.0, xBest.score * yBest.score));
        out.reason = "8x8 найдено по девяти периодическим границам";
        return out;
    }

    private static Candidate scorePeriodic(double[] projection, int start, int side) {
        if (start < 1 || start + side >= projection.length - 1) return null;
        float pitch = side / 8f;
        int radius = Math.max(1, Math.round(pitch * 0.045f));
        double[] lines = new double[9];
        double baseline = 0.0;
        int baselineCount = 0;
        for (int index = 0; index < 9; index++) {
            int centre = Math.round(start + index * pitch);
            lines[index] = localMaximum(projection, centre, radius);
            for (float offset : new float[]{-0.34f, 0.34f}) {
                int position = Math.round(centre + offset * pitch);
                if (position >= 0 && position < projection.length) {
                    baseline += projection[position];
                    baselineCount++;
                }
            }
        }
        baseline /= Math.max(1, baselineCount);
        double[] sorted = lines.clone();
        Arrays.sort(sorted);
        double robustMean = 0.0;
        for (int i = 0; i < 7; i++) robustMean += sorted[i];
        robustMean /= 7.0;
        double allMean = 0.0;
        for (double value : lines) allMean += value;
        allMean /= lines.length;
        double outer = Math.min(lines[0], lines[8]);
        if (outer < Math.max(1.0, allMean * 0.12)) return null;

        Candidate out = new Candidate();
        out.start = start;
        out.side = side;
        out.lineMean = allMean;
        out.outerSupport = outer / Math.max(1.0, allMean);
        out.score = robustMean - baseline * 0.35
                + (lines[0] + lines[8]) * 0.15 + outer * 0.80;
        return out.score > 0 ? out : null;
    }

    private static boolean distinct(Candidate first, Candidate second) {
        int tolerance = Math.max(5, second.side / 30);
        return Math.abs(first.start - second.start) > tolerance
                || Math.abs(first.side - second.side) > tolerance;
    }

    private static int refineOuterEdge(double[] projection, int seed, float pitch) {
        int radius = Math.max(2, Math.round(pitch * 0.09f));
        int first = Math.max(1, seed - radius);
        int last = Math.min(projection.length - 2, seed + radius);
        int best = clamp(seed, first, last);
        double bestValue = -1.0;
        for (int position = first; position <= last; position++) {
            if (projection[position] > bestValue) {
                bestValue = projection[position];
                best = position;
            }
        }
        return best;
    }

    private static double localMaximum(double[] values, int centre, int radius) {
        int first = Math.max(0, centre - radius);
        int last = Math.min(values.length - 1, centre + radius);
        double maximum = 0.0;
        for (int index = first; index <= last; index++) maximum = Math.max(maximum, values[index]);
        return maximum;
    }

    private static double[] smooth(double[] values, int radius) {
        double[] result = new double[values.length];
        double running = 0.0;
        int right = -1;
        for (int index = 0; index < values.length; index++) {
            int wantedRight = Math.min(values.length - 1, index + radius);
            while (right < wantedRight) running += values[++right];
            int remove = index - radius - 1;
            if (remove >= 0) running -= values[remove];
            int first = Math.max(0, index - radius);
            result[index] = running / (right - first + 1);
        }
        return result;
    }

    private static int fastColourDistance(int first, int second) {
        return Math.abs(((first >>> 16) & 0xFF) - ((second >>> 16) & 0xFF))
                + Math.abs(((first >>> 8) & 0xFF) - ((second >>> 8) & 0xFF))
                + Math.abs((first & 0xFF) - (second & 0xFF));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
