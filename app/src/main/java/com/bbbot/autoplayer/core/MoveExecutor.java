package com.bbbot.autoplayer.core;

import android.util.Log;

import com.bbbot.autoplayer.util.CalibrationData;
import com.bbbot.autoplayer.util.RootShell;

public class MoveExecutor {

    private static final String TAG = "Executor";
    private CalibrationData cal;

    public MoveExecutor(CalibrationData cal) { this.cal = cal; }

    public void updateCalibration(CalibrationData cal) { this.cal = cal; }

    public boolean execute(GameSolver.Move move, Piece piece) {
        try {
            int fromX = cal.getPieceSlotX(move.pieceIndex);
            int fromY = cal.piecesY;

            int targetCenterX;
            int targetCenterY;

            if (piece.cols % 2 == 0) {
                targetCenterX = (cal.getCellCenterX(move.col + piece.cols / 2 - 1)
                        + cal.getCellCenterX(move.col + piece.cols / 2)) / 2;
            } else {
                targetCenterX = cal.getCellCenterX(move.col + piece.cols / 2);
            }

            if (piece.rows % 2 == 0) {
                targetCenterY = (cal.getCellCenterY(move.row + piece.rows / 2 - 1)
                        + cal.getCellCenterY(move.row + piece.rows / 2)) / 2;
            } else {
                targetCenterY = cal.getCellCenterY(move.row + piece.rows / 2);
            }

            int toX = targetCenterX;
            int toY = targetCenterY - cal.dragOffsetY;

            // 🔥 КОМПЕНСАЦИЯ ГОРИЗОНТАЛЬНОГО СМЕЩЕНИЯ
            // При свайпе вправо фигура уплывает на ~1 клетку дальше.
            // Причина: игра привязывает фигуру к позиции пальца, но при
            // длинном свайпе есть инерция/проскальзывание.
            //
            // Формула: чем дальше свайп по X, тем больше компенсация.
            // Эмпирический коэффициент ~0.08 от дистанции свайпа.
            int swipeDistX = toX - fromX;
            int xCompensation = (int)(swipeDistX * 0.08f);
            toX -= xCompensation;

            Log.i(TAG, "═══════════════════════════════");
            Log.i(TAG, "Piece " + (move.pieceIndex + 1) + " " + piece.rows + "x" + piece.cols);
            Log.i(TAG, "Target cell: row=" + move.row + " col=" + move.col);
            Log.i(TAG, "Target center: (" + targetCenterX + "," + targetCenterY + ")");
            Log.i(TAG, "Drag offset Y: " + cal.dragOffsetY);
            Log.i(TAG, "X compensation: " + xCompensation + "px (dist=" + swipeDistX + ")");
            Log.i(TAG, "FROM: (" + fromX + "," + fromY + ")");
            Log.i(TAG, "TO:   (" + toX + "," + toY + ")");
            Log.i(TAG, "═══════════════════════════════");

            Thread.sleep(200);

            RootShell.swipe(fromX, fromY, toX, toY, 400);

            Thread.sleep(700);

            return true;
        } catch (Exception e) {
            Log.e(TAG, "Execute failed", e);
            return false;
        }
    }
}