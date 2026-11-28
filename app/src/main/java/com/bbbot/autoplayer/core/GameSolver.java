package com.bbbot.autoplayer.core;

import android.util.Log;
import java.util.*;

public class GameSolver {
    private static final String TAG = "Solver";

    // ====== Константы ======
    private static final int BOARD_SIZE = 8; // 8x8 board
    private static final int BEAM_WIDTH = 1200;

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
    private static final double SCORE_OPEN_3X3       = 90.0;
    private static final double PENALTY_NO_3X3       = -650.0;
    private static final double SCORE_RISK_MOBILITY  = 18.0;
    private static final double PENALTY_ROUGH_EDGE   = -7.0;

    private static final int[][] NEIGHBOURS = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};

    // Instance scratch buffers for the hot scoring path. solve() runs on a
    // single worker thread (and on the test thread), never concurrently on
    // one instance — same contract as the pre-existing solveLog state.
    private final boolean[][] visitedScratch =
            new boolean[BOARD_SIZE][BOARD_SIZE];
    private final int[] queueRow = new int[BOARD_SIZE * BOARD_SIZE];
    private final int[] queueCol = new int[BOARD_SIZE * BOARD_SIZE];

    // Largest standard threats documented for Classic: 3x3 and 1x5 in both orientations.
    private static final int[][][] RISK_SHAPES = {
            {{1, 1, 1}, {1, 1, 1}, {1, 1, 1}},
            {{1, 1, 1, 1, 1}},
            {{1}, {1}, {1}, {1}, {1}},
            {{1, 0, 0}, {1, 0, 0}, {1, 1, 1}},
            {{1, 1, 1}, {0, 0, 1}, {0, 0, 1}}
    };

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
            sb.append("Оценка: ").append(String.format("%.0f", totalScore));
            sb.append(" · линий: ").append(totalLinesCleared).append("\n");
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
        double ranking;

        SearchState(BoardState b, List<Move> m, int l) {
            // Takes ownership of the list; callers build it once for
            // survivors only (no defensive second copy on the hot path).
            board = b;
            moves = m;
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
            if (pieces[i] != null && pieces[i].exists && pieces[i].isValid()) {
                available.add(i);
                log("Piece " + (i + 1) + ": " + pieces[i].signature()
                        + " confidence=" + String.format("%.2f", pieces[i].confidence));
            } else if (pieces[i] != null && pieces[i].exists) {
                log("Piece " + (i + 1) + " rejected as structurally invalid");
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
            log("Three-piece search failed, trying legal single moves...");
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
    //  ВСЕ ПОРЯДКИ + ШИРОКИЙ BEAM ПО ЛУЧШИМ СОСТОЯНИЯМ
    // ====================================================

    private Solution searchAllCombinations(BoardState board,
                                            Piece[] pieces,
                                            List<Integer> order) {
        List<SearchState> frontier = new ArrayList<>();
        frontier.add(new SearchState(board.copy(), new ArrayList<>(), 0));
        // Score every placement into one reused board; allocate boards and
        // move lists only for states that actually enter the beam.
        BoardState scratch = new BoardState();

        for (int depth = 0; depth < order.size(); depth++) {
            int pieceIndex = order.get(depth);
            Piece piece = pieces[pieceIndex];
            PriorityQueue<SearchState> bestLayer = new PriorityQueue<>(
                    Comparator.comparingDouble(state -> state.ranking));

            for (SearchState state : frontier) {
                for (int row = 0; row <= BOARD_SIZE - piece.rows; row++) {
                    for (int col = 0; col <= BOARD_SIZE - piece.cols; col++) {
                        if (!state.board.canPlace(piece, row, col)) continue;
                        scratch.copyFrom(state.board);
                        scratch.place(piece, row, col);
                        int lines = scratch.clearLines();
                        int totalLines = state.linesCleared + lines;

                        double quickScore = evaluateQuick(scratch, totalLines);
                        // Cheap but geometry-aware ordering; expensive
                        // future-piece mobility is calculated only for the
                        // surviving final layer.
                        double ranking = quickScore + penaltyHoles(scratch)
                                + connectivityBonus(scratch)
                                + boardRoughnessPenalty(scratch);
                        if (bestLayer.size() >= BEAM_WIDTH
                                && ranking <= bestLayer.peek().ranking) {
                            continue;
                        }

                        BoardState nextBoard = scratch.copy();
                        Move move = new Move(pieceIndex, row, col);
                        move.score = quickScore;
                        move.reason = lines > 0 ? "очищает " + lines : "сохраняет пространство";
                        List<Move> moves = new ArrayList<>(state.moves);
                        moves.add(move);

                        SearchState next = new SearchState(nextBoard, moves, totalLines);
                        next.ranking = ranking;
                        if (bestLayer.size() < BEAM_WIDTH) {
                            bestLayer.add(next);
                        } else {
                            bestLayer.poll();
                            bestLayer.add(next);
                        }
                    }
                }
            }

            if (bestLayer.isEmpty()) return null;
            frontier = new ArrayList<>(bestLayer);
        }

        Solution best = null;
        BoardState bestBoard = null;
        for (SearchState state : frontier) {
            double score = evaluateFinal(state.board, state.linesCleared);
            if (best == null || score > best.totalScore) {
                best = new Solution();
                best.moves = new ArrayList<>(state.moves);
                best.totalScore = score;
                best.totalLinesCleared = state.linesCleared;
                bestBoard = state.board;
            }
        }
        if (best != null && bestBoard != null) {
            best.details = "  резерв: 3x3=" + countPlacements(bestBoard, RISK_SHAPES[0])
                    + " h5=" + countPlacements(bestBoard, RISK_SHAPES[1])
                    + " v5=" + countPlacements(bestBoard, RISK_SHAPES[2]) + "\n";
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
                                ? "очищает " + lines : "лучшее доступное место";
                    }
                }
            }
        }

        if (bestMove == null) return null;

        Solution sol = new Solution();
        sol.moves.add(bestMove);
        sol.totalScore = bestScore;
        BoardState result = board.copy();
        result.place(pieces[bestMove.pieceIndex], bestMove.row, bestMove.col);
        sol.totalLinesCleared = result.clearLines();
        sol.details = "  резерв: 3x3=" + countPlacements(result, RISK_SHAPES[0])
                + " h5=" + countPlacements(result, RISK_SHAPES[1])
                + " v5=" + countPlacements(result, RISK_SHAPES[2]) + "\n";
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
        score += futurePieceMobility(board);
        score += boardRoughnessPenalty(board);
        return score;
    }

    /** Only rows and columns clear in Classic; filled 4x4 areas are not lines. */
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
     * Штраф за изолированные дырки
     */
    private double penaltyHoles(BoardState board) {
        double penalty = 0;

        for (int r = 0; r < BOARD_SIZE; r++) {
            for (int c = 0; c < BOARD_SIZE; c++) {
                if (board.cells[r][c] != 0) continue;

                int walls = 0;
                for (int[] d : NEIGHBOURS) {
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
        for (int r = 0; r < BOARD_SIZE; r++) {
            Arrays.fill(visitedScratch[r], false);
        }
        int maxRegion = 0;
        int numRegions = 0;

        for (int r = 0; r < BOARD_SIZE; r++) {
            for (int c = 0; c < BOARD_SIZE; c++) {
                if (board.cells[r][c] == 0 && !visitedScratch[r][c]) {
                    int size = bfsSize(board, visitedScratch, r, c);
                    numRegions++;
                    if (size > maxRegion) maxRegion = size;
                }
            }
        }

        if (numRegions == 0) return 0;

        return maxRegion * 4.0 + (numRegions - 1) * PENALTY_FRAGMENTATION;
    }

    /**
     * Keep legal homes for the largest/common dangerous future pieces. This is
     * a direct mobility measure, not a folklore preference for a fixed corner.
     */
    private double futurePieceMobility(BoardState board) {
        int openThreeByThree = countPlacements(board, RISK_SHAPES[0]);
        double score = openThreeByThree > 0
                ? openThreeByThree * SCORE_OPEN_3X3 : PENALTY_NO_3X3;
        for (int index = 1; index < RISK_SHAPES.length; index++) {
            score += countPlacements(board, RISK_SHAPES[index]) * SCORE_RISK_MOBILITY;
        }
        return score;
    }

    private int countPlacements(BoardState board, int[][] shape) {
        int rows = shape.length;
        int cols = shape[0].length;
        int placements = 0;
        for (int startRow = 0; startRow <= BOARD_SIZE - rows; startRow++) {
            for (int startCol = 0; startCol <= BOARD_SIZE - cols; startCol++) {
                boolean fits = true;
                for (int row = 0; row < rows && fits; row++) {
                    for (int col = 0; col < cols; col++) {
                        if (shape[row][col] == 1
                                && board.cells[startRow + row][startCol + col] == 1) {
                            fits = false;
                            break;
                        }
                    }
                }
                if (fits) placements++;
            }
        }
        return placements;
    }

    /** Penalises scattered checkerboard edges that create awkward one-cell gaps. */
    private double boardRoughnessPenalty(BoardState board) {
        int transitions = 0;
        for (int row = 0; row < BOARD_SIZE; row++) {
            for (int col = 0; col < BOARD_SIZE; col++) {
                if (row + 1 < BOARD_SIZE
                        && board.cells[row][col] != board.cells[row + 1][col]) transitions++;
                if (col + 1 < BOARD_SIZE
                        && board.cells[row][col] != board.cells[row][col + 1]) transitions++;
            }
        }
        return transitions * PENALTY_ROUGH_EDGE;
    }

    // BFS на массивах (быстрее LinkedList); queues come from instance
    // scratch so the hot scoring path performs no allocation.
    private int bfsSize(BoardState board, boolean[][] visited, int sr, int sc) {
        int[] qr = queueRow;
        int[] qc = queueCol;
        int head = 0, tail = 0;
        qr[tail] = sr; qc[tail] = sc; tail++;
        visited[sr][sc] = true;

        while (head < tail) {
            int r = qr[head], c = qc[head]; head++;
            for (int[] d : NEIGHBOURS) {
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