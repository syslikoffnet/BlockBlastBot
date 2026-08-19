package com.bbbot.autoplayer.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.bbbot.autoplayer.core.BoardGeometry;

/** Единый источник геометрии для распознавания и выполнения жестов. */
public class CalibrationData {
    private static final String TAG = "CalibData";
    private static final String PREFS = "bbbot_calibration";

    // Legacy axis-aligned values. They are kept for old exported calibrations/UI.
    public int gridX = 36;
    public int gridY = 530;
    public int cellSize = 131;
    public int cellGap = 0;

    // Exact four-corner geometry. Valid only when boardCornersCalibrated=true.
    public float boardTopLeftX;
    public float boardTopLeftY;
    public float boardTopRightX;
    public float boardTopRightY;
    public float boardBottomLeftX;
    public float boardBottomLeftY;
    public float boardBottomRightX;
    public float boardBottomRightY;
    public boolean boardCornersCalibrated = false;

    // Piece slot centres.
    public int piecesY = 1750;
    public int piece1X = 180;
    public int piece2X = 540;
    public int piece3X = 900;
    public int pieceAreaW = 300;
    public int pieceAreaH = 300;
    public int pieceCellSize = 63;

    /**
     * Visual piece displacement relative to the finger while dragging.
     * Block Blast normally renders the piece above the finger, hence Y < 0.
     * The injected end point is target - dragOffset.
     */
    public int dragOffsetX = 0;
    public int dragOffsetY = -393; // 3 × default 131 px cell
    public int dragDurationMs = 650;

    public int screenW = 1080;
    public int screenH = 2400;

    // Human-facing calibration metadata.
    public long calibratedAt = 0L;
    public float validationConfidence = 0f;
    public String layoutProfile = "classic-8x8";

    public void save(Context ctx) {
        if (calibratedAt <= 0) calibratedAt = System.currentTimeMillis();
        if (!boardCornersCalibrated) {
            setAxisAlignedBoard(gridX, gridY, cellSize + cellGap);
        } else {
            syncLegacyFromCorners();
        }

        SharedPreferences.Editor e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        e.putInt("gridX", gridX);
        e.putInt("gridY", gridY);
        e.putInt("cellSize", cellSize);
        e.putInt("cellGap", cellGap);

        e.putBoolean("boardCornersCalibrated", boardCornersCalibrated);
        e.putFloat("boardTopLeftX", boardTopLeftX);
        e.putFloat("boardTopLeftY", boardTopLeftY);
        e.putFloat("boardTopRightX", boardTopRightX);
        e.putFloat("boardTopRightY", boardTopRightY);
        e.putFloat("boardBottomLeftX", boardBottomLeftX);
        e.putFloat("boardBottomLeftY", boardBottomLeftY);
        e.putFloat("boardBottomRightX", boardBottomRightX);
        e.putFloat("boardBottomRightY", boardBottomRightY);

        e.putInt("piecesY", piecesY);
        e.putInt("piece1X", piece1X);
        e.putInt("piece2X", piece2X);
        e.putInt("piece3X", piece3X);
        e.putInt("pieceAreaW", pieceAreaW);
        e.putInt("pieceAreaH", pieceAreaH);
        e.putInt("pieceCellSize", pieceCellSize);

        e.putInt("dragOffsetX", dragOffsetX);
        e.putInt("dragOffsetY", dragOffsetY);
        e.putInt("dragDurationMs", dragDurationMs);
        e.putInt("screenW", screenW);
        e.putInt("screenH", screenH);
        e.putLong("calibratedAt", calibratedAt > 0 ? calibratedAt : System.currentTimeMillis());
        e.putFloat("validationConfidence", validationConfidence);
        e.putString("layoutProfile", layoutProfile);
        e.putBoolean("calibrated", true);
        e.apply();
        Log.i(TAG, "Calibration saved: " + this);
    }

    public boolean load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!sp.getBoolean("calibrated", false)) return false;

        gridX = sp.getInt("gridX", gridX);
        gridY = sp.getInt("gridY", gridY);
        cellSize = sp.getInt("cellSize", cellSize);
        cellGap = sp.getInt("cellGap", cellGap);

        boardCornersCalibrated = sp.getBoolean("boardCornersCalibrated", false);
        if (boardCornersCalibrated) {
            boardTopLeftX = sp.getFloat("boardTopLeftX", gridX);
            boardTopLeftY = sp.getFloat("boardTopLeftY", gridY);
            float side = 8f * (cellSize + cellGap);
            boardTopRightX = sp.getFloat("boardTopRightX", gridX + side);
            boardTopRightY = sp.getFloat("boardTopRightY", gridY);
            boardBottomLeftX = sp.getFloat("boardBottomLeftX", gridX);
            boardBottomLeftY = sp.getFloat("boardBottomLeftY", gridY + side);
            boardBottomRightX = sp.getFloat("boardBottomRightX", gridX + side);
            boardBottomRightY = sp.getFloat("boardBottomRightY", gridY + side);
            syncLegacyFromCorners();
        }

        piecesY = sp.getInt("piecesY", piecesY);
        piece1X = sp.getInt("piece1X", piece1X);
        piece2X = sp.getInt("piece2X", piece2X);
        piece3X = sp.getInt("piece3X", piece3X);
        pieceAreaW = sp.getInt("pieceAreaW", pieceAreaW);
        pieceAreaH = sp.getInt("pieceAreaH", pieceAreaH);
        pieceCellSize = sp.getInt("pieceCellSize", pieceCellSize);

        dragOffsetX = sp.getInt("dragOffsetX", 0);
        dragOffsetY = sp.getInt("dragOffsetY", dragOffsetY);
        dragDurationMs = sp.getInt("dragDurationMs", dragDurationMs);
        screenW = sp.getInt("screenW", screenW);
        screenH = sp.getInt("screenH", screenH);
        calibratedAt = sp.getLong("calibratedAt", 0L);
        validationConfidence = sp.getFloat("validationConfidence", 0f);
        layoutProfile = sp.getString("layoutProfile", "classic-8x8");
        if (layoutProfile == null) layoutProfile = "classic-8x8";

        Log.i(TAG, "Calibration loaded: " + this);
        return true;
    }

    public BoardGeometry toBoardGeometry() {
        if (!boardCornersCalibrated) {
            float pitch = Math.max(1, cellSize + cellGap);
            float side = pitch * BoardGeometry.SIZE;
            return new BoardGeometry(gridX, gridY,
                    gridX + side, gridY,
                    gridX, gridY + side,
                    gridX + side, gridY + side);
        }
        return new BoardGeometry(boardTopLeftX, boardTopLeftY,
                boardTopRightX, boardTopRightY,
                boardBottomLeftX, boardBottomLeftY,
                boardBottomRightX, boardBottomRightY);
    }

    public void setAxisAlignedBoard(float left, float top, float pitch) {
        float side = pitch * BoardGeometry.SIZE;
        setBoardCorners(left, top, left + side, top,
                left, top + side, left + side, top + side);
    }

    public void setBoardCorners(float tlx, float tly, float trx, float tryy,
                                float blx, float bly, float brx, float bry) {
        boardTopLeftX = tlx;
        boardTopLeftY = tly;
        boardTopRightX = trx;
        boardTopRightY = tryy;
        boardBottomLeftX = blx;
        boardBottomLeftY = bly;
        boardBottomRightX = brx;
        boardBottomRightY = bry;
        boardCornersCalibrated = true;
        syncLegacyFromCorners();
    }

    private void syncLegacyFromCorners() {
        BoardGeometry g = toBoardGeometryWithoutRecursion();
        gridX = Math.round(g.minX());
        gridY = Math.round(g.minY());
        cellSize = Math.max(1, Math.round(g.averageCellSize()));
        cellGap = 0;
    }

    private BoardGeometry toBoardGeometryWithoutRecursion() {
        return new BoardGeometry(boardTopLeftX, boardTopLeftY,
                boardTopRightX, boardTopRightY,
                boardBottomLeftX, boardBottomLeftY,
                boardBottomRightX, boardBottomRightY);
    }

    /** Legacy helper for axis-aligned drawing. Prefer the row-aware overload. */
    public int getCellCenterX(int col) {
        return getCellCenterX(3, col);
    }

    /** Legacy helper for axis-aligned drawing. Prefer the column-aware overload. */
    public int getCellCenterY(int row) {
        return getCellCenterY(row, 3);
    }

    public int getCellCenterX(int row, int col) {
        return Math.round(toBoardGeometry().cellCenterX(row, col));
    }

    public int getCellCenterY(int row, int col) {
        return Math.round(toBoardGeometry().cellCenterY(row, col));
    }

    public int mapBoardX(float row, float col) {
        return Math.round(toBoardGeometry().mapX(row, col));
    }

    public int mapBoardY(float row, float col) {
        return Math.round(toBoardGeometry().mapY(row, col));
    }

    public int getPieceSlotX(int index) {
        switch (index) {
            case 0: return piece1X;
            case 1: return piece2X;
            case 2: return piece3X;
            default: return piece2X;
        }
    }

    public CalibrationData copy() {
        CalibrationData copy = new CalibrationData();
        copy.gridX = gridX; copy.gridY = gridY; copy.cellSize = cellSize; copy.cellGap = cellGap;
        copy.boardTopLeftX = boardTopLeftX; copy.boardTopLeftY = boardTopLeftY;
        copy.boardTopRightX = boardTopRightX; copy.boardTopRightY = boardTopRightY;
        copy.boardBottomLeftX = boardBottomLeftX; copy.boardBottomLeftY = boardBottomLeftY;
        copy.boardBottomRightX = boardBottomRightX; copy.boardBottomRightY = boardBottomRightY;
        copy.boardCornersCalibrated = boardCornersCalibrated;
        copy.piecesY = piecesY; copy.piece1X = piece1X; copy.piece2X = piece2X; copy.piece3X = piece3X;
        copy.pieceAreaW = pieceAreaW; copy.pieceAreaH = pieceAreaH; copy.pieceCellSize = pieceCellSize;
        copy.dragOffsetX = dragOffsetX; copy.dragOffsetY = dragOffsetY; copy.dragDurationMs = dragDurationMs;
        copy.screenW = screenW; copy.screenH = screenH;
        copy.calibratedAt = calibratedAt; copy.validationConfidence = validationConfidence;
        copy.layoutProfile = layoutProfile;
        return copy;
    }

    public void markValidated(float confidence) {
        validationConfidence = Math.max(0f, Math.min(1f, confidence));
        calibratedAt = System.currentTimeMillis();
        layoutProfile = "classic-8x8";
    }

    /** Scales every calibrated coordinate when capture resolution/orientation metrics changed. */
    public void scaleToScreen(int newWidth, int newHeight) {
        if (newWidth <= 0 || newHeight <= 0) return;
        if (screenW <= 0 || screenH <= 0) {
            screenW = newWidth;
            screenH = newHeight;
            return;
        }
        if (screenW == newWidth && screenH == newHeight) return;
        float scaleX = (float) newWidth / screenW;
        float scaleY = (float) newHeight / screenH;
        BoardGeometry old = toBoardGeometry();
        setBoardCorners(old.topLeftX * scaleX, old.topLeftY * scaleY,
                old.topRightX * scaleX, old.topRightY * scaleY,
                old.bottomLeftX * scaleX, old.bottomLeftY * scaleY,
                old.bottomRightX * scaleX, old.bottomRightY * scaleY);
        piece1X = Math.round(piece1X * scaleX);
        piece2X = Math.round(piece2X * scaleX);
        piece3X = Math.round(piece3X * scaleX);
        piecesY = Math.round(piecesY * scaleY);
        pieceAreaW = Math.max(30, Math.round(pieceAreaW * scaleX));
        pieceAreaH = Math.max(30, Math.round(pieceAreaH * scaleY));
        pieceCellSize = Math.max(8, Math.round(pieceCellSize * (scaleX + scaleY) * 0.5f));
        dragOffsetX = Math.round(dragOffsetX * scaleX);
        dragOffsetY = Math.round(dragOffsetY * scaleY);
        screenW = newWidth;
        screenH = newHeight;
    }

    /** Learns a one-cell placement error for subsequent moves (not persisted automatically). */
    public void compensateObservedPlacement(int rowDelta, int colDelta) {
        BoardGeometry g = toBoardGeometry();
        dragOffsetX += Math.round(colDelta * g.averageCellWidth());
        dragOffsetY += Math.round(rowDelta * g.averageCellHeight());
        int limitX = Math.round(g.averageCellWidth() * 2.5f);
        int baseY = -Math.round(g.averageCellHeight() * 3f);
        int toleranceY = Math.round(g.averageCellHeight() * 2.5f);
        dragOffsetX = clamp(dragOffsetX, -limitX, limitX);
        dragOffsetY = clamp(dragOffsetY, baseY - toleranceY, baseY + toleranceY);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    @Override
    public String toString() {
        BoardGeometry g = toBoardGeometry();
        return "Поле: " + g + " клетка≈" + Math.round(g.averageCellSize()) + "px\n"
                + "Фигуры: Y=" + piecesY + ", X=[" + piece1X + ", " + piece2X + ", " + piece3X + "]\n"
                + "Зона: " + pieceAreaW + "x" + pieceAreaH + ", шаг≈" + pieceCellSize + "px\n"
                + "Drag offset: (" + dragOffsetX + "," + dragOffsetY + "), " + dragDurationMs + "ms\n"
                + "Экран: " + screenW + "x" + screenH
                + " · confidence=" + Math.round(validationConfidence * 100f) + "%";
    }
}
