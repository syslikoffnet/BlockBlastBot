package com.bbbot.autoplayer.core;

public class Piece {
    public int[][] shape;  // 2D массив: 1=заполнено, 0=пусто
    public int rows;
    public int cols;
    public boolean exists;
    public int index;       // 0, 1, 2 — позиция в слоте

    public Piece(int index) {
        this.index = index;
        this.shape = new int[5][5];
        this.rows = 0;
        this.cols = 0;
        this.exists = false;
    }

    public int blockCount() {
        int count = 0;
        for (int r = 0; r < rows; r++)
            for (int c = 0; c < cols; c++)
                if (shape[r][c] == 1) count++;
        return count;
    }

    public String toAscii() {
        if (!exists) return "(пусто)";
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                sb.append(shape[r][c] == 1 ? "██" : "░░");
            }
            sb.append("\n");
        }
        return sb.toString();
    }
}