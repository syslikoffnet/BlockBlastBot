package com.bbbot.autoplayer.util;

import android.graphics.*;
import android.util.Log;
import java.io.File;

public class ScreenCapture {
    private static final String TAG = "ScreenCapture";
    public static final String SCREENSHOT_PATH = "/data/local/tmp/bbbot_screen.png";

    public static Bitmap capture() {
        if (RootShell.screenshot(SCREENSHOT_PATH)) {
            try {
                // Даём время записаться
                Thread.sleep(100);
            } catch (Exception e) {}

            File f = new File(SCREENSHOT_PATH);
            if (f.exists() && f.length() > 1000) {
                Bitmap bmp = BitmapFactory.decodeFile(SCREENSHOT_PATH);
                if (bmp != null) {
                    Log.i(TAG, "Captured: " + bmp.getWidth() + "x" + bmp.getHeight());
                    return bmp;
                }
            }
        }
        Log.e(TAG, "Capture failed!");
        return null;
    }

    /**
     * Рисует оверлей калибровки на скриншоте
     */
    public static Bitmap drawCalibrationOverlay(Bitmap src, CalibrationData cal) {
        Bitmap overlay = src.copy(Bitmap.Config.ARGB_8888, true);
        Canvas canvas = new Canvas(overlay);

        // Сетка 8x8
        Paint gridPaint = new Paint();
        gridPaint.setColor(Color.RED);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(2);

        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                int x = cal.gridX + c * (cal.cellSize + cal.cellGap);
                int y = cal.gridY + r * (cal.cellSize + cal.cellGap);
                canvas.drawRect(x, y, x + cal.cellSize, y + cal.cellSize, gridPaint);
            }
        }

        // Pieces area
        Paint piecePaint = new Paint();
        piecePaint.setColor(Color.GREEN);
        piecePaint.setStyle(Paint.Style.STROKE);
        piecePaint.setStrokeWidth(3);

        int halfW = cal.pieceAreaW / 2;
        int halfH = cal.pieceAreaH / 2;
        for (int i = 0; i < 3; i++) {
            int cx = cal.getPieceSlotX(i);
            canvas.drawRect(cx - halfW, cal.piecesY - halfH,
                           cx + halfW, cal.piecesY + halfH, piecePaint);
        }

        // Labels
        Paint textPaint = new Paint();
        textPaint.setColor(Color.YELLOW);
        textPaint.setTextSize(30);
        canvas.drawText("Grid: (" + cal.gridX + "," + cal.gridY + ") Cell: " + cal.cellSize,
                        20, 30, textPaint);

        return overlay;
    }

    /**
     * Рисует решение AI на скриншоте
     */
    public static Bitmap drawSolutionOverlay(Bitmap src, CalibrationData cal,
                                              int[][] board, int pieceIdx,
                                              int targetRow, int targetCol,
                                              int[][] piece, int pieceRows, int pieceCols) {
        Bitmap overlay = src.copy(Bitmap.Config.ARGB_8888, true);
        Canvas canvas = new Canvas(overlay);

        // Рисуем текущее состояние
        Paint filledPaint = new Paint();
        filledPaint.setColor(Color.argb(100, 233, 69, 96));
        filledPaint.setStyle(Paint.Style.FILL);

        Paint emptyPaint = new Paint();
        emptyPaint.setColor(Color.argb(60, 255, 255, 255));
        emptyPaint.setStyle(Paint.Style.STROKE);
        emptyPaint.setStrokeWidth(1);

        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                int x = cal.gridX + c * (cal.cellSize + cal.cellGap);
                int y = cal.gridY + r * (cal.cellSize + cal.cellGap);
                if (board[r][c] == 1) {
                    canvas.drawRect(x, y, x + cal.cellSize, y + cal.cellSize, filledPaint);
                } else {
                    canvas.drawRect(x, y, x + cal.cellSize, y + cal.cellSize, emptyPaint);
                }
            }
        }

        // Рисуем куда ставить фигуру
        Paint targetPaint = new Paint();
        targetPaint.setColor(Color.argb(180, 0, 255, 135));
        targetPaint.setStyle(Paint.Style.FILL);

        if (piece != null) {
            for (int r = 0; r < pieceRows; r++) {
                for (int c = 0; c < pieceCols; c++) {
                    if (piece[r][c] == 1) {
                        int br = targetRow + r;
                        int bc = targetCol + c;
                        if (br < 8 && bc < 8) {
                            int x = cal.gridX + bc * (cal.cellSize + cal.cellGap);
                            int y = cal.gridY + br * (cal.cellSize + cal.cellGap);
                            canvas.drawRect(x + 4, y + 4,
                                          x + cal.cellSize - 4, y + cal.cellSize - 4, targetPaint);
                        }
                    }
                }
            }
        }

        // Arrow from piece slot to target
        Paint arrowPaint = new Paint();
        arrowPaint.setColor(Color.CYAN);
        arrowPaint.setStrokeWidth(4);
        arrowPaint.setStyle(Paint.Style.STROKE);

        int fromX = cal.getPieceSlotX(pieceIdx);
        int fromY = cal.piecesY;
        int toX = cal.getCellCenterX(targetCol + pieceCols / 2);
        int toY = cal.getCellCenterY(targetRow + pieceRows / 2);
        canvas.drawLine(fromX, fromY, toX, toY, arrowPaint);

        // Label
        Paint textPaint = new Paint();
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(36);
        textPaint.setShadowLayer(4, 2, 2, Color.BLACK);
        canvas.drawText("Piece " + (pieceIdx + 1) + " → (" + targetRow + "," + targetCol + ")",
                        20, cal.gridY - 20, textPaint);

        return overlay;
    }
}