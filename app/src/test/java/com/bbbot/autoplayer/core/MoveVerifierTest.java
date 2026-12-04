package com.bbbot.autoplayer.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MoveVerifierTest {
    @Test
    public void verifiesExactPlacementAndLineClear() {
        BoardState before = new BoardState();
        for (int col = 1; col < 8; col++) before.cells[4][col] = 1;
        Piece single = piece(new int[][]{{1}}, 0);
        GameSolver.Move move = new GameSolver.Move(0, 4, 0);

        BoardState observed = before.copy();
        observed.place(single, 4, 0);
        assertEquals(1, observed.clearLines());

        MoveVerifier.Result result = MoveVerifier.verify(before, observed, single, move, false);
        assertEquals(MoveVerifier.Status.VERIFIED, result.status);
        assertEquals(1, result.linesCleared);
        assertEquals(0, result.hammingDistance);
    }

    @Test
    public void detectsNoMovementWithoutRiskingASecondDifferentMove() {
        BoardState before = new BoardState();
        Piece piece = piece(new int[][]{{1, 1}}, 1);
        GameSolver.Move move = new GameSolver.Move(1, 2, 2);
        MoveVerifier.Result result = MoveVerifier.verify(before, before.copy(), piece, move, true);
        assertEquals(MoveVerifier.Status.NOT_MOVED, result.status);
    }

    @Test
    public void identifiesShiftAndProvidesCalibrationDelta() {
        BoardState before = new BoardState();
        Piece piece = piece(new int[][]{{1, 1}, {1, 0}}, 2);
        GameSolver.Move intended = new GameSolver.Move(2, 2, 2);
        BoardState observed = before.copy();
        observed.place(piece, 3, 1);
        observed.clearLines();

        MoveVerifier.Result result = MoveVerifier.verify(before, observed, piece, intended, false);
        assertEquals(MoveVerifier.Status.SHIFTED, result.status);
        assertEquals(3, result.actualRow);
        assertEquals(1, result.actualCol);
        assertTrue(result.gesturePlacedPiece());
    }

    private static Piece piece(int[][] shape, int index) {
        Piece piece = new Piece(index);
        piece.exists = true;
        piece.rows = shape.length;
        piece.cols = shape[0].length;
        piece.confidence = 1f;
        for (int row = 0; row < piece.rows; row++) {
            System.arraycopy(shape[row], 0, piece.shape[row], 0, piece.cols);
        }
        piece.anchorRow = 0;
        piece.anchorCol = 0;
        return piece;
    }
}
