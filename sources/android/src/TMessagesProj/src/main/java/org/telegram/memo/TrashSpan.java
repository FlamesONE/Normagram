package org.telegram.memo;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.style.ReplacementSpan;

final class TrashSpan extends ReplacementSpan {
    private final boolean eye;
    TrashSpan() {this(false);}
    TrashSpan(boolean eye) {this.eye=eye;}
    @Override
    public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
        return (int) Math.ceil(paint.getTextSize() * 1.13f);
    }

    @Override
    public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
        float unit = paint.getTextSize() / 14f;
        int save = canvas.save();
        canvas.translate(x, y - 11 * unit);
        canvas.scale(unit, unit);
        if (eye) {
            Paint stroke=new Paint(paint);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(1.35f);
            canvas.drawOval(0,2,13,10,stroke);
            canvas.drawCircle(6.5f,6,2,paint);
            canvas.drawLine(1,0,12,12,stroke);
            canvas.restoreToCount(save);
            return;
        }
        canvas.drawRoundRect(2, 4, 10, 12, 1.4f, 1.4f, paint);
        canvas.drawRoundRect(1, 1.5f, 11, 3, .7f, .7f, paint);
        canvas.drawRoundRect(4, 0, 8, 2, .7f, .7f, paint);
        canvas.restoreToCount(save);
    }
}
