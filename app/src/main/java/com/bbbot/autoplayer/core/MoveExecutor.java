package com.bbbot.autoplayer.core;

import android.util.Log;

import com.bbbot.autoplayer.service.BotAccessibilityService;
import com.bbbot.autoplayer.util.CalibrationData;
import com.bbbot.autoplayer.util.RootShell;

/** Builds an anchor-cell drag plan and injects one acknowledged gesture. */
public class MoveExecutor {
    private static final String TAG = "Executor";
    private CalibrationData cal;

    public static final class DragPlan {
        public int fromX;
        public int fromY;
        public int targetAnchorX;
        public int targetAnchorY;
        public int toX;
        public int toY;
        public int anchorRow;
        public int anchorCol;
        public int durationMs;

        @Override
        public String toString() {
            return "from=(" + fromX + ',' + fromY + ") targetAnchor=("
                    + targetAnchorX + ',' + targetAnchorY + ") endpoint=("
                    + toX + ',' + toY + ") anchor=" + anchorRow + ',' + anchorCol
                    + " duration=" + durationMs + "ms";
        }
    }

    public MoveExecutor(CalibrationData cal) {
        this.cal = cal;
    }

    public void updateCalibration(CalibrationData cal) {
        this.cal = cal;
    }

    public DragPlan createPlan(GameSolver.Move move, Piece piece) {
        if (move == null || piece == null || !piece.exists || !piece.isValid()) return null;
        int boardRow = move.row + piece.anchorRow;
        int boardCol = move.col + piece.anchorCol;
        if (boardRow < 0 || boardRow >= BoardState.SIZE
                || boardCol < 0 || boardCol >= BoardState.SIZE) return null;

        DragPlan plan = new DragPlan();
        plan.anchorRow = piece.anchorRow;
        plan.anchorCol = piece.anchorCol;
        plan.fromX = piece.sourceX >= 0 ? piece.sourceX : cal.getPieceSlotX(move.pieceIndex);
        plan.fromY = piece.sourceY >= 0 ? piece.sourceY : cal.piecesY;
        plan.targetAnchorX = cal.getCellCenterX(boardRow, boardCol);
        plan.targetAnchorY = cal.getCellCenterY(boardRow, boardCol);

        // dragOffset is visualPiece - finger. Therefore finger = target - offset.
        plan.toX = plan.targetAnchorX - cal.dragOffsetX;
        plan.toY = plan.targetAnchorY - cal.dragOffsetY;
        plan.fromX = clamp(plan.fromX, 2, Math.max(2, cal.screenW - 3));
        plan.fromY = clamp(plan.fromY, 2, Math.max(2, cal.screenH - 3));
        plan.toX = clamp(plan.toX, 2, Math.max(2, cal.screenW - 3));
        plan.toY = clamp(plan.toY, 2, Math.max(2, cal.screenH - 3));
        plan.durationMs = Math.max(400, cal.dragDurationMs);
        return plan;
    }

    public boolean execute(GameSolver.Move move, Piece piece) {
        return execute(move, piece, 0);
    }

    public boolean execute(GameSolver.Move move, Piece piece, int extraDurationMs) {
        DragPlan plan = createPlan(move, piece);
        if (plan == null) {
            Log.e(TAG, "Cannot create a valid drag plan");
            return false;
        }
        plan.durationMs += Math.max(0, extraDurationMs);
        Log.i(TAG, "Piece " + (move.pieceIndex + 1) + " " + piece.signature()
                + " -> row=" + move.row + " col=" + move.col);
        Log.i(TAG, plan.toString());

        try {
            boolean injected = false;
            BotAccessibilityService accessibility = BotAccessibilityService.getInstance();
            if (accessibility != null) {
                injected = accessibility.performDragBlocking(plan.fromX, plan.fromY,
                        plan.toX, plan.toY, plan.durationMs);
                Log.i(TAG, "Accessibility gesture: " + injected);
            }
            if (!injected) {
                injected = RootShell.swipeBlocking(plan.fromX, plan.fromY,
                        plan.toX, plan.toY, plan.durationMs);
                Log.i(TAG, "Root gesture fallback: " + injected);
            }
            if (injected) Thread.sleep(280);
            return injected;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception error) {
            Log.e(TAG, "Execute failed", error);
            return false;
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
