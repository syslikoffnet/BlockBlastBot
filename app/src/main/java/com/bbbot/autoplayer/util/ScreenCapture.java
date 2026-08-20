package com.bbbot.autoplayer.util;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.Log;

import com.bbbot.autoplayer.core.BoardGeometry;

import java.io.File;

public class ScreenCapture {
    private static final String TAG = "ScreenCapture";
    public static final String SCREENSHOT_PATH = "/data/local/tmp/bbbot_screen.png";

    public static Bitmap capture() {
        if (RootShell.screenshot(SCREENSHOT_PATH)) {
            File file = new File(SCREENSHOT_PATH);
            if (file.exists() && file.length() > 1000) {
                Bitmap bitmap = BitmapFactory.decodeFile(SCREENSHOT_PATH);
                if (bitmap != null) {
                    Log.i(TAG, "Captured: " + bitmap.getWidth() + "x" + bitmap.getHeight());
                    return bitmap;
                }
            }
        }
        Log.e(TAG, "Capture failed");
        return null;
    }

    /**
     * Crops the tall phone screenshot to the calibrated board and complete tray.
     * The full overlay is still kept separately for zoom-on-tap diagnostics.
     */
    public static Bitmap cropDiagnosticRegion(Bitmap source, CalibrationData cal) {
        if (source == null || source.isRecycled()) return null;
        BoardGeometry geometry = cal.toBoardGeometry();
        int margin = Math.max(8, Math.round(geometry.averageCellSize() * 0.30f));
        int left = Math.max(0, (int) Math.floor(geometry.minX()) - margin);
        int right = Math.min(source.getWidth(), (int) Math.ceil(geometry.maxX()) + margin);
        int top = Math.max(0, (int) Math.floor(geometry.minY()) - margin);
        int trayBottom = cal.piecesY + Math.max(cal.pieceAreaH / 2,
                Math.round(cal.pieceCellSize * 2.8f));
        int bottom = Math.min(source.getHeight(), Math.max(
                (int) Math.ceil(geometry.maxY()) + margin, trayBottom + margin));
        if (right <= left || bottom <= top
                || (left == 0 && top == 0 && right == source.getWidth()
                && bottom == source.getHeight())) {
            return source.copy(Bitmap.Config.ARGB_8888, false);
        }
        return Bitmap.createBitmap(source, left, top, right - left, bottom - top);
    }

    public static Bitmap drawCalibrationOverlay(Bitmap source, CalibrationData cal) {
        Bitmap overlay = source.copy(Bitmap.Config.ARGB_8888, true);
        Canvas canvas = new Canvas(overlay);
        BoardGeometry geometry = cal.toBoardGeometry();

        Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        grid.setColor(Color.RED);
        grid.setStyle(Paint.Style.STROKE);
        grid.setStrokeWidth(2f);
        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) drawCell(canvas, geometry, row, col, 0f, grid);
        }

        Paint piece = new Paint(Paint.ANTI_ALIAS_FLAG);
        piece.setColor(Color.GREEN);
        piece.setStyle(Paint.Style.STROKE);
        piece.setStrokeWidth(3f);
        int halfWidth = cal.pieceAreaW / 2;
        int halfHeight = cal.pieceAreaH / 2;
        for (int index = 0; index < 3; index++) {
            int centerX = cal.getPieceSlotX(index);
            canvas.drawRect(centerX - halfWidth, cal.piecesY - halfHeight,
                    centerX + halfWidth, cal.piecesY + halfHeight, piece);
        }

        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(Color.YELLOW);
        text.setTextSize(30f);
        canvas.drawText("Grid confidence geometry: " + geometry,
                20, Math.max(32, Math.round(geometry.minY()) - 12), text);
        return overlay;
    }

    public static Bitmap drawSolutionOverlay(Bitmap source, CalibrationData cal,
                                              int[][] board, int pieceIndex,
                                              int targetRow, int targetCol,
                                              int[][] piece, int pieceRows, int pieceCols) {
        Bitmap overlay = source.copy(Bitmap.Config.ARGB_8888, true);
        Canvas canvas = new Canvas(overlay);
        BoardGeometry geometry = cal.toBoardGeometry();

        Paint filled = new Paint(Paint.ANTI_ALIAS_FLAG);
        filled.setColor(Color.argb(100, 233, 69, 96));
        filled.setStyle(Paint.Style.FILL);
        Paint empty = new Paint(Paint.ANTI_ALIAS_FLAG);
        empty.setColor(Color.argb(90, 255, 255, 255));
        empty.setStyle(Paint.Style.STROKE);
        empty.setStrokeWidth(1f);
        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                drawCell(canvas, geometry, row, col, 0.06f,
                        board[row][col] == 1 ? filled : empty);
            }
        }

        Paint target = new Paint(Paint.ANTI_ALIAS_FLAG);
        target.setColor(Color.argb(180, 0, 255, 135));
        target.setStyle(Paint.Style.FILL);
        if (piece != null) {
            for (int row = 0; row < pieceRows; row++) {
                for (int col = 0; col < pieceCols; col++) {
                    if (piece[row][col] != 1) continue;
                    int boardRow = targetRow + row;
                    int boardCol = targetCol + col;
                    if (boardRow >= 0 && boardRow < 8 && boardCol >= 0 && boardCol < 8) {
                        drawCell(canvas, geometry, boardRow, boardCol, 0.10f, target);
                    }
                }
            }
        }

        Paint arrow = new Paint(Paint.ANTI_ALIAS_FLAG);
        arrow.setColor(Color.CYAN);
        arrow.setStrokeWidth(4f);
        arrow.setStyle(Paint.Style.STROKE);
        int fromX = cal.getPieceSlotX(pieceIndex);
        int fromY = cal.piecesY;
        float centreRow = targetRow + pieceRows * 0.5f;
        float centreCol = targetCol + pieceCols * 0.5f;
        int toX = Math.round(geometry.mapX(centreRow, centreCol));
        int toY = Math.round(geometry.mapY(centreRow, centreCol));
        canvas.drawLine(fromX, fromY, toX, toY, arrow);

        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(Color.WHITE);
        text.setTextSize(36f);
        text.setShadowLayer(4f, 2f, 2f, Color.BLACK);
        canvas.drawText("Piece " + (pieceIndex + 1) + " → (" + targetRow + ',' + targetCol + ')',
                20, Math.max(40, Math.round(geometry.minY()) - 20), text);
        return overlay;
    }

    private static void drawCell(Canvas canvas, BoardGeometry geometry,
                                 int row, int col, float inset, Paint paint) {
        float top = row + inset;
        float bottom = row + 1f - inset;
        float left = col + inset;
        float right = col + 1f - inset;
        Path path = new Path();
        path.moveTo(geometry.mapX(top, left), geometry.mapY(top, left));
        path.lineTo(geometry.mapX(top, right), geometry.mapY(top, right));
        path.lineTo(geometry.mapX(bottom, right), geometry.mapY(bottom, right));
        path.lineTo(geometry.mapX(bottom, left), geometry.mapY(bottom, left));
        path.close();
        canvas.drawPath(path, paint);
    }
}
