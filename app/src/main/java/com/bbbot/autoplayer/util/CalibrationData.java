package com.bbbot.autoplayer.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

public class CalibrationData {
    private static final String TAG = "CalibData";
    private static final String PREFS = "bbbot_calibration";

    // ═══════════════════════════════════════════════════════════════
    //  ПОЛЕ 8x8
    // ═══════════════════════════════════════════════════════════════
    public int gridX = 36;
    public int gridY = 530;
    public int cellSize = 131;
    public int cellGap = 0;

    // ═══════════════════════════════════════════════════════════════
    //  ЗОНА ФИГУР (3 центральных точки для сканирования и кликов)
    // ═══════════════════════════════════════════════════════════════
    public int piecesY = 1750;
    public int piece1X = 180;
    public int piece2X = 540;
    public int piece3X = 900;
    
    // Размер зоны вокруг центра фигуры, в которой алгоритм ищет блоки
    public int pieceAreaW = 280;
    public int pieceAreaH = 280;
    
    // Ожидаемый размер одной клетки в хотбаре (вычисляется как pieceAreaW / 5)
    public int pieceCellSize = 56; 

    // ═══════════════════════════════════════════════════════════════
    //  НАСТРОЙКИ СВАЙПА И ЭКРАНА
    // ═══════════════════════════════════════════════════════════════
    // Смещение пальца вверх при перетаскивании (чтобы не закрывать фигуру)
    public int dragOffsetY = -300; 

    public int screenW = 1080;
    public int screenH = 2400;

    // ═══════════════════════════════════════════════════════════════
    //  СОХРАНЕНИЕ (SAVE)
    // ═══════════════════════════════════════════════════════════════
    public void save(Context ctx) {
        SharedPreferences.Editor e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        
        e.putInt("gridX", gridX);
        e.putInt("gridY", gridY);
        e.putInt("cellSize", cellSize);
        e.putInt("cellGap", cellGap);
        
        e.putInt("piecesY", piecesY);
        e.putInt("piece1X", piece1X);
        e.putInt("piece2X", piece2X);
        e.putInt("piece3X", piece3X);
        e.putInt("pieceAreaW", pieceAreaW);
        e.putInt("pieceAreaH", pieceAreaH);
        e.putInt("pieceCellSize", pieceCellSize);
        
        e.putInt("dragOffsetY", dragOffsetY);
        e.putInt("screenW", screenW);
        e.putInt("screenH", screenH);
        
        e.putBoolean("calibrated", true);
        e.apply();
        Log.i(TAG, "Calibration saved: " + this.toString());
    }

    // ═══════════════════════════════════════════════════════════════
    //  ЗАГРУЗКА (LOAD)
    // ═══════════════════════════════════════════════════════════════
    public boolean load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!sp.getBoolean("calibrated", false)) return false;
        
        gridX = sp.getInt("gridX", gridX);
        gridY = sp.getInt("gridY", gridY);
        cellSize = sp.getInt("cellSize", cellSize);
        cellGap = sp.getInt("cellGap", cellGap);
        
        piecesY = sp.getInt("piecesY", piecesY);
        piece1X = sp.getInt("piece1X", piece1X);
        piece2X = sp.getInt("piece2X", piece2X);
        piece3X = sp.getInt("piece3X", piece3X);
        pieceAreaW = sp.getInt("pieceAreaW", pieceAreaW);
        pieceAreaH = sp.getInt("pieceAreaH", pieceAreaH);
        pieceCellSize = sp.getInt("pieceCellSize", pieceCellSize);
        
        dragOffsetY = sp.getInt("dragOffsetY", dragOffsetY);
        screenW = sp.getInt("screenW", screenW);
        screenH = sp.getInt("screenH", screenH);
        
        Log.i(TAG, "Calibration loaded: " + this.toString());
        return true;
    }

    // ═══════════════════════════════════════════════════════════════
    //  ПОМОЩНИКИ ДЛЯ РАСЧЁТОВ
    // ═══════════════════════════════════════════════════════════════
    
    /** Получить X-координату центра клетки поля по колонке (0-7) */
    public int getCellCenterX(int col) {
        return gridX + col * (cellSize + cellGap) + cellSize / 2;
    }

    /** Получить Y-координату центра клетки поля по строке (0-7) */
    public int getCellCenterY(int row) {
        return gridY + row * (cellSize + cellGap) + cellSize / 2;
    }

    /** Получить X-координату центра слота фигуры (0 = левая, 1 = центр, 2 = правая) */
    public int getPieceSlotX(int index) {
        switch (index) {
            case 0: return piece1X;
            case 1: return piece2X;
            case 2: return piece3X;
            default: return piece2X;
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  ВЫВОД ДЛЯ ОТЛАДКИ
    // ═══════════════════════════════════════════════════════════════
    @Override
    public String toString() {
        return "Поле: (" + gridX + "," + gridY + ") клетка " + cellSize + "px\n" +
               "Фигуры: Y=" + piecesY + ", X=[" + piece1X + ", " + piece2X + ", " + piece3X + "]\n" +
               "Зона сканирования: " + pieceAreaW + "x" + pieceAreaH + " (клетка хотбара ~" + pieceCellSize + "px)\n" +
               "Экран: " + screenW + "x" + screenH;
    }
}