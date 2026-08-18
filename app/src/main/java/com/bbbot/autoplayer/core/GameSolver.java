package com.bbbot.autoplayer.core;

import android.util.Log;
import java.util.*;

public class GameSolver {
    private static final String TAG = "Solver";

    // ====== Константы ======
    private static final int BOARD_SIZE = 8; // 8x8 доска

    // Оценка
    private static final double SCORE_LINE_CLEAR     = 2000.0;
    private static final double SCORE_NEAR_FULL_1    = 400.0;
    private static final double SCORE_NEAR_FULL_2    = 150.0;
    private static final double SCORE_NEAR_FULL_3    = 50.0;
    private static final double PENALTY_HOLE_3WALLS  = -80.0;
    private static final double PENALTY_HOLE_4WALLS  = -200.0;
    private static final double PENALTY_FRAGMENTATION = -15.0;
    private static final double SCORE_EMPTY_CELL     = 8.0;
    private static final double SCORE_COMBO_MULTI    = 500.0;

    // ====== Data classes ======

    public static class Move {
        public int pieceIndex;
        public int row, col;
        public double score;
        public String reason;

        public Move(int pi, int r, int c) {
            pieceIndex = pi;
            row = r;
            col = c;
        }

        @Override
        public String toString() {
            return "P" + (pieceIndex + 1) + "→(" + row + "," + col + ")"
                    + " score=" + String.format("%.0f", score)
                    + (reason != null ? " [" + reason + "]" : "");
        }
    }

    public static class Solution {
        public List<Move> moves = new ArrayList<>();
        public double totalScore = Double.NEGATIVE_INFINITY;
        public int totalLinesCleared;
        public String details;

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append("Score: ").append(String.format("%.0f", totalScore));
            sb.append(" Lines: ").append(totalLinesCleared).append("\n");
            for (int i = 0; i < moves.size(); i++) {
                sb.append("  ").append(i + 1).append(". ")
                  .append(moves.get(i)).append("\n");
            }
            if (details != null) sb.append(details);
            return sb.toString();
        }
    }

    // ====== Внутренний класс состояния поиска ======

    private static class SearchState {
        BoardState board;
        List<Move> moves;
        int linesCleared;

        SearchState(BoardState b, List<Move> m, int l) {
            board = b;
            moves = new ArrayList<>(m);
            linesCleared = l;
        }
    }

    private StringBuilder solveLog = new StringBuilder();

    public String getSolveLog() {
        return solveLog.toString();
    }

    // ====================================================
    //  ГЛАВНЫЙ МЕТОД
    // ====================================================

    public Solution solve(BoardState board, Piece[] pieces) {
        solveLog.setLength(0);
        log("=== SOLVER START ===");
        log("Board filled: " + board.filledCount() + "/" + (BOARD_SIZE * BOARD_SIZE));

        // Собираем доступные фигуры
        List<Integer> available = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            if (pieces[i] != null && pieces[i].exists) {
                available.add(i);
                log("Piece " + (i + 1) + ": " + pieces[i].rows + "x" + pieces[i].cols);
            }
        }

        if (available.isEmpty()) {
            log("No pieces available!");
            return null;
        }

        Solution best = null;

        // Перебираем все перестановки порядка фигур
        List<List<Integer>> perms = permutations(available);
        log("Permutations to test: " + perms.size());

        for (List<Integer> perm : perms) {
            Solution sol = searchAllCombinations(board, pieces, perm);
            if (sol != null) {
                if (best == null || sol.totalScore > best.totalScore) {
                    best = sol;
                    log("New best [perm=" + perm + "]: score="
                            + String.format("%.0f", best.totalScore)
                            + " lines=" + best.totalLinesCleared);
                }
            }
        }

        // Fallback — хотя бы один ход
        if (best == null) {
            log("Full search failed, trying single moves...");
            best = findBestSingleMove(board, pieces, available);
        }

        if (best != null) {
            log("\n=== BEST SOLUTION ===\n" + best);
        } else {
            log("NO VALID MOVES FOUND!");
        }

        return best;
    }

    // ====================================================
    //  ПОЛНЫЙ ПЕРЕБОР (итеративный DFS)
    // ====================================================

    private Solution searchAllCombinations(BoardState board,
                                            Piece[] pieces,
                                            List<Integer> order) {
        Solution best = null;
        Deque<SearchState> stack = new ArrayDeque<>();
        stack.push(new SearchState(board.copy(), new ArrayList<>(), 0));

        while (!stack.isEmpty()) {
            SearchState state = stack.pop();
            int depth = state.moves.size();

            // Все фигуры размещены — финальная оценка
            if (depth == order.size()) {
                double score = evaluateFinal(state.board, state.linesCleared);
                if (best == null || score > best.totalScore) {
                    best = new Solution();
                    best.moves = new ArrayList<>(state.moves);
                    best.totalScore = score;
                    best.totalLinesCleared = state.linesCleared;
                }
                continue;
            }

            int pieceIdx = order.get(depth);
            Piece piece = pieces[pieceIdx];

            // Перебираем все позиции для текущей фигуры
            for (int r = 0; r <= BOARD_SIZE - piece.rows; r++) {
                for (int c = 0; c <= BOARD_SIZE - piece.cols; c++) {
                    if (!state.board.canPlace(piece, r, c)) continue;

                    BoardState next = state.board.copy();
                    next.place(piece, r, c);
                    int lines = next.clearLines();
                    int newLines = state.linesCleared + lines;

                    // Прунинг: отсекаем заведомо плохие ветки
                    double quickScore = evaluateQuick(next, newLines);
                    if (best != null) {
                        int remaining = order.size() - depth - 1;
                        double optimisticBonus = remaining * 2 * SCORE_LINE_CLEAR
                                + remaining * 4 * SCORE_COMBO_MULTI;
                        if (quickScore + optimisticBonus < best.totalScore - 3000) {
                            continue;
                        }
                    }

                    Move move = new Move(pieceIdx, r, c);
                    move.score = quickScore;
                    move.reason = lines > 0 ? "clears " + lines : "positional";

                    List<Move> newMoves = new ArrayList<>(state.moves);
                    newMoves.add(move);

                    stack.push(new SearchState(next, newMoves, newLines));
                }
            }
        }

        return best;
    }

    // ====================================================
    //  FALLBACK: лучший одиночный ход
    // ====================================================

    private Solution findBestSingleMove(BoardState board,
                                         Piece[] pieces,
                                         List<Integer> available) {
        Move bestMove = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (int pi : available) {
            Piece piece = pieces[pi];
            for (int r = 0; r <= BOARD_SIZE - piece.rows; r++) {
                for (int c = 0; c <= BOARD_SIZE - piece.cols; c++) {
                    if (!board.canPlace(piece, r, c)) continue;

                    BoardState test = board.copy();
                    test.place(piece, r, c);
                    int lines = test.clearLines();
                    double score = evaluateFinal(test, lines);

                    if (score > bestScore) {
                        bestScore = score;
                        bestMove = new Move(pi, r, c);
                        bestMove.score = score;
                        bestMove.reason = lines > 0
                                ? "clears " + lines : "best pos";
                    }
                }
            }
        }

        if (bestMove == null) return null;

        Solution sol = new Solution();
        sol.moves.add(bestMove);
        sol.totalScore = bestScore;
        return sol;
    }

    // ====================================================
    //  ФУНКЦИИ ОЦЕНКИ
    // ====================================================

    /**
     * Быстрая оценка — используется при прунинге в DFS
     */
    private double evaluateQuick(BoardState board, int totalLines) {
        double score = 0;

        // Линии — главный приоритет
        score += totalLines * SCORE_LINE_CLEAR;
        if (totalLines > 1) score += totalLines * totalLines * SCORE_COMBO_MULTI;

        // Почти полные линии
        score += countNearFullLines(board);

        // Бонус за пустые клетки
        score += board.emptyCount() * SCORE_EMPTY_CELL;

        return score;
    }

    /**
     * Полная оценка финального состояния
     */
    private double evaluateFinal(BoardState board, int totalLines) {
        double score = evaluateQuick(board, totalLines);
        score += penaltyHoles(board);
        score += connectivityBonus(board);
        return score;
    }

    /**
     * Бонусы за почти заполненные строки, столбцы и блоки 2x2
     * (для 8x8 блоки 3x3 не делятся ровно, используем 4x4 или 2x2)
     */
    private double countNearFullLines(BoardState board) {
        double score = 0;

        // Строки
        for (int r = 0; r < BOARD_SIZE; r++) {
            int filled = 0;
            for (int c = 0; c < BOARD_SIZE; c++) {
                if (board.cells[r][c] == 1) filled++;
            }
            score += lineBonus(filled);
        }

        // Столбцы
        for (int c = 0; c < BOARD_SIZE; c++) {
            int filled = 0;
            for (int r = 0; r < BOARD_SIZE; r++) {
                if (board.cells[r][c] == 1) filled++;
            }
            score += lineBonus(filled);
        }

        // Блоки 4x4 (8x8 делится на 4 блока 4x4)
        score += nearFullBlockBonus(board, 4);

        return score;
    }

    private double lineBonus(int filled) {
        // filled == BOARD_SIZE — линия полная, clearLines уже убрала её
        if (filled == BOARD_SIZE - 1) return SCORE_NEAR_FULL_1; // 7/8
        if (filled == BOARD_SIZE - 2) return SCORE_NEAR_FULL_2; // 6/8
        if (filled == BOARD_SIZE - 3) return SCORE_NEAR_FULL_3; // 5/8
        return 0;
    }

    /**
     * Бонус за почти заполненные блоки размером blockSize x blockSize
     * Для 8x8: blockSize=4 даёт 4 блока (2x2 блока)
     */
    private double nearFullBlockBonus(BoardState board, int blockSize) {
        double score = 0;
        int blocksPerSide = BOARD_SIZE / blockSize; // 8/4 = 2

        for (int br = 0; br < blocksPerSide; br++) {
            for (int bc = 0; bc < blocksPerSide; bc++) {
                int filled = 0;
                int total = blockSize * blockSize;

                for (int r = br * blockSize; r < (br + 1) * blockSize; r++) {
                    for (int c = bc * blockSize; c < (bc + 1) * blockSize; c++) {
                        if (board.cells[r][c] == 1) filled++;
                    }
                }

                if (filled == total)         score += SCORE_LINE_CLEAR;
                else if (filled == total - 1) score += SCORE_NEAR_FULL_1 * 0.5;
                else if (filled == total - 2) score += SCORE_NEAR_FULL_2 * 0.5;
            }
        }
        return score;
    }

    /**
     * Штраф за изолированные дырки
     */
    private double penaltyHoles(BoardState board) {
        double penalty = 0;
        int[][] dirs = {{-1,0},{1,0},{0,-1},{0,1}};

        for (int r = 0; r < BOARD_SIZE; r++) {
            for (int c = 0; c < BOARD_SIZE; c++) {
                if (board.cells[r][c] != 0) continue;

                int walls = 0;
                for (int[] d : dirs) {
                    int nr = r + d[0], nc = c + d[1];
                    if (nr < 0 || nr >= BOARD_SIZE
                            || nc < 0 || nc >= BOARD_SIZE
                            || board.cells[nr][nc] == 1) {
                        walls++;
                    }
                }

                if (walls == 4) penalty += PENALTY_HOLE_4WALLS;
                else if (walls == 3) penalty += PENALTY_HOLE_3WALLS;
            }
        }
        return penalty;
    }

    /**
     * Бонус за связность пустого пространства
     */
    private double connectivityBonus(BoardState board) {
        boolean[][] visited = new boolean[BOARD_SIZE][BOARD_SIZE];
        List<Integer> regionSizes = new ArrayList<>();

        for (int r = 0; r < BOARD_SIZE; r++) {
            for (int c = 0; c < BOARD_SIZE; c++) {
                if (board.cells[r][c] == 0 && !visited[r][c]) {
                    regionSizes.add(bfsSize(board, visited, r, c));
                }
            }
        }

        if (regionSizes.isEmpty()) return 0;

        int maxRegion = Collections.max(regionSizes);
        int numRegions = regionSizes.size();

        return maxRegion * 4.0 + (numRegions - 1) * PENALTY_FRAGMENTATION;
    }

    // BFS на массивах (быстрее LinkedList)
    private int bfsSize(BoardState board, boolean[][] visited, int sr, int sc) {
        int[] qr = new int[BOARD_SIZE * BOARD_SIZE];
        int[] qc = new int[BOARD_SIZE * BOARD_SIZE];
        int head = 0, tail = 0;
        qr[tail] = sr; qc[tail] = sc; tail++;
        visited[sr][sc] = true;
        int[][] dirs = {{-1,0},{1,0},{0,-1},{0,1}};

        while (head < tail) {
            int r = qr[head], c = qc[head]; head++;
            for (int[] d : dirs) {
                int nr = r + d[0], nc = c + d[1];
                if (nr >= 0 && nr < BOARD_SIZE
                        && nc >= 0 && nc < BOARD_SIZE
                        && !visited[nr][nc]
                        && board.cells[nr][nc] == 0) {
                    visited[nr][nc] = true;
                    qr[tail] = nr; qc[tail] = nc; tail++;
                }
            }
        }
        return tail;
    }

    // ====================================================
    //  УТИЛИТЫ
    // ====================================================

    private List<List<Integer>> permutations(List<Integer> list) {
        List<List<Integer>> result = new ArrayList<>();
        permHelper(list, 0, result);
        return result;
    }

    private void permHelper(List<Integer> list, int start,
                             List<List<Integer>> result) {
        if (start == list.size()) {
            result.add(new ArrayList<>(list));
            return;
        }
        for (int i = start; i < list.size(); i++) {
            Collections.swap(list, start, i);
            permHelper(list, start + 1, result);
            Collections.swap(list, start, i);
        }
    }

    private void log(String msg) {
        solveLog.append(msg).append("\n");
        Log.d(TAG, msg);
    }
}