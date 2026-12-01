package com.bbbot.autoplayer.core;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import com.bbbot.autoplayer.util.CalibrationData;

import java.io.File;
import java.util.Arrays;

/** Coordinates temporal capture, the pure vision core and confidence gating. */
public class ScreenAnalyzer {
    private static final String TAG = "ScreenAnalyzer";
    public static final String SCREENSHOT_PATH = "/data/local/tmp/bbbot.png";
    private static final int TEMPORAL_FRAMES = 3;

    private CalibrationData cal;
    private final BoardState board = new BoardState();
    private final Piece[] pieces = {new Piece(0), new Piece(1), new Piece(2)};
    private Bitmap lastBitmap;
    private boolean ownsLastBitmap;
    private final StringBuilder log = new StringBuilder();

    private float boardConfidence;
    private final float[] pieceConfidence = new float[3];
    private float temporalStability = 1f;
    private int temporalFrameCount;
    private boolean temporalConsensusRequired;
    private float analysisConfidence;
    private boolean reliable;
    private String reliabilityReason = "Анализ ещё не выполнялся";

    public ScreenAnalyzer(CalibrationData cal) {
        this.cal = cal;
    }

    public void updateCalibration(CalibrationData cal) {
        this.cal = cal;
    }

    public BoardState getBoard() { return board; }
    public Piece getPiece(int index) { return pieces[index]; }
    public Bitmap getLastBitmap() { return lastBitmap; }
    public String getAnalysisLog() { return log.toString(); }
    public float getBoardConfidence() { return boardConfidence; }
    public float getPieceConfidence(int index) { return pieceConfidence[index]; }
    public float getTemporalStability() { return temporalStability; }
    public int getTemporalFrameCount() { return temporalFrameCount; }
    public boolean hasTemporalConsensus() { return temporalFrameCount >= 3; }
    public float getAnalysisConfidence() { return analysisConfidence; }
    public boolean isReliable() { return reliable; }
    public String getReliabilityReason() { return reliabilityReason; }

    public void release() {
        if (ownsLastBitmap && lastBitmap != null && !lastBitmap.isRecycled()) lastBitmap.recycle();
        lastBitmap = null;
        ownsLastBitmap = false;
    }

    /**
     * Captures three frames and analyses their per-channel median. Transient
     * particles, highlights and line-clear flashes disappear instead of being
     * mistaken for blocks. The three frames are taken inside one root session
     * (fallback: one session per frame), which removes two `su` startups —
     * the largest fixed cost of every analysis cycle.
     */
    public boolean captureAndAnalyze() {
        log.setLength(0);
        int[][] frames = new int[TEMPORAL_FRAMES][];
        int[] dimensions = new int[2];
        int captured = 0;

        try {
            String[] batchPaths = captureThreeFramesBatch();
            if (batchPaths != null) {
                for (String path : batchPaths) {
                    int[] pixels = decodeFramePixels(path, dimensions);
                    if (pixels != null) frames[captured++] = pixels;
                }
            }
            if (captured == 0) {
                // Fallback: some root shells reject compound commands.
                for (int index = 0; index < TEMPORAL_FRAMES; index++) {
                    File file = new File(SCREENSHOT_PATH);
                    if (file.exists()) file.delete();
                    Process process = Runtime.getRuntime().exec(new String[]{"su", "-c",
                            "screencap -p " + SCREENSHOT_PATH
                                    + " && chmod 644 " + SCREENSHOT_PATH});
                    int exit = process.waitFor();
                    process.getInputStream().close();
                    process.getErrorStream().close();
                    process.getOutputStream().close();
                    if (exit == 0) {
                        int[] pixels = decodeFramePixels(SCREENSHOT_PATH, dimensions);
                        if (pixels != null) frames[captured++] = pixels;
                    }
                    if (index + 1 < TEMPORAL_FRAMES) Thread.sleep(70);
                }
            }
        } catch (OutOfMemoryError memoryError) {
            Log.e(TAG, "Temporal capture OOM; using available frame", memoryError);
        } catch (Exception error) {
            Log.e(TAG, "Temporal capture failed", error);
        }

        int width = dimensions[0];
        int height = dimensions[1];
        if (captured == 0 || width <= 0 || height <= 0) {
            L("❌ Не удалось получить скриншот");
            reliable = false;
            reliabilityReason = "Нет скриншота";
            return false;
        }

        temporalFrameCount = captured;
        temporalConsensusRequired = true;
        temporalStability = captured >= 2
                ? calculateTemporalStability(frames, captured, width, height) : 0.65f;
        int[] median = captured >= 3
                ? temporalMedian(frames[0], frames[1], frames[2]) : frames[captured - 1];
        Bitmap bitmap = Bitmap.createBitmap(median, width, height, Bitmap.Config.ARGB_8888);
        setLastBitmap(bitmap, true);
        analyzePixels(median, width, height, temporalStability);
        return true;
    }

    /** Analyses a gallery/test bitmap. Ownership remains with the caller. */
    public boolean analyzeFromBitmap(Bitmap bitmap) {
        log.setLength(0);
        if (bitmap == null || bitmap.isRecycled()) return false;
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        setLastBitmap(bitmap, false);
        temporalFrameCount = 1;
        temporalConsensusRequired = false;
        temporalStability = 1f;
        analyzePixels(pixels, width, height, temporalStability);
        return true;
    }

    private void analyzePixels(int[] pixels, int width, int height, float stability) {
        long started = System.currentTimeMillis();
        cal.scaleToScreen(width, height);
        BoardGeometry geometry = refineGeometryIfSafe(pixels, width, height, cal.toBoardGeometry());
        L("📐 " + width + "×" + height + " | " + geometry);
        if (temporalFrameCount >= 2) {
            L(String.format("🎞 temporal stability=%.2f frames=%d",
                    stability, temporalFrameCount));
        } else {
            L("🎞 static image: temporal consensus not measured");
        }

        VisionCore.PixelFrame frame = new VisionCore.PixelFrame(pixels, width, height);
        VisionCore.BoardDetection boardDetection = VisionCore.detectBoard(frame, geometry);
        boardConfidence = boardDetection.confidence;
        for (int row = 0; row < BoardState.SIZE; row++) {
            System.arraycopy(boardDetection.cells[row], 0, board.cells[row], 0, BoardState.SIZE);
        }

        L("\n📋 ПОЛЕ: " + boardDetection.reason);
        L(String.format("confidence=%.2f threshold=%.1f occupied=%d/64%s",
                boardDetection.confidence, boardDetection.threshold,
                boardDetection.filledCount(), boardDetection.fallbackUsed ? " fallback" : ""));
        logGrid(board.cells);

        int areaWidth = cal.pieceAreaW > 0 ? cal.pieceAreaW
                : Math.round(geometry.averageCellSize() * 2.5f);
        int areaHeight = cal.pieceAreaH > 0 ? cal.pieceAreaH : areaWidth;
        // Only a validated calibration may supply the piece pitch; the shipped
        // default (63 px at 1080p) is ~10 % off on real devices and the pitch
        // prior then punished every candidate fitted to the true cell size.
        float expectedPitch = cal.validationConfidence >= 0.5f && cal.pieceCellSize > 7
                ? cal.pieceCellSize
                : geometry.averageCellSize() * 0.48f;

        L("\n🧩 ФИГУРЫ:");
        // Hard slot bounds from the calibrated tray row: the tray-Y search may
        // probe several steps away, but a candidate must never assemble itself
        // out of pixels belonging to the board or the scoreboard. The bottom is
        // allowed to stretch: scaled-to-fit pieces (five-long bars) extend well
        // below a piecesY that sits near the top of the tray, and clipping them
        // there truncated every tall shape to its first cells. The top never
        // reaches the board because it is clamped below the board's bottom edge.
        int containY0 = Math.max(cal.piecesY - areaHeight / 2,
                Math.round(geometry.maxY()) + 12);
        int containY1 = cal.piecesY + areaHeight / 2
                + Math.round(areaHeight * 0.45f);
        // The trusted tray centre never moves: refinement may re-sample the
        // lattice a little higher or lower, but candidates are always gated
        // against this original calibration so a low-confidence slot can
        // never chase the overlay's X-button down the screen.
        final int trayY = cal.piecesY;
        PieceBatch batch = detectPieceBatch(frame, trayY, trayY,
                containY0, containY1, areaWidth, areaHeight, expectedPitch);
        if (batch.minimumConfidence < 0.66f) {
            PieceBatch refined = searchPieceTrayY(frame, batch, geometry, trayY,
                    containY0, containY1, areaWidth, areaHeight, expectedPitch);
            if (refined != null && refined.score > batch.score + 0.08f) {
                int oldY = cal.piecesY;
                cal.piecesY = refined.centerY;
                batch = refined;
                L("🎯 tray Y refined: " + oldY + " → " + cal.piecesY);
            }
        }
        for (int index = 0; index < 3; index++) {
            VisionCore.PieceDetection detection = batch.detections[index];
            pieces[index] = toPiece(detection, index);
            pieceConfidence[index] = detection.confidence;
            L(String.format("P%d: %s confidence=%.2f pitch=%.1f — %s",
                    index + 1, detection.exists ? detection.signature() : "empty",
                    detection.confidence, detection.pitch, detection.reason));
            if (detection.exists) L(pieces[index].toAscii());
        }

        evaluateReliability(boardDetection, stability);
        L(String.format("\n%s confidence=%.2f — %s",
                reliable ? "✅ НАДЁЖНО" : "⏸ НЕ ДВИГАЕМ",
                analysisConfidence, reliabilityReason));
        L("⏱ " + (System.currentTimeMillis() - started) + " мс");
    }

    private static final class PieceBatch {
        final VisionCore.PieceDetection[] detections = new VisionCore.PieceDetection[3];
        int centerY;
        int existingCount;
        float minimumConfidence = 1f;
        float score;
    }

    private PieceBatch detectPieceBatch(VisionCore.PixelFrame frame, int centerY,
                                        int gateY,
                                        int containY0, int containY1,
                                        int areaWidth, int areaHeight, float expectedPitch) {
        PieceBatch batch = new PieceBatch();
        batch.centerY = centerY;
        float sum = 0f;
        for (int index = 0; index < 3; index++) {
            VisionCore.PieceDetection detection = VisionCore.detectPiece(frame,
                    cal.getPieceSlotX(index), centerY, gateY,
                    containY0, containY1,
                    areaWidth, areaHeight, expectedPitch);
            batch.detections[index] = detection;
            batch.minimumConfidence = Math.min(batch.minimumConfidence, detection.confidence);
            sum += detection.confidence;
            if (detection.exists) batch.existingCount++;
        }
        batch.score = batch.minimumConfidence * 1.8f + sum / 3f
                + batch.existingCount * 0.45f;
        return batch;
    }

    /** Expensive fallback used only when the saved tray Y is no longer plausible. */
    private PieceBatch searchPieceTrayY(VisionCore.PixelFrame frame, PieceBatch initial,
                                        BoardGeometry geometry, int trayY,
                                        int containY0, int containY1,
                                        int areaWidth, int areaHeight, float expectedPitch) {
        PieceBatch best = initial;
        int step = Math.max(8, Math.round(geometry.averageCellHeight() * 0.55f));
        // ±2 steps only: refinement exists to correct a slightly-off saved
        // tray Y, never to relocate it across the screen (±3 steps reached
        // the overlay button's row on a347 px tray area).
        for (int multiplier : new int[]{-2, -1, 1, 2}) {
            int candidateY = initial.centerY + multiplier * step;
            if (candidateY - areaHeight / 2 < 0
                    || candidateY + areaHeight / 2 >= frame.height) continue;
            PieceBatch candidate = detectPieceBatch(frame, candidateY, trayY,
                    containY0, containY1, areaWidth, areaHeight, expectedPitch);
            if (candidate.existingCount < initial.existingCount) continue;
            if (candidate.score > best.score) best = candidate;
        }
        return best;
    }

    private Piece toPiece(VisionCore.PieceDetection detection, int index) {
        Piece piece = new Piece(index);
        piece.exists = detection.exists;
        piece.confidence = detection.confidence;
        piece.knownShape = detection.knownShape;
        piece.visualCellSize = detection.pitch;
        piece.sourceX = detection.sourceX;
        piece.sourceY = detection.sourceY;
        piece.anchorRow = detection.anchorRow;
        piece.anchorCol = detection.anchorCol;
        if (!detection.exists) return piece;

        piece.rows = Math.min(5, detection.rows);
        piece.cols = Math.min(5, detection.cols);
        for (int row = 0; row < piece.rows; row++) {
            for (int col = 0; col < piece.cols; col++) {
                piece.shape[row][col] = detection.shape[row][col];
            }
        }
        return piece;
    }

    private void evaluateReliability(VisionCore.BoardDetection boardDetection, float stability) {
        float minimum = boardDetection.confidence;
        if (!boardDetection.valid) {
            reliable = false;
            analysisConfidence = Math.min(minimum, 0.35f);
            reliabilityReason = boardDetection.reason;
            return;
        }
        if (boardDetection.confidence < 0.76f) {
            reliable = false;
            analysisConfidence = boardDetection.confidence;
            reliabilityReason = "Низкая уверенность поля";
            return;
        }
        for (int index = 0; index < pieces.length; index++) {
            Piece piece = pieces[index];
            minimum = Math.min(minimum, piece.confidence);
            if (piece.confidence < 0.66f) {
                reliable = false;
                analysisConfidence = minimum;
                reliabilityReason = "Неоднозначный слот фигуры " + (index + 1);
                return;
            }
            if (piece.exists) {
                float requiredPieceConfidence = piece.knownShape ? 0.82f : 0.90f;
                if (!piece.isValid() || piece.confidence < requiredPieceConfidence) {
                    reliable = false;
                    analysisConfidence = minimum;
                    reliabilityReason = "Форма фигуры " + (index + 1)
                            + " не подтверждена с требуемой точностью";
                    return;
                }
            }
        }
        if (temporalConsensusRequired && temporalFrameCount < TEMPORAL_FRAMES) {
            reliable = false;
            analysisConfidence = Math.min(minimum, 0.50f);
            reliabilityReason = "Получено недостаточно кадров для безопасного temporal consensus";
            return;
        }
        if (stability < 0.52f) {
            reliable = false;
            analysisConfidence = Math.min(minimum, stability);
            reliabilityReason = "На поле продолжается анимация";
            return;
        }
        analysisConfidence = Math.min(minimum, 0.82f + stability * 0.18f);
        reliable = true;
        reliabilityReason = "Независимые признаки и временной медианный кадр согласованы";
    }

    private BoardGeometry refineGeometryIfSafe(int[] pixels, int width, int height,
                                                BoardGeometry calibrated) {
        // Preserve a deliberately calibrated perspective; the automatic locator
        // is axis-aligned and must not flatten it.
        float cell = calibrated.averageCellSize();
        boolean perspective = Math.abs(calibrated.topLeftX - calibrated.bottomLeftX) > cell * 0.15f
                || Math.abs(calibrated.topRightX - calibrated.bottomRightX) > cell * 0.15f
                || Math.abs(calibrated.topLeftY - calibrated.topRightY) > cell * 0.15f
                || Math.abs(calibrated.bottomLeftY - calibrated.bottomRightY) > cell * 0.15f;
        if (perspective) return calibrated;

        BoardGeometryDetector.Detection detection =
                BoardGeometryDetector.detect(pixels, width, height);
        if (!detection.isUsable()) return calibrated;
        BoardGeometry found = detection.geometry;
        float maximumDelta = 0f;
        maximumDelta = Math.max(maximumDelta, distance(calibrated.topLeftX, calibrated.topLeftY,
                found.topLeftX, found.topLeftY));
        maximumDelta = Math.max(maximumDelta, distance(calibrated.topRightX, calibrated.topRightY,
                found.topRightX, found.topRightY));
        maximumDelta = Math.max(maximumDelta, distance(calibrated.bottomLeftX, calibrated.bottomLeftY,
                found.bottomLeftX, found.bottomLeftY));
        maximumDelta = Math.max(maximumDelta, distance(calibrated.bottomRightX, calibrated.bottomRightY,
                found.bottomRightX, found.bottomRightY));
        // A validated user calibration may only be blended gently and keeps its
        // own veto (deliberate perspective or a deliberate corner choice). An
        // unvalidated layout — stock defaults or stale values — must fully yield
        // to a strong detector result: the shipped defaults sit far off the real
        // board on most devices and used to poison every downstream measurement.
        boolean trustedCalibration = cal.validationConfidence >= 0.5f;
        if (trustedCalibration && maximumDelta > cell * 0.45f) return calibrated;

        final float weight = trustedCalibration ? 0.55f : 1f;
        BoardGeometry refined = new BoardGeometry(
                lerp(calibrated.topLeftX, found.topLeftX, weight),
                lerp(calibrated.topLeftY, found.topLeftY, weight),
                lerp(calibrated.topRightX, found.topRightX, weight),
                lerp(calibrated.topRightY, found.topRightY, weight),
                lerp(calibrated.bottomLeftX, found.bottomLeftX, weight),
                lerp(calibrated.bottomLeftY, found.bottomLeftY, weight),
                lerp(calibrated.bottomRightX, found.bottomRightX, weight),
                lerp(calibrated.bottomRightY, found.bottomRightY, weight));
        int shiftX = Math.round(refined.centerX() - calibrated.centerX());
        int shiftY = Math.round(refined.centerY() - calibrated.centerY());
        cal.setBoardCorners(refined.topLeftX, refined.topLeftY,
                refined.topRightX, refined.topRightY,
                refined.bottomLeftX, refined.bottomLeftY,
                refined.bottomRightX, refined.bottomRightY);
        // Piece slots live in the tray, not on the board: moving the board
        // rectangle must never drag the slot centres with it (on real layouts
        // the default tray columns sit closer together than the board grid,
        // so riding the board shift pushed slot 1 further from its piece).
        L(String.format("🎯 runtime geometry refine confidence=%.2f shift=(%d,%d)",
                detection.confidence, shiftX, shiftY));
        return refined;
    }

    private float calculateTemporalStability(int[][] frames, int count, int width, int height) {
        BoardGeometry geometry = cal.toBoardGeometry();
        int x0 = clamp(Math.round(geometry.minX()), 0, width - 1);
        int x1 = clamp(Math.round(geometry.maxX()), 0, width - 1);
        int y0 = clamp(Math.round(geometry.minY()), 0, height - 1);
        int y1 = clamp(cal.piecesY + Math.max(30, cal.pieceAreaH / 2), 0, height - 1);
        if (x1 <= x0 || y1 <= y0) {
            x0 = 0; x1 = width - 1; y0 = 0; y1 = height - 1;
        }
        int step = Math.max(5, Math.min(width, height) / 120);
        int stable = 0;
        int total = 0;
        for (int y = y0; y <= y1; y += step) {
            for (int x = x0; x <= x1; x += step) {
                int offset = y * width + x;
                int maxDistance = 0;
                for (int first = 0; first < count; first++) {
                    for (int second = first + 1; second < count; second++) {
                        maxDistance = Math.max(maxDistance,
                                fastColourDistance(frames[first][offset], frames[second][offset]));
                    }
                }
                if (maxDistance <= 54) stable++;
                total++;
            }
        }
        return total > 0 ? (float) stable / total : 0f;
    }

    private int[] temporalMedian(int[] first, int[] second, int[] third) {
        int[] result = first; // Reuse one full-screen buffer to cap peak memory.
        for (int index = 0; index < result.length; index++) {
            int a = first[index];
            int b = second[index];
            int c = third[index];
            int red = median3((a >>> 16) & 0xFF, (b >>> 16) & 0xFF, (c >>> 16) & 0xFF);
            int green = median3((a >>> 8) & 0xFF, (b >>> 8) & 0xFF, (c >>> 8) & 0xFF);
            int blue = median3(a & 0xFF, b & 0xFF, c & 0xFF);
            result[index] = 0xFF000000 | (red << 16) | (green << 8) | blue;
        }
        return result;
    }

    private static int median3(int first, int second, int third) {
        return first + second + third
                - Math.min(first, Math.min(second, third))
                - Math.max(first, Math.max(second, third));
    }

    private void setLastBitmap(Bitmap bitmap, boolean owned) {
        if (ownsLastBitmap && lastBitmap != null && lastBitmap != bitmap && !lastBitmap.isRecycled()) {
            lastBitmap.recycle();
        }
        lastBitmap = bitmap;
        ownsLastBitmap = owned;
    }

    /** One root session producing all three temporal frames; null on failure. */
    private String[] captureThreeFramesBatch() {
        try {
            String[] paths = {
                    "/data/local/tmp/bbbot_f0.png",
                    "/data/local/tmp/bbbot_f1.png",
                    "/data/local/tmp/bbbot_f2.png"
            };
            for (String path : paths) {
                File file = new File(path);
                if (file.exists()) file.delete();
            }
            String command = "screencap -p " + paths[0]
                    + " && sleep 0.07 && screencap -p " + paths[1]
                    + " && sleep 0.07 && screencap -p " + paths[2]
                    + " && chmod 644 " + paths[0] + " " + paths[1] + " " + paths[2];
            Process process = Runtime.getRuntime().exec(new String[]{"su", "-c", command});
            int exit = process.waitFor();
            process.getInputStream().close();
            process.getErrorStream().close();
            process.getOutputStream().close();
            if (exit != 0) return null;
            for (String path : paths) {
                File file = new File(path);
                if (!file.exists() || file.length() < 1000) return null;
            }
            return paths;
        } catch (Exception error) {
            Log.w(TAG, "Batch screenshot failed; falling back to per-frame capture", error);
            return null;
        }
    }

    /** Decodes a frame and keeps it only when its size matches previous frames. */
    private int[] decodeFramePixels(String path, int[] dimensions) {
        Bitmap bitmap = BitmapFactory.decodeFile(path);
        if (bitmap == null) return null;
        try {
            if (dimensions[0] == 0) {
                dimensions[0] = bitmap.getWidth();
                dimensions[1] = bitmap.getHeight();
            }
            if (bitmap.getWidth() != dimensions[0] || bitmap.getHeight() != dimensions[1]) {
                return null;
            }
            int[] pixels = new int[dimensions[0] * dimensions[1]];
            bitmap.getPixels(pixels, 0, dimensions[0], 0, 0, dimensions[0], dimensions[1]);
            return pixels;
        } finally {
            bitmap.recycle();
        }
    }

    public String getDiagnosticInfo(Bitmap bitmap) {
        StringBuilder out = new StringBuilder();
        if (bitmap == null) out.append("Нет скриншота\n");
        else out.append("Экран: ").append(bitmap.getWidth()).append('×')
                .append(bitmap.getHeight()).append('\n');
        out.append("Калибровка:\n").append(cal == null ? "null" : cal.toString());
        out.append("\nConfidence: board=").append(String.format("%.2f", boardConfidence))
                .append(" pieces=").append(Arrays.toString(pieceConfidence));
        if (temporalFrameCount >= 2) {
            out.append(" temporal=").append(String.format("%.2f", temporalStability))
                    .append("/").append(temporalFrameCount).append(" frames");
        } else {
            out.append(" temporal=N/A (single image)");
        }
        out.append(" reliable=").append(reliable)
                .append("\nПричина: ").append(reliabilityReason);
        out.append("\n\nПоследний лог:\n").append(getAnalysisLog());
        return out.toString();
    }

    private void logGrid(int[][] grid) {
        for (int row = 0; row < BoardState.SIZE; row++) {
            StringBuilder line = new StringBuilder("  ");
            for (int col = 0; col < BoardState.SIZE; col++) {
                line.append(grid[row][col] == 1 ? '█' : '·');
            }
            L(line.toString());
        }
    }

    private void L(String message) {
        log.append(message).append('\n');
        Log.d(TAG, message);
    }

    private static float lerp(float first, float second, float amount) {
        return first + (second - first) * amount;
    }

    private static float distance(float x1, float y1, float x2, float y2) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static int fastColourDistance(int first, int second) {
        return Math.abs(((first >>> 16) & 0xFF) - ((second >>> 16) & 0xFF))
                + Math.abs(((first >>> 8) & 0xFF) - ((second >>> 8) & 0xFF))
                + Math.abs((first & 0xFF) - (second & 0xFF));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
