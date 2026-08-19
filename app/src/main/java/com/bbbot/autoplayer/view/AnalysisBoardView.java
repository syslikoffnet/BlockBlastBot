package com.bbbot.autoplayer.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import com.bbbot.autoplayer.R;
import com.bbbot.autoplayer.core.BoardState;
import com.bbbot.autoplayer.core.GameSolver;
import com.bbbot.autoplayer.core.Piece;

/** Compact visual diagnostic: recognised board, tray pieces and planned first move. */
public class AnalysisBoardView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private BoardState board;
    private Piece[] pieces;
    private GameSolver.Move move;

    private int emptyColor;
    private int filledColor;
    private int targetColor;
    private int lineColor;
    private int mutedColor;

    public AnalysisBoardView(Context context) {
        this(context, null);
    }

    public AnalysisBoardView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AnalysisBoardView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        emptyColor = color(R.color.cell_empty);
        filledColor = color(R.color.cell_filled);
        targetColor = color(R.color.cell_target);
        lineColor = color(R.color.grid_line);
        mutedColor = color(R.color.text_muted);
        textPaint.setColor(mutedColor);
        textPaint.setTextSize(dp(11));
        textPaint.setTextAlign(Paint.Align.CENTER);
        setContentDescription("Распознанное поле Block Blast и три фигуры");
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
    }

    public void setAnalysis(BoardState boardState, Piece[] detectedPieces) {
        board = boardState == null ? null : boardState.copy();
        pieces = new Piece[3];
        for (int index = 0; index < pieces.length; index++) {
            pieces[index] = detectedPieces != null && index < detectedPieces.length
                    && detectedPieces[index] != null ? detectedPieces[index].copy() : new Piece(index);
        }
        move = null;
        invalidate();
    }

    public void setPlannedMove(GameSolver.Move plannedMove) {
        move = plannedMove;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int desired = Math.round(width * 1.24f);
        int height = resolveSize(desired, heightMeasureSpec);
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float horizontalPadding = dp(14);
        float boardSide = Math.min(width - horizontalPadding * 2f, getHeight() * 0.72f);
        float left = (width - boardSide) * 0.5f;
        float top = dp(10);
        float pitch = boardSide / 8f;
        float gap = Math.max(1.5f, pitch * 0.045f);
        float radius = Math.max(3f, pitch * 0.10f);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(lineColor);
        canvas.drawRoundRect(new RectF(left - gap, top - gap,
                left + boardSide + gap, top + boardSide + gap), radius * 1.5f, radius * 1.5f, paint);

        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                boolean occupied = board != null && board.cells[row][col] == 1;
                boolean target = isTargetCell(row, col);
                paint.setColor(target ? targetColor : (occupied ? filledColor : emptyColor));
                float x = left + col * pitch + gap;
                float y = top + row * pitch + gap;
                canvas.drawRoundRect(new RectF(x, y, x + pitch - gap * 2f,
                        y + pitch - gap * 2f), radius, radius, paint);
                if (occupied) {
                    paint.setColor(0x28FFFFFF);
                    canvas.drawRoundRect(new RectF(x + gap, y + gap,
                            x + pitch - gap * 3f, y + pitch * 0.38f),
                            radius * 0.7f, radius * 0.7f, paint);
                }
            }
        }

        float trayTop = top + boardSide + dp(22);
        textPaint.setTextSize(dp(10));
        for (int index = 0; index < 3; index++) {
            float slotCenter = width * (index * 2f + 1f) / 6f;
            Piece piece = pieces == null ? null : pieces[index];
            drawPiece(canvas, piece, slotCenter, trayTop + dp(28), pitch * 0.46f);
            textPaint.setColor(piece != null && piece.exists ? mutedColor : color(R.color.status_warn));
            String label = piece != null && piece.exists
                    ? "P" + (index + 1) + " · " + Math.round(piece.confidence * 100f) + "%"
                    : "P" + (index + 1) + " · пусто";
            canvas.drawText(label, slotCenter, trayTop + dp(68), textPaint);
        }
    }

    private boolean isTargetCell(int boardRow, int boardCol) {
        if (move == null || pieces == null || move.pieceIndex < 0 || move.pieceIndex >= pieces.length) {
            return false;
        }
        Piece piece = pieces[move.pieceIndex];
        if (piece == null || !piece.exists) return false;
        int row = boardRow - move.row;
        int col = boardCol - move.col;
        return row >= 0 && row < piece.rows && col >= 0 && col < piece.cols
                && piece.shape[row][col] == 1;
    }

    private void drawPiece(Canvas canvas, Piece piece, float centerX, float centerY, float pitch) {
        if (piece == null || !piece.exists) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(lineColor);
            canvas.drawCircle(centerX, centerY, dp(15), paint);
            paint.setStyle(Paint.Style.FILL);
            return;
        }
        float gap = Math.max(1f, pitch * 0.07f);
        float left = centerX - piece.cols * pitch * 0.5f;
        float top = centerY - piece.rows * pitch * 0.5f;
        paint.setColor(filledColor);
        for (int row = 0; row < piece.rows; row++) {
            for (int col = 0; col < piece.cols; col++) {
                if (piece.shape[row][col] != 1) continue;
                float x = left + col * pitch + gap;
                float y = top + row * pitch + gap;
                canvas.drawRoundRect(new RectF(x, y, x + pitch - gap * 2,
                        y + pitch - gap * 2), pitch * 0.15f, pitch * 0.15f, paint);
            }
        }
    }

    private int color(int resource) {
        return getResources().getColor(resource, getContext().getTheme());
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
