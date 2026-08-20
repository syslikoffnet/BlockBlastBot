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
        int desiredHeight = width + Math.round(dp(104));
        int height = resolveSize(desiredHeight, heightMeasureSpec);
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        float horizontalPadding = dp(14);
        float top = dp(10);
        float trayHeight = Math.max(dp(92), height * 0.25f);
        float boardHeightBudget = Math.max(dp(120), height - top - trayHeight - dp(10));
        float boardSide = Math.min(width - horizontalPadding * 2f, boardHeightBudget);
        float left = (width - boardSide) * 0.5f;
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

        float trayTop = top + boardSide + dp(10);
        float slotGap = dp(5);
        float slotWidth = width / 3f - slotGap * 2f;
        float slotBottom = Math.min(height - dp(5), trayTop + trayHeight - dp(5));
        textPaint.setTextSize(dp(8.5f));
        for (int index = 0; index < 3; index++) {
            float slotCenter = width * (index * 2f + 1f) / 6f;
            float slotLeft = slotCenter - slotWidth * 0.5f;
            float slotRight = slotCenter + slotWidth * 0.5f;
            paint.setColor(0x3218243A);
            canvas.drawRoundRect(new RectF(slotLeft, trayTop, slotRight, slotBottom),
                    dp(8), dp(8), paint);

            Piece piece = pieces == null ? null : pieces[index];
            textPaint.setColor(piece != null && piece.exists ? mutedColor : color(R.color.status_warn));
            String label = piece != null && piece.exists
                    ? "P" + (index + 1) + " · " + piece.rows + "×" + piece.cols
                    + " · " + Math.round(piece.confidence * 100f) + "%"
                    : "P" + (index + 1) + " · пусто";
            canvas.drawText(label, slotCenter, trayTop + dp(13), textPaint);

            float pieceAreaTop = trayTop + dp(19);
            float pieceAreaHeight = Math.max(dp(36), slotBottom - pieceAreaTop - dp(4));
            float fittedPitch = fittedPiecePitch(piece, pitch * 0.46f,
                    slotWidth - dp(12), pieceAreaHeight);
            drawPiece(canvas, piece, slotCenter,
                    pieceAreaTop + pieceAreaHeight * 0.5f, fittedPitch);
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

    private float fittedPiecePitch(Piece piece, float preferredPitch,
                                   float availableWidth, float availableHeight) {
        if (piece == null || !piece.exists || piece.rows <= 0 || piece.cols <= 0) {
            return Math.min(preferredPitch, Math.min(availableWidth, availableHeight) * 0.35f);
        }
        float byWidth = availableWidth / Math.max(1, piece.cols);
        float byHeight = availableHeight / Math.max(1, piece.rows);
        return Math.max(dp(5), Math.min(preferredPitch, Math.min(byWidth, byHeight)));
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
