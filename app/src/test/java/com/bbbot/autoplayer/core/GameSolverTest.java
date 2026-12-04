package com.bbbot.autoplayer.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GameSolverTest {
    @Test
    public void plansAllAvailablePiecesAndEveryMoveIsPhysicallyLegal() {
        BoardState board = new BoardState();
        Piece[] pieces = {
                piece(0, new int[][]{{1, 1, 1}}),
                piece(1, new int[][]{{1, 1}, {1, 0}}),
                piece(2, new int[][]{{1}, {1}, {1}})
        };
        GameSolver.Solution solution = new GameSolver().solve(board, pieces);
        assertNotNull(solution);
        assertEquals(3, solution.moves.size());

        BoardState simulated = board.copy();
        boolean[] used = new boolean[3];
        for (GameSolver.Move move : solution.moves) {
            assertTrue(simulated.canPlace(pieces[move.pieceIndex], move.row, move.col));
            assertTrue(!used[move.pieceIndex]);
            used[move.pieceIndex] = true;
            simulated.place(pieces[move.pieceIndex], move.row, move.col);
            simulated.clearLines();
        }
    }

    @Test
    public void prioritisesARealRowClearRatherThanImaginaryFourByFourClear() {
        BoardState board = new BoardState();
        for (int col = 1; col < 8; col++) board.cells[0][col] = 1;
        Piece[] pieces = {
                piece(0, new int[][]{{1}}),
                empty(1),
                empty(2)
        };
        GameSolver.Solution solution = new GameSolver().solve(board, pieces);
        assertNotNull(solution);
        assertEquals(0, solution.moves.get(0).row);
        assertEquals(0, solution.moves.get(0).col);
        assertEquals(1, solution.totalLinesCleared);
    }

    private static Piece piece(int index, int[][] shape) {
        Piece piece = new Piece(index);
        piece.exists = true;
        piece.confidence = 1f;
        piece.rows = shape.length;
        piece.cols = shape[0].length;
        for (int row = 0; row < shape.length; row++) {
            System.arraycopy(shape[row], 0, piece.shape[row], 0, shape[row].length);
        }
        piece.anchorRow = 0;
        piece.anchorCol = 0;
        return piece;
    }

    private static Piece empty(int index) {
        Piece piece = new Piece(index);
        piece.confidence = 1f;
        return piece;
    }
}
