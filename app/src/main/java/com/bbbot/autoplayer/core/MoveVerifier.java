package com.bbbot.autoplayer.core;

/** Compares the post-gesture board with every legal physical outcome. */
public final class MoveVerifier {
    private MoveVerifier() {}

    public enum Status {
        VERIFIED,
        NOT_MOVED,
        SHIFTED,
        UNKNOWN
    }

    public static final class Result {
        public Status status = Status.UNKNOWN;
        public BoardState expected;
        public int intendedRow;
        public int intendedCol;
        public int actualRow = -1;
        public int actualCol = -1;
        public int linesCleared;
        public int hammingDistance = BoardState.SIZE * BoardState.SIZE;
        public String message;

        public boolean gesturePlacedPiece() {
            return status == Status.VERIFIED || status == Status.SHIFTED;
        }
    }

    public static Result verify(BoardState before,
                                BoardState observed,
                                Piece piece,
                                GameSolver.Move intended,
                                boolean sourcePieceStillPresent) {
        Result result = new Result();
        if (before == null || observed == null || piece == null || intended == null
                || !piece.exists || !piece.isValid()) {
            result.message = "Некорректные данные проверки";
            return result;
        }
        result.intendedRow = intended.row;
        result.intendedCol = intended.col;

        if (!before.canPlace(piece, intended.row, intended.col)) {
            result.message = "Запланированный ход уже невалиден на исходном поле";
            return result;
        }

        BoardState expected = before.copy();
        expected.place(piece, intended.row, intended.col);
        int intendedLines = expected.clearLines();
        result.expected = expected;
        result.hammingDistance = expected.hammingDistance(observed);
        if (result.hammingDistance == 0) {
            result.status = Status.VERIFIED;
            result.actualRow = intended.row;
            result.actualCol = intended.col;
            result.linesCleared = intendedLines;
            result.message = "Поле пиксель-в-пиксель совпало с моделью хода";
            return result;
        }

        int bestDistance = BoardState.SIZE * BoardState.SIZE + 1;
        int matchedRow = -1, matchedCol = -1, matchedLines = 0;
        for (int row = 0; row <= BoardState.SIZE - piece.rows; row++) {
            for (int col = 0; col <= BoardState.SIZE - piece.cols; col++) {
                if (!before.canPlace(piece, row, col)) continue;
                BoardState candidate = before.copy();
                candidate.place(piece, row, col);
                int lines = candidate.clearLines();
                int distance = candidate.hammingDistance(observed);
                if (distance == 0) {
                    int offset = Math.abs(row - intended.row) + Math.abs(col - intended.col);
                    int previousOffset = matchedRow < 0 ? Integer.MAX_VALUE
                            : Math.abs(matchedRow - intended.row) + Math.abs(matchedCol - intended.col);
                    if (offset < previousOffset) {
                        matchedRow = row;
                        matchedCol = col;
                        matchedLines = lines;
                    }
                }
                bestDistance = Math.min(bestDistance, distance);
            }
        }

        if (matchedRow >= 0 && (!before.sameAs(observed) || !sourcePieceStillPresent)) {
            result.status = Status.SHIFTED;
            result.actualRow = matchedRow;
            result.actualCol = matchedCol;
            result.linesCleared = matchedLines;
            result.hammingDistance = 0;
            result.message = "Фигура поставлена со смещением: фактически ("
                    + matchedRow + ',' + matchedCol + ")";
            return result;
        }

        if (before.sameAs(observed) && sourcePieceStillPresent) {
            result.status = Status.NOT_MOVED;
            result.hammingDistance = 0;
            result.message = "Поле и исходный слот не изменились";
            return result;
        }

        result.status = Status.UNKNOWN;
        result.hammingDistance = Math.min(result.hammingDistance, bestDistance);
        result.message = "Наблюдаемое поле не соответствует ни одному легальному размещению"
                + " (различий: " + result.hammingDistance + ')';
        return result;
    }
}
