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
 *
 * <p>Piece search is two-stage: a broad pitch/offset sweep evaluates every
 * lattice once (signals are shared by all window sizes), then a local
 * refinement re-scores a small neighbourhood of the best hypothesis. The
 * score rewards explaining the whole slot: strong lattice points left outside
 * the chosen window and pitch deviation from the calibrated expectation are
 * penalised, so a shorter window inside a longer piece never wins.</p>
 */
public final class VisionCore {
    private VisionCore() {}

    public static final int BOARD_SIZE = 8;
    private static final int MAX_PIECE_SIDE = 5;
    private static final int MAX_PIECE_BLOCKS = 15;

    /**
     * Coarse pitch multipliers around the calibrated expectation. The widest
     * gap is 9.7%; the refinement stage spans +-6% around the winner, so every
     * true pitch within the 0.82..1.21 sweep is reached by some hypothesis.
     */
    private static final float[] PITCH_STEPS = {0.82f, 0.90f, 0.97f, 1.04f, 1.12f, 1.21f};
    /**
     * Coarse slot-centre offsets as a fraction of pitch. A residual of up to
     * ~0.12 pitch still lands every probe inside the true tile, and the
     * refinement stage covers the remaining +-0.04 around each seed, so the
     * effective worst-case residual stays below 0.08 pitch (3px at pitch 42).
     */
    private static final float[] OFFSET_STEPS = {-0.16f, 0f, 0.16f};
    /** Fine pitch multipliers used during local refinement (covers half gaps). */
    private static final float[] FINE_PITCH_FACTORS = {0.94f, 0.97f, 1f, 1.03f, 1.06f};
    /** Fine centre offsets around the coarse winner (fraction of pitch). */
    private static final float[] FINE_OFFSET_DELTAS = {-0.04f, 0f, 0.04f};

    private static final float PITCH_PRIOR_LINEAR = 1500f;
    private static final float PITCH_PRIOR_QUADRATIC = 1500f;
    private static final float UNCOVERED_PENALTY = 200f;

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
        float positiveFloor;
        int uncovered;
        boolean known;
        boolean connected;

        String signature() {
            StringBuilder sb = new StringBuilder();
            sb.append(rows).append('x').append(cols).append(':');
            for (int[] row : grid) for (int value : row) sb.append(value);
            return sb.toString();
        }
    }

    /** Mutable accumulator shared by both search stages. */
    private static final class SearchScope {
        float maximumSignal;
        int x0;
        int y0;
        int x1;
        int y1;
        int areaWidth;
        int areaHeight;
        float expectedPitch;
        boolean clippedArea;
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
            for (int i = 0; i < evidence.length; i++) {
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
        SearchScope scope = new SearchScope();
        scope.clippedArea = slotCenterX - areaWidth / 2 < 0
                || slotCenterY - areaHeight / 2 < 0
                || slotCenterX + areaWidth / 2 >= frame.width
                || slotCenterY + areaHeight / 2 >= frame.height;
        scope.x0 = clamp(slotCenterX - areaWidth / 2, 0, frame.width - 1);
        scope.y0 = clamp(slotCenterY - areaHeight / 2, 0, frame.height - 1);
        scope.x1 = clamp(slotCenterX + areaWidth / 2, 0, frame.width - 1);
        scope.y1 = clamp(slotCenterY + areaHeight / 2, 0, frame.height - 1);
        if (scope.x1 - scope.x0 < 30 || scope.y1 - scope.y0 < 30) {
            out.confidence = 0f;
            out.reason = "Зона фигуры вне скриншота";
            return out;
        }
        scope.areaWidth = areaWidth;
        scope.areaHeight = areaHeight;
        scope.expectedPitch = expectedPitch;

        BackgroundModel background = estimateSlotBackground(frame,
                scope.x0, scope.y0, scope.x1, scope.y1);
        float basePitch = expectedPitch > 7f
                ? expectedPitch : Math.min(areaWidth, areaHeight) / 5f;
        basePitch = Math.max(8f, basePitch);
        scope.maximumSignal = 0f;

        List<PieceCandidate> candidates = new ArrayList<>();

        // Stage 1: broad pitch/offset sweep over shared lattices.
        for (float pitchStep : PITCH_STEPS) {
            float pitch = basePitch * pitchStep;
            if (pitch * 5f > Math.max(areaWidth, areaHeight) * 1.35f) continue;
            for (float offsetY : OFFSET_STEPS) {
                for (float offsetX : OFFSET_STEPS) {
                    searchLattice(frame, background, scope, candidates,
                            slotCenterX + offsetX * pitch,
                            slotCenterY + offsetY * pitch, pitch);
                }
            }
        }

        // Stage 2: local refinement around the two best distinct coarse
        // hypotheses. Every candidate from both stages is ranked together at
        // the end, so refinement can only improve, never evict, a winner.
        List<PieceCandidate> seeds = distinctTopCandidates(candidates, 2);
        for (PieceCandidate seed : seeds) {
            float centerX = latticeCenterX(seed);
            float centerY = latticeCenterY(seed);
            for (float factor : FINE_PITCH_FACTORS) {
                float pitch = seed.pitch * factor;
                if (pitch * 5f > Math.max(areaWidth, areaHeight) * 1.35f) continue;
                for (float dy : FINE_OFFSET_DELTAS) {
                    for (float dx : FINE_OFFSET_DELTAS) {
                        searchLattice(frame, background, scope, candidates,
                                centerX + dx * pitch, centerY + dy * pitch, pitch);
                    }
                }
            }
        }

        float emptyLimit = emptySlotLimit(background);
        boolean confidentEmpty = scope.maximumSignal <= emptyLimit;
        if (candidates.isEmpty()) {
            out.exists = false;
            out.confidence = confidentEmpty ? 0.94f : 0.42f;
            out.reason = confidentEmpty
                    ? "Слот уверенно пуст" : "Неоднозначный шум в слоте";
            if (scope.clippedArea) {
                out.confidence = Math.min(out.confidence, 0.55f);
                out.reason += "; зона обрезана краем экрана";
            }
            return out;
        }

        candidates.sort((a, b) -> Float.compare(b.score, a.score));
        PieceCandidate best = candidates.get(0);

        // A real piece must rise above the empty-slot noise ceiling; otherwise
        // a lucky noise pattern would masquerade as a weak piece. The ceiling
        // is derived from the slot background only: ring statistics of windows
        // that touch the piece would contaminate it.
        if (best.positiveFloor <= emptyLimit) {
            out.exists = false;
            out.confidence = confidentEmpty ? 0.92f : 0.45f;
            out.reason = confidentEmpty
                    ? "Слот уверенно пуст" : "Сигнал слабее порога пустого слота";
            if (scope.clippedArea) {
                out.confidence = Math.min(out.confidence, 0.55f);
                out.reason += "; зона обрезана краем экрана";
            }
            return out;
        }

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
        if (scope.clippedArea) {
            out.confidence = Math.min(out.confidence, 0.55f);
            out.reason += "; зона обрезана краем экрана";
        }
        return out;
    }

    /**
     * Ceiling for "the slot is empty" decisions, derived from the background
     * model only so piece rings can never raise it.
     */
    private static float emptySlotLimit(BackgroundModel background) {
        return background.spread + Math.max(8f, background.spread * 0.5f + 4f);
    }

    /** Centre of the lattice that produced the candidate (for refinement). */
    private static float latticeCenterX(PieceCandidate candidate) {
        return candidate.sourceX
                - (candidate.anchorCol - (candidate.cols - 1) * 0.5f) * candidate.pitch;
    }

    private static float latticeCenterY(PieceCandidate candidate) {
        return candidate.sourceY
                - (candidate.anchorRow - (candidate.rows - 1) * 0.5f) * candidate.pitch;
    }

    /** Top hypotheses with distinct signatures, best first. */
    private static List<PieceCandidate> distinctTopCandidates(List<PieceCandidate> candidates,
                                                              int limit) {
        List<PieceCandidate> seeds = new ArrayList<>();
        List<String> signatures = new ArrayList<>();
        PieceCandidate[] sorted = candidates.toArray(new PieceCandidate[0]);
        Arrays.sort(sorted, (a, b) -> Float.compare(b.score, a.score));
        for (PieceCandidate candidate : sorted) {
            String signature = candidate.signature();
            if (signatures.contains(signature)) continue;
            seeds.add(candidate);
            signatures.add(signature);
            if (seeds.size() >= limit) break;
        }
        return seeds;
    }

    /**
     * Evaluates one lattice (fixed centre and pitch). Signals of the odd and
     * half-step grids are measured once and shared by every window size, which
     * removes the old per-(rows,cols) re-measurement and its allocations.
     */
    private static void searchLattice(PixelFrame frame, BackgroundModel background,
                                      SearchScope scope, List<PieceCandidate> candidates,
                                      float fitCenterX, float fitCenterY, float pitch) {
        // Odd lattice: integer steps -3..3 (covers a 5-wide window plus ring).
        // Half lattice: half-integer steps -2.5..2.5 (even windows plus ring).
        float[] oddX = new float[7];
        float[] oddY = new float[7];
        float[] halfX = new float[6];
        float[] halfY = new float[6];
        for (int i = 0; i < 7; i++) {
            oddX[i] = fitCenterX + (i - 3) * pitch;
            oddY[i] = fitCenterY + (i - 3) * pitch;
        }
        for (int i = 0; i < 6; i++) {
            halfX[i] = fitCenterX + (i - 2.5f) * pitch;
            halfY[i] = fitCenterY + (i - 2.5f) * pitch;
        }

        float[][] oddOdd = new float[7][7];
        float[][] oddHalf = new float[7][6];
        float[][] halfOdd = new float[6][7];
        float[][] halfHalf = new float[6][6];
        for (int iy = 0; iy < 7; iy++) {
            for (int ix = 0; ix < 7; ix++) {
                oddOdd[iy][ix] = measurePieceSignal(frame, oddX[ix], oddY[iy], pitch, background);
            }
        }
        for (int iy = 0; iy < 7; iy++) {
            for (int ix = 0; ix < 6; ix++) {
                oddHalf[iy][ix] = measurePieceSignal(frame, halfX[ix], oddY[iy], pitch, background);
            }
        }
        for (int iy = 0; iy < 6; iy++) {
            for (int ix = 0; ix < 7; ix++) {
                halfOdd[iy][ix] = measurePieceSignal(frame, oddX[ix], halfY[iy], pitch, background);
            }
        }
        for (int iy = 0; iy < 6; iy++) {
            for (int ix = 0; ix < 6; ix++) {
                halfHalf[iy][ix] = measurePieceSignal(frame, halfX[ix], halfY[iy], pitch, background);
            }
        }

        trackMaximum(oddOdd, oddX, oddY, scope);
        trackMaximum(oddHalf, halfX, oddY, scope);
        trackMaximum(halfOdd, oddX, halfY, scope);
        trackMaximum(halfHalf, halfX, halfY, scope);

        for (int rows = 1; rows <= MAX_PIECE_SIDE; rows++) {
            if ((rows - 1) * pitch > scope.areaHeight * 0.92f) continue;
            boolean rowOdd = (rows & 1) == 1;
            for (int cols = 1; cols <= MAX_PIECE_SIDE; cols++) {
                if ((cols - 1) * pitch > scope.areaWidth * 0.92f) continue;
                boolean colOdd = (cols & 1) == 1;
                float[][] signals;
                float[] xs;
                float[] ys;
                if (rowOdd && colOdd) {
                    signals = oddOdd; xs = oddX; ys = oddY;
                } else if (rowOdd) {
                    signals = oddHalf; xs = halfX; ys = oddY;
                } else if (colOdd) {
                    signals = halfOdd; xs = oddX; ys = halfY;
                } else {
                    signals = halfHalf; xs = halfX; ys = halfY;
                }
                evaluateWindow(frame, background, scope, candidates,
                        signals, xs, ys, rows, cols, pitch, fitCenterX, fitCenterY);
            }
        }
    }

    /**
     * Tracks the strongest lattice signal, but only for points inside the
     * calibrated slot area: a tray panel edge just outside the area is not
     * evidence about this slot and would poison the empty/ambiguous decision.
     */
    private static void trackMaximum(float[][] grid, float[] xs, float[] ys, SearchScope scope) {
        for (int iy = 0; iy < grid.length; iy++) {
            if (ys[iy] < scope.y0 || ys[iy] > scope.y1) continue;
            for (int ix = 0; ix < grid[iy].length; ix++) {
                if (xs[ix] < scope.x0 || xs[ix] > scope.x1) continue;
                float value = grid[iy][ix];
                if (value > scope.maximumSignal) scope.maximumSignal = value;
            }
        }
    }

    private static void evaluateWindow(PixelFrame frame, BackgroundModel background,
                                       SearchScope scope, List<PieceCandidate> candidates,
                                       float[][] signals, float[] xs, float[] ys,
                                       int rows, int cols, float pitch,
                                       float fitCenterX, float fitCenterY) {
        int yStart;
        int xStart;
        if ((rows & 1) == 1) yStart = 3 - (rows - 1) / 2;
        else yStart = 2 - (rows - 1) / 2; // centre between indices 2 and 3
        if ((cols & 1) == 1) xStart = 3 - (cols - 1) / 2;
        else xStart = 2 - (cols - 1) / 2;

        int windowCells = rows * cols;
        float[] windowSignals = new float[windowCells];
        int index = 0;
        float maxWindowSignal = 0f;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                float value = signals[yStart + row][xStart + col];
                windowSignals[index++] = value;
                if (value > maxWindowSignal) maxWindowSignal = value;
            }
        }

        // Ring: positions just outside the window on the same lattice. Points
        // whose tile would leave the calibrated area are kept separately so a
        // neighbouring slot never contaminates the separation statistic.
        int maxRing = 2 * rows + 2 * cols + 4;
        float[] ringValues = new float[maxRing];
        float[] outsideValues = new float[maxRing];
        int ringCount = 0;
        int outsideCount = 0;
        for (int ringRow = -1; ringRow <= rows; ringRow++) {
            for (int ringCol = -1; ringCol <= cols; ringCol++) {
                if (ringRow >= 0 && ringRow < rows && ringCol >= 0 && ringCol < cols) continue;
                if (ringRow != -1 && ringRow != rows && ringCol != -1 && ringCol != cols) continue;
                int signalY = yStart + ringRow;
                int signalX = xStart + ringCol;
                if (signalY < 0 || signalY >= signals.length
                        || signalX < 0 || signalX >= signals[0].length) continue;
                float value = signals[signalY][signalX];
                ringValues[ringCount++] = value;
                float px = xs[signalX];
                float py = ys[signalY];
                float half = pitch * 0.45f;
                if (px - half < scope.x0 || px + half > scope.x1
                        || py - half < scope.y0 || py + half > scope.y1) continue;
                outsideValues[outsideCount++] = value;
            }
        }
        if (outsideCount == 0) outsideValues[outsideCount++] = 0f;
        float outsideMedian = percentileOfCopy(outsideValues, outsideCount, 0.50f);

        float required = Math.max(3.5f, background.spread * 0.10f + 2f);
        // Quick rejection: the separation and contrast tests both require the
        // strongest window cell to beat the ring median by a margin. Background
        // windows therefore cost a few additions instead of fifteen sorts.
        if (maxWindowSignal - outsideMedian < required + 1.5f) return;

        // Window cells ranked by signal, descending (primitive sort: at most 25 keys).
        int[] rankedOrder = new int[windowCells];
        for (int i = 0; i < windowCells; i++) rankedOrder[i] = i;
        for (int i = 1; i < windowCells; i++) {
            int key = rankedOrder[i];
            float keyValue = windowSignals[key];
            int j = i - 1;
            while (j >= 0 && windowSignals[rankedOrder[j]] < keyValue) {
                rankedOrder[j + 1] = rankedOrder[j];
                j--;
            }
            rankedOrder[j + 1] = key;
        }

        int maxBlocks = Math.min(MAX_PIECE_BLOCKS, windowCells);
        float[] negativeScratch = new float[windowCells + outsideCount];
        int[][] grid = new int[rows][cols];

        for (int blocks = 1; blocks <= maxBlocks; blocks++) {
            for (int[] row : grid) Arrays.fill(row, 0);
            for (int i = 0; i < blocks; i++) {
                int cell = rankedOrder[i];
                grid[cell / cols][cell % cols] = 1;
            }
            if (!isPlausibleCandidateGrid(grid)) continue;

            // positive = top-`blocks` signals (already sorted descending).
            float positiveFloor = percentileDescTop(rankedOrder, windowSignals, blocks, 0.20f);

            // negative = remaining window cells plus the in-area ring.
            int negativeCount = 0;
            for (int i = blocks; i < windowCells; i++) {
                negativeScratch[negativeCount++] = windowSignals[rankedOrder[i]];
            }
            System.arraycopy(outsideValues, 0, negativeScratch, negativeCount, outsideCount);
            negativeCount += outsideCount;
            float negativeCeiling = percentileOfCopy(negativeScratch, negativeCount, 0.88f);
            float separation = positiveFloor - negativeCeiling;
            if (separation < required
                    || positiveFloor - outsideMedian < required + 1.5f) continue;

            // Coverage: strong ring points left outside the chosen window mean
            // a shorter window is hiding inside a larger real piece.
            float coverageFloor = Math.max(required, positiveFloor * 0.55f);
            int uncovered = 0;
            for (int i = 0; i < ringCount; i++) {
                if (ringValues[i] >= coverageFloor) uncovered++;
            }

            float nextRanked = blocks < windowCells
                    ? windowSignals[rankedOrder[blocks]] : negativeCeiling;
            float rankGap = windowSignals[rankedOrder[blocks - 1]] - nextRanked;
            boolean known = isKnownShape(grid);
            boolean connected = isFourConnected(grid);
            boolean kingConnected = connected || isEightConnected(grid);
            float positiveMean = 0f;
            for (int i = 0; i < blocks; i++) positiveMean += windowSignals[rankedOrder[i]];
            positiveMean /= blocks;
            float positiveVariance = 0f;
            for (int i = 0; i < blocks; i++) {
                float difference = windowSignals[rankedOrder[i]] - positiveMean;
                positiveVariance += difference * difference;
            }
            float positiveStd = (float) Math.sqrt(positiveVariance / blocks);

            float relativePitchDeviation = scope.expectedPitch > 7f
                    ? Math.abs(pitch - scope.expectedPitch) / scope.expectedPitch : 0f;
            float pitchPenalty = PITCH_PRIOR_LINEAR * relativePitchDeviation
                    + PITCH_PRIOR_QUADRATIC * relativePitchDeviation * relativePitchDeviation;

            float score = separation * 4.2f
                    + positiveMean * 0.30f * blocks
                    + positiveMean * 0.20f
                    + Math.min(20f, Math.max(0f, rankGap)) * 0.9f
                    - positiveStd * 0.12f
                    + (known ? 40f : 0f)
                    + ((rows == 1 || cols == 1) ? blocks * 10f : 0f)
                    + (connected ? 8f : (kingConnected ? 0f : -55f))
                    - pitchPenalty
                    - uncovered * UNCOVERED_PENALTY;

            PieceCandidate candidate = new PieceCandidate();
            candidate.grid = deepCopy(grid);
            candidate.rows = rows;
            candidate.cols = cols;
            candidate.pitch = pitch;
            candidate.score = score;
            candidate.separation = separation;
            candidate.noise = Math.max(background.spread, outsideMedian);
            candidate.positiveFloor = positiveFloor;
            candidate.uncovered = uncovered;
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

    /**
     * ASC percentile of the top {@code count} entries of a descending-ordered
     * sample, computed without re-sorting.
     */
    private static float percentileDescTop(int[] descendingOrder, float[] values,
                                           int count, float fraction) {
        if (count <= 0) return 0f;
        if (count == 1) return values[descendingOrder[0]];
        float position = clamp01(fraction) * (count - 1);
        int low = (int) position;
        int high = Math.min(count - 1, low + 1);
        float part = position - low;
        // Descending order reversed is ascending order.
        float first = values[descendingOrder[count - 1 - low]];
        float second = values[descendingOrder[count - 1 - high]];
        return first + (second - first) * part;
    }

    private static float percentileOfCopy(float[] source, int count, float fraction) {
        if (count <= 0) return 0f;
        float[] copy = Arrays.copyOf(source, count);
        Arrays.sort(copy);
        return percentileSorted(copy, fraction);
    }

    private static void addBoundedCandidate(List<PieceCandidate> candidates,
                                            PieceCandidate candidate) {
        candidates.add(candidate);
        if (candidates.size() > 768) {
            candidates.sort((first, second) -> Float.compare(second.score, first.score));
            candidates.subList(384, candidates.size()).clear();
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
                                                       float centerX, float centerY,
                                                       float pitch) {
        TileMeasure out = new TileMeasure();
        float[] sides = new float[4];
        for (int side = 0; side < 4; side++) {
            float[] bevel = new float[5];
            float[] boundary = new float[5];
            for (int i = 0; i < 5; i++) {
                float along = 0.24f + i * (0.52f / 4f);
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
        for (int y = 0; y < 3; y++) {
            float v = 0.32f + y * 0.18f;
            for (int x = 0; x < 3; x++) {
                float u = 0.32f + x * 0.18f;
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
        return reachability(grid, false) >= 0;
    }

    /** King-move connectivity: every real Block Blast piece satisfies it. */
    private static boolean isEightConnected(int[][] grid) {
        return reachability(grid, true) >= 0;
    }

    /** Returns reached cell count, or -1 when the grid is not connected. */
    private static int reachability(int[][] grid, boolean diagonal) {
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
        if (total <= 1) return total;
        boolean[][] visited = new boolean[rows][cols];
        int[] queueRows = new int[rows * cols];
        int[] queueCols = new int[rows * cols];
        int head = 0, tail = 0;
        queueRows[tail] = startRow;
        queueCols[tail++] = startCol;
        visited[startRow][startCol] = true;
        int reached = 0;
        while (head < tail) {
            int row = queueRows[head];
            int col = queueCols[head++];
            reached++;
            for (int dr = -1; dr <= 1; dr++) {
                for (int dc = -1; dc <= 1; dc++) {
                    if (dr == 0 && dc == 0) continue;
                    if (!diagonal && dr != 0 && dc != 0) continue;
                    int nextRow = row + dr;
                    int nextCol = col + dc;
                    if (nextRow >= 0 && nextRow < rows && nextCol >= 0 && nextCol < cols
                            && !visited[nextRow][nextCol] && grid[nextRow][nextCol] == 1) {
                        visited[nextRow][nextCol] = true;
                        queueRows[tail] = nextRow;
                        queueCols[tail++] = nextCol;
                    }
                }
            }
        }
        return reached == total ? reached : -1;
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

    private static float percentileSorted(float[] sorted, float fraction) {
        if (sorted.length == 0) return 0f;
        float position = clamp01(fraction) * (sorted.length - 1);
        int low = (int) position;
        int high = Math.min(sorted.length - 1, low + 1);
        float part = position - low;
        return sorted[low] + (sorted[high] - sorted[low]) * part;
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
            {{1, 1}, {1, 1}, {1, 1}, {1, 1}, {1, 1}},

            // Quincunx (X): five blocks joined only through the centre. Some
            // Classic A/B pools ship it, so it must never be treated as noise.
            {{1, 0, 1}, {0, 1, 0}, {1, 0, 1}}
    };
}
