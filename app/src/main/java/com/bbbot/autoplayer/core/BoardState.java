package com.bbbot.autoplayer.core;

public class BoardState {

    public static final int SIZE = 8; // одна константа для всего

    public int[][] cells = new int[SIZE][SIZE]; // 0=пусто, 1=занято

    public BoardState() {}

    public BoardState(int[][] src) {
        for (int r = 0; r < SIZE; r++)
            System.arraycopy(src[r], 0, cells[r], 0, SIZE);
    }

    public BoardState copy() {
        return new BoardState(cells);
    }

    /** Copies another board's cells into this instance without allocating. */
    public void copyFrom(BoardState other) {
        for (int r = 0; r < SIZE; r++) {
            System.arraycopy(other.cells[r], 0, cells[r], 0, SIZE);
        }
    }

    // ====================================================
    //  Подсчёт клеток
    // ====================================================

    public int emptyCount() {
        int count = 0;
        for (int r = 0; r < SIZE; r++)
            for (int c = 0; c < SIZE; c++)
                if (cells[r][c] == 0) count++;
        return count;
    }

    public int filledCount() {
        return SIZE * SIZE - emptyCount();
    }

    // ====================================================
    //  Размещение фигур
    // ====================================================

    public boolean canPlace(Piece piece, int startR, int startC) {
        for (int r = 0; r < piece.rows; r++) {
            for (int c = 0; c < piece.cols; c++) {
                if (piece.shape[r][c] != 1) continue;

                int br = startR + r;
                int bc = startC + c;

                // Выход за границы
                if (br < 0 || br >= SIZE || bc < 0 || bc >= SIZE) return false;
                // Клетка занята
                if (cells[br][bc] == 1) return false;
            }
        }
        return true;
    }

    public void place(Piece piece, int startR, int startC) {
        for (int r = 0; r < piece.rows; r++)
            for (int c = 0; c < piece.cols; c++)
                if (piece.shape[r][c] == 1)
                    cells[startR + r][startC + c] = 1;
    }

    // ====================================================
    //  Очистка линий
    // ====================================================

    /**
     * Очищает полные строки и столбцы.
     * Возвращает количество очищенных линий (строки + столбцы отдельно).
     *
     * Важно: сначала определяем ВСЕ полные линии, потом очищаем —
     * чтобы пересечения не влияли на определение полноты.
     */
    public int clearLines() {
        boolean[] fullRows = new boolean[SIZE];
        boolean[] fullCols = new boolean[SIZE];
        int cleared = 0;

        // Определяем полные строки
        for (int r = 0; r < SIZE; r++) {
            boolean full = true;
            for (int c = 0; c < SIZE; c++) {
                if (cells[r][c] == 0) { full = false; break; }
            }
            if (full) { fullRows[r] = true; cleared++; }
        }

        // Определяем полные столбцы
        for (int c = 0; c < SIZE; c++) {
            boolean full = true;
            for (int r = 0; r < SIZE; r++) {
                if (cells[r][c] == 0) { full = false; break; }
            }
            if (full) { fullCols[c] = true; cleared++; }
        }

        // Очищаем все найденные линии за один проход
        // (избегаем двойного сброса пересечений через единый проход)
        for (int r = 0; r < SIZE; r++) {
            for (int c = 0; c < SIZE; c++) {
                if (fullRows[r] || fullCols[c]) {
                    cells[r][c] = 0;
                }
            }
        }

        return cleared;
    }

    public boolean sameAs(BoardState other) {
        return other != null && hammingDistance(other) == 0;
    }

    public int hammingDistance(BoardState other) {
        if (other == null) return SIZE * SIZE;
        int distance = 0;
        for (int r = 0; r < SIZE; r++) {
            for (int c = 0; c < SIZE; c++) {
                if (cells[r][c] != other.cells[r][c]) distance++;
            }
        }
        return distance;
    }

    public String signature() {
        StringBuilder sb = new StringBuilder(SIZE * SIZE);
        for (int r = 0; r < SIZE; r++) {
            for (int c = 0; c < SIZE; c++) sb.append(cells[r][c] == 1 ? '1' : '0');
        }
        return sb.toString();
    }

    /** A stable Block Blast frame cannot contain an uncleared full line. */
    public boolean hasFullLine() {
        for (int r = 0; r < SIZE; r++) {
            boolean full = true;
            for (int c = 0; c < SIZE; c++) full &= cells[r][c] == 1;
            if (full) return true;
        }
        for (int c = 0; c < SIZE; c++) {
            boolean full = true;
            for (int r = 0; r < SIZE; r++) full &= cells[r][c] == 1;
            if (full) return true;
        }
        return false;
    }

    // ====================================================
    //  Отладка
    // ====================================================

    /**
     * ASCII-визуализация доски в лог
     */
    public String toAscii() {
        StringBuilder sb = new StringBuilder();

        // Заголовок — один символ на колонку
        sb.append("  ");
        for (int c = 0; c < SIZE; c++) sb.append(c);
        sb.append("\n");

        // Строки
        for (int r = 0; r < SIZE; r++) {
            sb.append(r).append(" ");
            for (int c = 0; c < SIZE; c++) {
                sb.append(cells[r][c] == 1 ? "#" : ".");
            }
            sb.append("\n");
        }

        return sb.toString();
    }

    /**
     * Компактная строка для логов (одна строка)
     */
    public String toCompactString() {
        return "BoardState[filled=" + filledCount()
                + "/" + (SIZE * SIZE) + "]";
    }
}