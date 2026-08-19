package com.bbbot.autoplayer.core;

import java.util.Arrays;

public class Piece {
    public int[][] shape;
    public int rows;
    public int cols;
    public boolean exists;
    public int index;

    // Vision metadata used for an exact grab point and fail-safe decisions.
    public float confidence;
    public int sourceX = -1;
    public int sourceY = -1;
    public int anchorRow;
    public int anchorCol;
    public float visualCellSize;
    public boolean knownShape;

    public Piece(int index) {
        this.index = index;
        this.shape = new int[5][5];
    }

    public Piece copy() {
        Piece copy = new Piece(index);
        copy.rows = rows;
        copy.cols = cols;
        copy.exists = exists;
        copy.confidence = confidence;
        copy.sourceX = sourceX;
        copy.sourceY = sourceY;
        copy.anchorRow = anchorRow;
        copy.anchorCol = anchorCol;
        copy.visualCellSize = visualCellSize;
        copy.knownShape = knownShape;
        for (int r = 0; r < shape.length; r++) {
            System.arraycopy(shape[r], 0, copy.shape[r], 0, shape[r].length);
        }
        return copy;
    }

    public boolean isValid() {
        if (!exists) return rows == 0 && cols == 0;
        if (rows < 1 || rows > 5 || cols < 1 || cols > 5) return false;
        if (blockCount() < 1 || blockCount() > 15) return false;
        return anchorRow >= 0 && anchorRow < rows
                && anchorCol >= 0 && anchorCol < cols
                && shape[anchorRow][anchorCol] == 1;
    }

    public int blockCount() {
        int count = 0;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (shape[r][c] == 1) count++;
            }
        }
        return count;
    }

    public String signature() {
        if (!exists) return "empty";
        StringBuilder sb = new StringBuilder();
        sb.append(rows).append('x').append(cols).append(':');
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) sb.append(shape[r][c]);
        }
        return sb.toString();
    }

    public boolean sameShape(Piece other) {
        if (other == null || exists != other.exists) return false;
        if (!exists) return true;
        if (rows != other.rows || cols != other.cols) return false;
        for (int r = 0; r < rows; r++) {
            if (!Arrays.equals(Arrays.copyOf(shape[r], cols),
                    Arrays.copyOf(other.shape[r], cols))) return false;
        }
        return true;
    }

    public String toAscii() {
        if (!exists) return "(пусто, confidence=" + String.format("%.2f", confidence) + ")";
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                sb.append(shape[r][c] == 1 ? "██" : "░░");
            }
            sb.append('\n');
        }
        sb.append("confidence=").append(String.format("%.2f", confidence))
                .append(" anchor=").append(anchorRow).append(',').append(anchorCol)
                .append(" source=").append(sourceX).append(',').append(sourceY);
        return sb.toString();
    }
}
