package com.bbbot.autoplayer.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pixel-only, theme-independent vision core.
 *
 * <p>The detector intentionally does not use absolute RGB thresholds. A board
 * block is recognised by a closed, four-sided tile boundary. A piece is
 * recognised by fitting a 1..5 cell lattice and comparing occupied lattice
 * points with the local slot background. This makes colour, brightness and a
 * large class of textures irrelevant. All thresholds are estimated from the
 * current screenshot.</p>
 */
public final class VisionCore {
    private VisionCore() {}

    public static final int BOARD_SIZE = 8;
    private static final int MAX_PIECE_SIDE = 5;
    private static final int MAX_PIECE_BLOCKS = 15;

    public static final class PixelFrame {
        public final int[] pixels;
        public final int width;
        public final int height;

        public PixelFrame(int[] pixels, int width, int height) {
            if (pixels == null || width <= 0 || height <= 0 || pixels.length < width * height) {
                throw new IllegalArgumentException("Invalid pixel frame");
            }
            this.pixels = pixels;
            this.width = width;
            this.height = height;
        }

        int get(int x, int y) {
            x = clamp(x, 0, width - 1);
            y = clamp(y, 0, height - 1);
            return pixels[y * width + x];
        }
    }

    public static final class BoardDetection {
        public final int[][] cells = new int[BOARD_SIZE][BOARD_SIZE];
        public final float[][] cellConfidence = new float[BOARD_SIZE][BOARD_SIZE];
        public final float[][] tileEvidence = new float[BOARD_SIZE][BOARD_SIZE];
        public float confidence;
        public float threshold;
        public boolean valid;
        public boolean fallbackUsed;
        public String reason = "";

        public int filledCount() {
            int count = 0;
            for (int[] row : cells) for (int value : row) count += value == 1 ? 1 : 0;
            return count;
        }
    }

    public static final class PieceDetection {
        public int[][] shape = new int[0][0];
        public int rows;
        public int cols;
        public boolean exists;
        public boolean knownShape;
        public float confidence;
        public int sourceX = -1;
        public int sourceY = -1;
        public int anchorRow;
        public int anchorCol;
        public float pitch;
        public float score;
        public String reason = "";

        public int blockCount() {
            int count = 0;
            for (int[] row : shape) for (int value : row) count += value == 1 ? 1 : 0;
            return count;
        }

        public String signature() {
            if (!exists) return "empty";
            StringBuilder sb = new StringBuilder();
            sb.append(rows).append('x').append(cols).append(':');
            for (int[] row : shape) for (int value : row) sb.append(value);
            return sb.toString();
        }
    }

    private static final class TileMeasure {
        float edgeFloor;
        float edgeMedian;
        int meanColor;
    }

    private static final class Cluster1D {
        float lowMean;
        float highMean;
        float lowStd;
        float highStd;
        float threshold;
        float quality;
        boolean separated;
    }

    private static final class PieceCandidate {
        int[][] grid;
        int rows;
        int cols;
        int anchorRow;
        int anchorCol;
        int sourceX;
        int sourceY;
        float pitch;
        float score;
        float separation;
        float noise;
        boolean known;
        boolean connected;

        String signature() {
            StringBuilder sb = new StringBuilder();
            sb.append(rows).append('x').append(cols).append(':');
            for (int[] row : grid) for (int value : row) sb.append(value);
            return sb.toString();
        }
    }

    public static BoardDetection detectBoard(PixelFrame frame, BoardGeometry geometry) {
        BoardDetection out = new BoardDetection();
        if (geometry == null || !geometry.isValid(frame.width, frame.height)) {
            out.valid = false;
            out.reason = "Геометрия поля вне скриншота";
            return out;
        }

        float[] evidence = new float[BOARD_SIZE * BOARD_SIZE];
        int[] centreColours = new int[evidence.length];
        int index = 0;
        for (int row = 0; row < BOARD_SIZE; row++) {
            for (int col = 0; col < BOARD_SIZE; col++) {
                TileMeasure measure = measureBoardTile(frame, geometry, row, col);
                // edgeFloor requires support on all four sides. Text, glare and
                // particles crossing only part of a cell therefore do not vote.
                float value = measure.edgeFloor;
                evidence[index] = value;
                centreColours[index] = measure.meanColor;
                out.tileEvidence[row][col] = value;
                index++;
            }
        }

        // A stable board has no complete row/column, therefore it has at least
        // eight empty cells. Starting at that guaranteed low cluster avoids
        // splitting differently coloured blocks into "medium" and "bright".
        Cluster1D edgeClusters = clusterByFirstGap(evidence, BOARD_SIZE);
        float[] sortedEvidence = evidence.clone();
        Arrays.sort(sortedEvidence);
        float median = percentileSorted(sortedEvidence, 0.50f);
        float mad = medianAbsoluteDeviation(evidence, median);
        float maximum = sortedEvidence[sortedEvidence.length - 1];

        boolean allEmpty = !edgeClusters.separated
                && maximum <= median + Math.max(4.5f, mad * 7f + 1.5f);
        float[] classifier = evidence;
        Cluster1D chosen = edgeClusters;

        if (!edgeClusters.separated && !allEmpty) {
            // Fallback for completely flat skins: compare cell interiors with
            // the grid gutters. It is deliberately marked lower-confidence;
            // automation will wait rather than guess if the split is weak.
            int gutter = estimateBoardGutterColour(frame, geometry);
            float[] colourEvidence = new float[evidence.length];
            for (int i = 0; i < colourEvidence.length; i++) {
                colourEvidence[i] = colourDistance(centreColours[i], gutter);
            }
            Cluster1D colourClusters = cluster1D(colourEvidence);
            if (colourClusters.separated) {
                classifier = colourEvidence;
                chosen = colourClusters;
                out.fallbackUsed = true;
            }
        }

        float[] confidences = new float[evidence.length];
        if (allEmpty) {
            out.threshold = median + Math.max(4.5f, mad * 7f + 1.5f);
            Arrays.fill(confidences, 0.93f);
        } else if (chosen.separated) {
            out.threshold = chosen.threshold;
            float marginScale = Math.max(2f, (chosen.highMean - chosen.lowMean) * 0.18f);
            for (int i = 0; i < classifier.length; i++) {
                boolean filled = classifier[i] > chosen.threshold;
                int row = i / BOARD_SIZE;
                int col = i % BOARD_SIZE;
                out.cells[row][col] = filled ? 1 : 0;
                float margin = Math.abs(classifier[i] - chosen.threshold) / marginScale;
                confidences[i] = 0.50f + 0.50f * clamp01(margin);
            }
        } else {
            out.valid = false;
            out.confidence = 0.20f;
            out.reason = "Нет устойчивого разделения пустых и занятых клеток";
            return out;
        }

        if (allEmpty) {
            for (int row = 0; row < BOARD_SIZE; row++) {
                Arrays.fill(out.cells[row], 0);
            }
        }
        for (int i = 0; i < confidences.length; i++) {
            out.cellConfidence[i / BOARD_SIZE][i % BOARD_SIZE] = confidences[i];
        }

        float[] sortedConfidence = confidences.clone();
        Arrays.sort(sortedConfidence);
        float robustCellConfidence = percentileSorted(sortedConfidence, 0.10f);
        float clusterConfidence = allEmpty ? 0.94f
                : clamp01(0.58f + chosen.quality * 0.32f);
        out.confidence = Math.min(robustCellConfidence, clusterConfidence);
        if (out.fallbackUsed) out.confidence = Math.min(out.confidence, 0.80f);

        if (hasFullLine(out.cells)) {
            out.valid = false;
            out.confidence = Math.min(out.confidence, 0.35f);
            out.reason = "На стабильном кадре обнаружена неочищенная полная линия";
            return out;
        }

        out.valid = true;
        out.reason = allEmpty ? "Поле уверенно пустое"
                : (out.fallbackUsed ? "Резервная классификация по фону"
                : "Четырёхсторонние границы блоков");
        return out;
    }

    public static PieceDetection detectPiece(PixelFrame frame,
                                              int slotCenterX, int slotCenterY,
                                              int areaWidth, int areaHeight,
                                              float expectedPitch) {
        PieceDetection out = new PieceDetection();
        boolean clippedArea = slotCenterX - areaWidth / 2 < 0
                || slotCenterY - areaHeight / 2 < 0
                || slotCenterX + areaWidth / 2 >= frame.width
                || slotCenterY + areaHeight / 2 >= frame.height;
        int x0 = clamp(slotCenterX - areaWidth / 2, 0, frame.width - 1);
        int y0 = clamp(slotCenterY - areaHeight / 2, 0, frame.height - 1);
        int x1 = clamp(slotCenterX + areaWidth / 2, 0, frame.width - 1);
        int y1 = clamp(slotCenterY + areaHeight / 2, 0, frame.height - 1);
        if (x1 - x0 < 30 || y1 - y0 < 30) {
            out.confidence = 0f;
            out.reason = "Зона фигуры вне скриншота";
            return out;
        }

        BackgroundModel background = estimateSlotBackground(frame, x0, y0, x1, y1);
        float basePitch = expectedPitch > 7f
                ? expectedPitch : Math.min(areaWidth, areaHeight) / 5f;
        basePitch = Math.max(8f, basePitch);

        List<PieceCandidate> candidates = new ArrayList<>();
        float maximumSignal = 0f;
        float noiseReference = Math.max(1f, background.spread);

        final float[] offsets = {-0.12f, 0f, 0.12f};
        for (int pitchStep = 0; pitchStep < 9; pitchStep++) {
            float pitch = basePitch * (0.78f + pitchStep * (0.46f / 8f));
            if (pitch * 5f > Math.max(areaWidth, areaHeight) * 1.35f) continue;

            for (float offsetY : offsets) {
                for (float offsetX : offsets) {
                    float fitCenterX = slotCenterX + offsetX * pitch;
                    float fitCenterY = slotCenterY + offsetY * pitch;

                    for (int rows = 1; rows <= MAX_PIECE_SIDE; rows++) {
                        for (int cols = 1; cols <= MAX_PIECE_SIDE; cols++) {
                            if ((rows - 1) * pitch > areaHeight * 0.92f
                                    || (cols - 1) * pitch > areaWidth * 0.92f) continue;

                            float[][] signal = new float[rows][cols];
                            List<Float> innerValues = new ArrayList<>();
                            for (int row = 0; row < rows; row++) {
                                for (int col = 0; col < cols; col++) {
                                    float px = fitCenterX + (col - (cols - 1) * 0.5f) * pitch;
                                    float py = fitCenterY + (row - (rows - 1) * 0.5f) * pitch;
                                    float value = measurePieceSignal(frame, px, py, pitch, background);
                                    signal[row][col] = value;
                                    innerValues.add(value);
                                    maximumSignal = Math.max(maximumSignal, value);
                                }
                            }

                            List<Float> outsideValues = measureCandidatePerimeter(frame,
                                    fitCenterX, fitCenterY, rows, cols, pitch,
                                    x0, y0, x1, y1, background);
                            float outsideMedian = percentile(outsideValues, 0.50f);
                            noiseReference = Math.max(noiseReference, outsideMedian);

                            List<CellScore> ranked = new ArrayList<>();
                            for (int row = 0; row < rows; row++) {
                                for (int col = 0; col < cols; col++) {
                                    ranked.add(new CellScore(row, col, signal[row][col]));
                                }
                            }
                            ranked.sort((a, b) -> Float.compare(b.value, a.value));

                            int maxBlocks = Math.min(MAX_PIECE_BLOCKS, ranked.size());
                            for (int blocks = 1; blocks <= maxBlocks; blocks++) {
                                int[][] grid = new int[rows][cols];
                                for (int i = 0; i < blocks; i++) {
                                    CellScore cell = ranked.get(i);
                                    grid[cell.row][cell.col] = 1;
                                }
                                if (!isPlausibleCandidateGrid(grid)) continue;

                                List<Float> positive = new ArrayList<>();
                                List<Float> negative = new ArrayList<>(outsideValues);
                                for (int row = 0; row < rows; row++) {
                                    for (int col = 0; col < cols; col++) {
                                        (grid[row][col] == 1 ? positive : negative)
                                                .add(signal[row][col]);
                                    }
                                }

                                float positiveFloor = percentile(positive, 0.20f);
                                // A smaller template must explain neighbouring
                                // blocks too. A high quantile prevents the old
                                // failure where a 1x1 subset won inside a 3x3.
                                float negativeCeiling = percentile(negative, 0.88f);
                                float separation = positiveFloor - negativeCeiling;
                                float required = Math.max(3.5f, background.spread * 0.10f + 2f);
                                if (separation < required
                                        || positiveFloor - outsideMedian < required + 1.5f) continue;

                                float nextValue = blocks < ranked.size()
                                        ? ranked.get(blocks).value : negativeCeiling;
                                float rankGap = ranked.get(blocks - 1).value - nextValue;
                                boolean known = isKnownShape(grid);
                                boolean connected = isFourConnected(grid);
                                float positiveMean = mean(positive);
                                float positiveStd = std(positive, positiveMean);
                                float score = separation * 4.2f
                                        + positiveMean * 0.30f * blocks
                                        + positiveMean * 0.20f
                                        + Math.min(20f, Math.max(0f, rankGap)) * 0.9f
                                        - positiveStd * 0.12f
                                        + (known ? 40f : 0f)
                                        + ((rows == 1 || cols == 1) ? blocks * 10f : 0f)
                                        + (connected ? 8f : (known ? 0f : -55f));

                                PieceCandidate candidate = new PieceCandidate();
                                candidate.grid = deepCopy(grid);
                                candidate.rows = rows;
                                candidate.cols = cols;
                                candidate.pitch = pitch;
                                candidate.score = score;
                                candidate.separation = separation;
                                candidate.noise = Math.max(background.spread, outsideMedian);
                                candidate.known = known;
                                candidate.connected = connected;

                                int[] anchor = nearestOccupiedToCentre(grid);
                                candidate.anchorRow = anchor[0];
                                candidate.anchorCol = anchor[1];
                                candidate.sourceX = Math.round(fitCenterX
                                        + (anchor[1] - (cols - 1) * 0.5f) * pitch);
                                candidate.sourceY = Math.round(fitCenterY
                                        + (anchor[0] - (rows - 1) * 0.5f) * pitch);
                                addBoundedCandidate(candidates, candidate);
                            }
                        }
                    }
                }
            }
        }

        if (candidates.isEmpty()) {
            float emptyLimit = noiseReference + Math.max(6f, background.spread * 0.35f + 3f);
            out.exists = false;
            out.confidence = maximumSignal <= emptyLimit ? 0.94f : 0.42f;
            out.reason = maximumSignal <= emptyLimit
                    ? "Слот уверенно пуст" : "Неоднозначный шум в слоте";
            if (clippedArea) {
                out.confidence = Math.min(out.confidence, 0.55f);
                out.reason += "; зона обрезана краем экрана";
            }
            return out;
        }

        candidates.sort((a, b) -> Float.compare(b.score, a.score));
        PieceCandidate best = candidates.get(0);
        PieceCandidate runner = null;
        String bestSignature = best.signature();
        for (int i = 1; i < candidates.size(); i++) {
            if (!bestSignature.equals(candidates.get(i).signature())) {
                runner = candidates.get(i);
                break;
            }
        }

        float scoreGap = runner == null ? 20f : best.score - runner.score;
        float separationQuality = best.separation / (best.noise + 8f);
        float confidence = 0.53f + clamp01(separationQuality) * 0.24f
                + clamp01(scoreGap / 30f) * 0.13f
                + (best.known ? 0.08f : 0.02f);
        confidence = clamp01(confidence);
        if (!best.known && !best.connected) confidence = Math.min(confidence, 0.64f);

        out.exists = true;
        out.shape = deepCopy(best.grid);
        out.rows = best.rows;
        out.cols = best.cols;
        out.anchorRow = best.anchorRow;
        out.anchorCol = best.anchorCol;
        out.sourceX = best.sourceX;
        out.sourceY = best.sourceY;
        out.pitch = best.pitch;
        out.score = best.score;
        out.knownShape = best.known;
        out.confidence = confidence;
        out.reason = best.known ? "Форма совпала с библиотекой"
                : (best.connected ? "Новая связная форма распознана по решётке"
                : "Новая разрывная форма требует ручной проверки");
        if (clippedArea) {
            out.confidence = Math.min(out.confidence, 0.55f);
            out.reason += "; зона обрезана краем экрана";
        }
        return out;
    }

    private static void addBoundedCandidate(List<PieceCandidate> candidates,
                                            PieceCandidate candidate) {
        candidates.add(candidate);
        if (candidates.size() > 512) {
            candidates.sort((first, second) -> Float.compare(second.score, first.score));
            candidates.subList(256, candidates.size()).clear();
        }
    }

    private static final class CellScore {
        final int row;
        final int col;
        final float value;

        CellScore(int row, int col, float value) {
            this.row = row;
            this.col = col;
            this.value = value;
        }
    }

    private static final class BackgroundModel {
        int colour;
        float spread;
    }

    private static TileMeasure measureBoardTile(PixelFrame frame, BoardGeometry geometry,
                                                int row, int col) {
        TileMeasure out = new TileMeasure();
        float[] sides = new float[4];
        for (int side = 0; side < 4; side++) {
            float[] bevel = new float[9];
            float[] boundary = new float[9];
            for (int i = 0; i < 9; i++) {
                float along = 0.22f + i * (0.56f / 8f);
                float[] a = sideCoordinates(side, 0.075f, along);
                float[] b = sideCoordinates(side, 0.29f, along);
                float[] c = sideCoordinates(side, 0.015f, along);
                float[] d = sideCoordinates(side, 0.24f, along);
                bevel[i] = boardColourDistance(frame, geometry, row, col, a, b);
                boundary[i] = boardColourDistance(frame, geometry, row, col, c, d);
            }
            Arrays.sort(bevel);
            Arrays.sort(boundary);
            sides[side] = Math.max(bevel[bevel.length / 2],
                    boundary[boundary.length / 2] * 0.88f);
        }
        float[] sorted = sides.clone();
        Arrays.sort(sorted);
        out.edgeFloor = sorted[0];
        out.edgeMedian = (sorted[1] + sorted[2]) * 0.5f;
        out.meanColor = meanBoardInteriorColour(frame, geometry, row, col);
        return out;
    }

    private static float boardColourDistance(PixelFrame frame, BoardGeometry geometry,
                                             int row, int col, float[] a, float[] b) {
        int ax = Math.round(geometry.mapX(row + a[1], col + a[0]));
        int ay = Math.round(geometry.mapY(row + a[1], col + a[0]));
        int bx = Math.round(geometry.mapX(row + b[1], col + b[0]));
        int by = Math.round(geometry.mapY(row + b[1], col + b[0]));
        return colourDistance(frame.get(ax, ay), frame.get(bx, by));
    }

    private static int meanBoardInteriorColour(PixelFrame frame, BoardGeometry geometry,
                                               int row, int col) {
        long red = 0, green = 0, blue = 0;
        int count = 0;
        for (int y = 0; y < 5; y++) {
            float v = 0.30f + y * 0.10f;
            for (int x = 0; x < 5; x++) {
                float u = 0.30f + x * 0.10f;
                int px = Math.round(geometry.mapX(row + v, col + u));
                int py = Math.round(geometry.mapY(row + v, col + u));
                int colour = frame.get(px, py);
                red += red(colour);
                green += green(colour);
                blue += blue(colour);
                count++;
            }
        }
        return rgb((int) (red / count), (int) (green / count), (int) (blue / count));
    }

    private static int estimateBoardGutterColour(PixelFrame frame, BoardGeometry geometry) {
        int[] colours = new int[2 * 7 * 8];
        int index = 0;
        for (int line = 1; line < BOARD_SIZE; line++) {
            for (int cell = 0; cell < BOARD_SIZE; cell++) {
                int vx = Math.round(geometry.mapX(cell + 0.5f, line));
                int vy = Math.round(geometry.mapY(cell + 0.5f, line));
                colours[index++] = frame.get(vx, vy);
                int hx = Math.round(geometry.mapX(line, cell + 0.5f));
                int hy = Math.round(geometry.mapY(line, cell + 0.5f));
                colours[index++] = frame.get(hx, hy);
            }
        }
        return medianColour(colours, index);
    }

    private static float[] sideCoordinates(int side, float depth, float along) {
        switch (side) {
            case 0: return new float[]{depth, along};       // left
            case 1: return new float[]{1f - depth, along};  // right
            case 2: return new float[]{along, depth};       // top
            default: return new float[]{along, 1f - depth}; // bottom
        }
    }

    private static Cluster1D clusterByFirstGap(float[] values, int minimumLowCount) {
        Cluster1D out = new Cluster1D();
        float[] sorted = values.clone();
        Arrays.sort(sorted);
        int split = -1;
        for (int index = Math.max(1, minimumLowCount); index < sorted.length; index++) {
            float lowMean = 0f;
            for (int i = 0; i < index; i++) lowMean += sorted[i];
            lowMean /= index;
            float lowVariance = 0f;
            for (int i = 0; i < index; i++) {
                float difference = sorted[i] - lowMean;
                lowVariance += difference * difference;
            }
            float lowStd = (float) Math.sqrt(lowVariance / index);
            float gap = sorted[index] - sorted[index - 1];
            float required = Math.max(4f, lowStd * 2.6f + 1.8f);
            if (gap >= required) {
                split = index;
                break;
            }
        }
        if (split < 0) return out;

        float lowSum = 0f, highSum = 0f;
        for (int i = 0; i < split; i++) lowSum += sorted[i];
        for (int i = split; i < sorted.length; i++) highSum += sorted[i];
        out.lowMean = lowSum / split;
        out.highMean = highSum / (sorted.length - split);
        float lowSq = 0f, highSq = 0f;
        for (int i = 0; i < split; i++) {
            float difference = sorted[i] - out.lowMean;
            lowSq += difference * difference;
        }
        for (int i = split; i < sorted.length; i++) {
            float difference = sorted[i] - out.highMean;
            highSq += difference * difference;
        }
        out.lowStd = (float) Math.sqrt(lowSq / split);
        out.highStd = (float) Math.sqrt(highSq / (sorted.length - split));
        out.threshold = (sorted[split - 1] + sorted[split]) * 0.5f;
        out.quality = (sorted[split] - sorted[split - 1])
                / (out.lowStd + out.highStd * 0.25f + 2f);
        out.separated = true;
        return out;
    }

    private static Cluster1D cluster1D(float[] values) {
        Cluster1D out = new Cluster1D();
        float low = Float.MAX_VALUE;
        float high = -Float.MAX_VALUE;
        for (float value : values) {
            low = Math.min(low, value);
            high = Math.max(high, value);
        }
        if (high - low < 0.001f) {
            out.lowMean = out.highMean = low;
            out.threshold = low + 1f;
            return out;
        }

        boolean[] upper = new boolean[values.length];
        for (int iteration = 0; iteration < 20; iteration++) {
            float lowSum = 0f, highSum = 0f;
            int lowCount = 0, highCount = 0;
            for (int i = 0; i < values.length; i++) {
                upper[i] = Math.abs(values[i] - high) < Math.abs(values[i] - low);
                if (upper[i]) {
                    highSum += values[i];
                    highCount++;
                } else {
                    lowSum += values[i];
                    lowCount++;
                }
            }
            if (lowCount == 0 || highCount == 0) break;
            float nextLow = lowSum / lowCount;
            float nextHigh = highSum / highCount;
            if (Math.abs(nextLow - low) + Math.abs(nextHigh - high) < 0.01f) {
                low = nextLow;
                high = nextHigh;
                break;
            }
            low = nextLow;
            high = nextHigh;
        }
        if (low > high) {
            float swap = low;
            low = high;
            high = swap;
        }

        float lowSq = 0f, highSq = 0f;
        int lowCount = 0, highCount = 0;
        for (float value : values) {
            if (Math.abs(value - high) < Math.abs(value - low)) {
                float d = value - high;
                highSq += d * d;
                highCount++;
            } else {
                float d = value - low;
                lowSq += d * d;
                lowCount++;
            }
        }
        out.lowMean = low;
        out.highMean = high;
        out.lowStd = lowCount > 0 ? (float) Math.sqrt(lowSq / lowCount) : 0f;
        out.highStd = highCount > 0 ? (float) Math.sqrt(highSq / highCount) : 0f;
        float difference = high - low;
        float required = Math.max(4f, out.lowStd * 3.2f + 2f);
        out.separated = lowCount > 0 && highCount > 0 && difference >= required;
        out.threshold = Math.min((low + high) * 0.5f,
                low + Math.max(2.8f, out.lowStd * 3f + 1.5f));
        out.quality = difference / (out.lowStd + out.highStd + 5f);
        return out;
    }

    private static BackgroundModel estimateSlotBackground(PixelFrame frame,
                                                           int x0, int y0, int x1, int y1) {
        List<Integer> samples = new ArrayList<>();
        int width = x1 - x0;
        int height = y1 - y0;
        int step = Math.max(2, Math.min(width, height) / 35);
        int bandX = Math.max(3, width / 7);
        int bandY = Math.max(3, height / 7);
        for (int y = y0; y <= y1; y += step) {
            for (int x = x0; x <= x1; x += step) {
                if (x - x0 <= bandX || x1 - x <= bandX
                        || y - y0 <= bandY || y1 - y <= bandY) {
                    samples.add(frame.get(x, y));
                }
            }
        }
        int[] raw = new int[samples.size()];
        for (int i = 0; i < raw.length; i++) raw[i] = samples.get(i);
        BackgroundModel out = new BackgroundModel();
        out.colour = medianColour(raw, raw.length);
        float[] distances = new float[raw.length];
        for (int i = 0; i < raw.length; i++) distances[i] = colourDistance(raw[i], out.colour);
        Arrays.sort(distances);
        out.spread = percentileSorted(distances, 0.70f);
        return out;
    }

    private static float measurePieceSignal(PixelFrame frame, float centerX, float centerY,
                                            float pitch, BackgroundModel background) {
        TileMeasure tile = measureAxisAlignedTile(frame, centerX, centerY, pitch);
        float colourEvidence = Math.max(0f,
                colourDistance(tile.meanColor, background.colour)
                        - background.spread * 1.35f - 2f);
        return tile.edgeFloor * 1.25f + tile.edgeMedian * 0.12f + colourEvidence * 0.58f;
    }

    private static TileMeasure measureAxisAlignedTile(PixelFrame frame,
                                                       float centerX, float centerY, float pitch) {
        TileMeasure out = new TileMeasure();
        float[] sides = new float[4];
        for (int side = 0; side < 4; side++) {
            float[] bevel = new float[7];
            float[] boundary = new float[7];
            for (int i = 0; i < 7; i++) {
                float along = 0.24f + i * (0.52f / 6f);
                float[] a = sideCoordinates(side, 0.075f, along);
                float[] b = sideCoordinates(side, 0.29f, along);
                float[] c = sideCoordinates(side, 0.015f, along);
                float[] d = sideCoordinates(side, 0.24f, along);
                bevel[i] = axisColourDistance(frame, centerX, centerY, pitch, a, b);
                boundary[i] = axisColourDistance(frame, centerX, centerY, pitch, c, d);
            }
            Arrays.sort(bevel);
            Arrays.sort(boundary);
            sides[side] = Math.max(bevel[bevel.length / 2],
                    boundary[boundary.length / 2] * 0.88f);
        }
        float[] sorted = sides.clone();
        Arrays.sort(sorted);
        out.edgeFloor = sorted[0];
        out.edgeMedian = (sorted[1] + sorted[2]) * 0.5f;
        out.meanColor = meanAxisInteriorColour(frame, centerX, centerY, pitch);
        return out;
    }

    private static float axisColourDistance(PixelFrame frame, float centerX, float centerY,
                                            float pitch, float[] a, float[] b) {
        int ax = Math.round(centerX + (a[0] - 0.5f) * pitch);
        int ay = Math.round(centerY + (a[1] - 0.5f) * pitch);
        int bx = Math.round(centerX + (b[0] - 0.5f) * pitch);
        int by = Math.round(centerY + (b[1] - 0.5f) * pitch);
        return colourDistance(frame.get(ax, ay), frame.get(bx, by));
    }

    private static int meanAxisInteriorColour(PixelFrame frame, float centerX, float centerY,
                                              float pitch) {
        long red = 0, green = 0, blue = 0;
        int count = 0;
        for (int y = 0; y < 5; y++) {
            float v = 0.30f + y * 0.10f;
            for (int x = 0; x < 5; x++) {
                float u = 0.30f + x * 0.10f;
                int colour = frame.get(Math.round(centerX + (u - 0.5f) * pitch),
                        Math.round(centerY + (v - 0.5f) * pitch));
                red += red(colour);
                green += green(colour);
                blue += blue(colour);
                count++;
            }
        }
        return rgb((int) (red / count), (int) (green / count), (int) (blue / count));
    }

    private static List<Float> measureCandidatePerimeter(PixelFrame frame,
                                                          float centerX, float centerY,
                                                          int rows, int cols, float pitch,
                                                          int x0, int y0, int x1, int y1,
                                                          BackgroundModel background) {
        List<Float> values = new ArrayList<>();
        for (int row = -1; row <= rows; row++) {
            for (int col = -1; col <= cols; col++) {
                if (row >= 0 && row < rows && col >= 0 && col < cols) continue;
                if (row != -1 && row != rows && col != -1 && col != cols) continue;
                float px = centerX + (col - (cols - 1) * 0.5f) * pitch;
                float py = centerY + (row - (rows - 1) * 0.5f) * pitch;
                float half = pitch * 0.45f;
                if (px - half < x0 || px + half > x1 || py - half < y0 || py + half > y1) continue;
                values.add(measurePieceSignal(frame, px, py, pitch, background));
            }
        }
        if (values.isEmpty()) values.add(0f);
        return values;
    }

    static boolean isPlausibleCandidateGrid(int[][] grid) {
        if (grid == null || grid.length == 0 || grid[0].length == 0) return false;
        if (!touchesEveryBoundingSide(grid)) return false;
        int rows = grid.length;
        int cols = grid[0].length;
        if (rows == 1 || cols == 1) {
            // A one-dimensional Block Blast line is contiguous. Rejecting gapped
            // masks prevents a weak cell from turning a real 5-line into 1101.
            for (int[] row : grid) {
                for (int value : row) if (value != 1) return false;
            }
        }
        return true;
    }

    private static boolean touchesEveryBoundingSide(int[][] grid) {
        int rows = grid.length;
        int cols = grid[0].length;
        boolean top = false, bottom = false, left = false, right = false;
        for (int col = 0; col < cols; col++) {
            top |= grid[0][col] == 1;
            bottom |= grid[rows - 1][col] == 1;
        }
        for (int row = 0; row < rows; row++) {
            left |= grid[row][0] == 1;
            right |= grid[row][cols - 1] == 1;
        }
        return top && bottom && left && right;
    }

    private static int[] nearestOccupiedToCentre(int[][] grid) {
        float centreRow = (grid.length - 1) * 0.5f;
        float centreCol = (grid[0].length - 1) * 0.5f;
        int bestRow = 0, bestCol = 0;
        float bestDistance = Float.MAX_VALUE;
        for (int row = 0; row < grid.length; row++) {
            for (int col = 0; col < grid[row].length; col++) {
                if (grid[row][col] != 1) continue;
                float dr = row - centreRow;
                float dc = col - centreCol;
                float distance = dr * dr + dc * dc;
                if (distance < bestDistance) {
                    bestDistance = distance;
                    bestRow = row;
                    bestCol = col;
                }
            }
        }
        return new int[]{bestRow, bestCol};
    }

    private static boolean isFourConnected(int[][] grid) {
        int rows = grid.length, cols = grid[0].length;
        int total = 0, startRow = -1, startCol = -1;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                if (grid[row][col] == 1) {
                    total++;
                    startRow = row;
                    startCol = col;
                }
            }
        }
        if (total <= 1) return true;
        boolean[][] visited = new boolean[rows][cols];
        int[] queueRows = new int[rows * cols];
        int[] queueCols = new int[rows * cols];
        int head = 0, tail = 0;
        queueRows[tail] = startRow;
        queueCols[tail++] = startCol;
        visited[startRow][startCol] = true;
        int reached = 0;
        final int[][] directions = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
        while (head < tail) {
            int row = queueRows[head];
            int col = queueCols[head++];
            reached++;
            for (int[] direction : directions) {
                int nextRow = row + direction[0];
                int nextCol = col + direction[1];
                if (nextRow >= 0 && nextRow < rows && nextCol >= 0 && nextCol < cols
                        && !visited[nextRow][nextCol] && grid[nextRow][nextCol] == 1) {
                    visited[nextRow][nextCol] = true;
                    queueRows[tail] = nextRow;
                    queueCols[tail++] = nextCol;
                }
            }
        }
        return reached == total;
    }

    public static boolean isKnownShape(int[][] grid) {
        if (grid == null || grid.length == 0) return false;
        for (int[][] known : KNOWN_SHAPES) {
            if (sameGrid(grid, known)) return true;
        }
        return false;
    }

    private static boolean sameGrid(int[][] first, int[][] second) {
        if (first.length != second.length || first[0].length != second[0].length) return false;
        for (int row = 0; row < first.length; row++) {
            for (int col = 0; col < first[row].length; col++) {
                if (first[row][col] != second[row][col]) return false;
            }
        }
        return true;
    }

    private static boolean hasFullLine(int[][] cells) {
        for (int row = 0; row < BOARD_SIZE; row++) {
            boolean full = true;
            for (int col = 0; col < BOARD_SIZE; col++) full &= cells[row][col] == 1;
            if (full) return true;
        }
        for (int col = 0; col < BOARD_SIZE; col++) {
            boolean full = true;
            for (int row = 0; row < BOARD_SIZE; row++) full &= cells[row][col] == 1;
            if (full) return true;
        }
        return false;
    }

    private static float medianAbsoluteDeviation(float[] values, float median) {
        float[] deviations = new float[values.length];
        for (int i = 0; i < values.length; i++) deviations[i] = Math.abs(values[i] - median);
        Arrays.sort(deviations);
        return percentileSorted(deviations, 0.50f);
    }

    private static float percentile(List<Float> values, float fraction) {
        if (values == null || values.isEmpty()) return 0f;
        float[] copy = new float[values.size()];
        for (int i = 0; i < copy.length; i++) copy[i] = values.get(i);
        Arrays.sort(copy);
        return percentileSorted(copy, fraction);
    }

    private static float percentileSorted(float[] sorted, float fraction) {
        if (sorted.length == 0) return 0f;
        float position = clamp01(fraction) * (sorted.length - 1);
        int low = (int) position;
        int high = Math.min(sorted.length - 1, low + 1);
        float part = position - low;
        return sorted[low] + (sorted[high] - sorted[low]) * part;
    }

    private static float mean(List<Float> values) {
        if (values.isEmpty()) return 0f;
        float sum = 0f;
        for (float value : values) sum += value;
        return sum / values.size();
    }

    private static float std(List<Float> values, float mean) {
        if (values.size() < 2) return 0f;
        float sum = 0f;
        for (float value : values) {
            float difference = value - mean;
            sum += difference * difference;
        }
        return (float) Math.sqrt(sum / values.size());
    }

    private static int medianColour(int[] colours, int count) {
        if (count <= 0) return 0xFF808080;
        int[] red = new int[count];
        int[] green = new int[count];
        int[] blue = new int[count];
        for (int i = 0; i < count; i++) {
            red[i] = red(colours[i]);
            green[i] = green(colours[i]);
            blue[i] = blue(colours[i]);
        }
        Arrays.sort(red);
        Arrays.sort(green);
        Arrays.sort(blue);
        return rgb(red[count / 2], green[count / 2], blue[count / 2]);
    }

    private static float colourDistance(int first, int second) {
        int dr = red(first) - red(second);
        int dg = green(first) - green(second);
        int db = blue(first) - blue(second);
        return (float) Math.sqrt(dr * dr + dg * dg + db * db);
    }

    private static int red(int colour) { return (colour >>> 16) & 0xFF; }
    private static int green(int colour) { return (colour >>> 8) & 0xFF; }
    private static int blue(int colour) { return colour & 0xFF; }
    private static int rgb(int red, int green, int blue) {
        return 0xFF000000 | (clamp(red, 0, 255) << 16)
                | (clamp(green, 0, 255) << 8) | clamp(blue, 0, 255);
    }

    private static int[][] deepCopy(int[][] source) {
        int[][] copy = new int[source.length][];
        for (int row = 0; row < source.length; row++) copy[row] = source[row].clone();
        return copy;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private static final int[][][] KNOWN_SHAPES = {
            {{1}},
            {{1, 1}}, {{1, 1, 1}}, {{1, 1, 1, 1}}, {{1, 1, 1, 1, 1}},
            {{1}, {1}}, {{1}, {1}, {1}}, {{1}, {1}, {1}, {1}}, {{1}, {1}, {1}, {1}, {1}},
            {{1, 1}, {1, 1}},
            {{1, 1, 1}, {1, 1, 1}, {1, 1, 1}},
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
            {{1, 0}, {0, 1}}, {{0, 1}, {1, 0}},
            {{1, 1, 1}, {1, 1, 1}}, {{1, 1}, {1, 1}, {1, 1}},
            {{1, 1, 1, 1}, {1, 1, 1, 1}}, {{1, 1}, {1, 1}, {1, 1}, {1, 1}},
            {{1, 0, 1}, {1, 1, 1}}, {{1, 1, 1}, {1, 0, 1}},
            {{1, 1}, {1, 0}, {1, 1}}, {{1, 1}, {0, 1}, {1, 1}},

            {{1, 0, 0, 0}, {1, 1, 1, 1}}, {{0, 0, 0, 1}, {1, 1, 1, 1}},
            {{1, 1, 1, 1}, {1, 0, 0, 0}}, {{1, 1, 1, 1}, {0, 0, 0, 1}},
            {{1, 1}, {1, 0}, {1, 0}, {1, 0}}, {{1, 1}, {0, 1}, {0, 1}, {0, 1}},
            {{1, 0}, {1, 0}, {1, 0}, {1, 1}}, {{0, 1}, {0, 1}, {0, 1}, {1, 1}},

            {{1, 0, 0, 0, 0}, {1, 1, 1, 1, 1}},
            {{0, 0, 0, 0, 1}, {1, 1, 1, 1, 1}},
            {{1, 1, 1, 1, 1}, {1, 0, 0, 0, 0}},
            {{1, 1, 1, 1, 1}, {0, 0, 0, 0, 1}},
            {{1, 1}, {1, 0}, {1, 0}, {1, 0}, {1, 0}},
            {{1, 1}, {0, 1}, {0, 1}, {0, 1}, {0, 1}},
            {{1, 0}, {1, 0}, {1, 0}, {1, 0}, {1, 1}},
            {{0, 1}, {0, 1}, {0, 1}, {0, 1}, {1, 1}},

            {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}},
            {{0, 0, 1}, {0, 1, 0}, {1, 0, 0}},
            {{1, 1, 1}, {0, 1, 0}, {0, 1, 0}},
            {{0, 1, 0}, {0, 1, 0}, {1, 1, 1}},
            {{1, 0, 0}, {1, 1, 1}, {1, 0, 0}},
            {{0, 0, 1}, {1, 1, 1}, {0, 0, 1}},

            {{1, 1, 1, 1, 1}, {1, 1, 1, 1, 1}},
            {{1, 1}, {1, 1}, {1, 1}, {1, 1}, {1, 1}}
    };
}
