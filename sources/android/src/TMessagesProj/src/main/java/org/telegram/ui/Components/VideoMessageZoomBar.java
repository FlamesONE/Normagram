package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.TextPaint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.utils.recorder.normagram.ZoomScale;

/** The recorder's zoom: its stops in a glass capsule. A tap goes to a stop, a drag moves between them. */
public final class VideoMessageZoomBar extends View {

    public interface Listener {
        void onZoom(float ratio, boolean dragging);
    }

    static final int HEIGHT_DP = 40;
    private static final int SLOT_DP = 48, PAD_DP = 4, SHADOW_DP = 3;

    private final Listener listener;
    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int touchSlop;
    private BlurredBackgroundDrawable glass;
    private ZoomScale scale;
    private float ratio = 1f;
    private float downX;
    private boolean dragging;
    private int lastStop;

    public VideoMessageZoomBar(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        label.setTypeface(AndroidUtilities.bold());
        label.setTextAlign(Paint.Align.CENTER);
        label.setTextSize(AndroidUtilities.dp(14));
        setInk(0xFF404040);
    }

    public void setInk(int color) {
        label.setColor(color);
        thumb.setColor((color & 0x00FFFFFF) | 0x29000000);
    }

    public void setGlass(BlurredBackgroundDrawable glass) {
        this.glass = glass;
        glass.setPadding(0);
        glass.setRadius(AndroidUtilities.dp(HEIGHT_DP) / 2f);
        invalidate();
    }

    public void updateColors() {
        if (glass != null) glass.updateColors();
        invalidate();
    }

    public void setScale(ZoomScale scale) {
        this.scale = scale;
        requestLayout();
        invalidate();
    }

    public void setRatio(float ratio) {
        if (this.ratio == ratio) return;
        this.ratio = ratio;
        invalidate();
    }

    public boolean hasStops() {
        return scale != null && scale.stops.length > 1;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int stops = hasStops() ? scale.stops.length : 0;
        setMeasuredDimension(AndroidUtilities.dp(stops * SLOT_DP + 2 * (PAD_DP + SHADOW_DP)), AndroidUtilities.dp(HEIGHT_DP + 2 * SHADOW_DP));
    }

    private float stopX(float index) {
        return AndroidUtilities.dpf2(SHADOW_DP + PAD_DP + SLOT_DP * (index + 0.5f));
    }

    private float ratioAt(float x) {
        final float index = (x - stopX(0)) / AndroidUtilities.dpf2(SLOT_DP);
        return scale.atStop(index);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!hasStops()) return;
        final int inset = AndroidUtilities.dp(SHADOW_DP);
        if (glass != null) {
            glass.setBounds(inset, inset, getWidth() - inset, getHeight() - inset);
            glass.draw(canvas);
        }
        final float cy = getHeight() / 2f, baseline = cy - (label.ascent() + label.descent()) / 2f;
        final float position = scale.stopPosition(ratio);
        final float halfWidth = AndroidUtilities.dpf2(SLOT_DP) / 2f, halfHeight = AndroidUtilities.dpf2(HEIGHT_DP / 2f - PAD_DP);
        final float x = stopX(position);
        canvas.drawRoundRect(x - halfWidth, cy - halfHeight, x + halfWidth, cy + halfHeight, halfHeight, halfHeight, thumb);
        for (int i = 0; i < scale.stops.length; i++) {
            final float clear = Math.max(0f, Math.min(1f, (Math.abs(i - position) - 0.55f) / 0.35f));
            if (clear <= 0.02f) continue;
            label.setAlpha(Math.round(200 * clear));
            canvas.drawText(VideoMessageZoomDial.plain(scale.stops[i]), stopX(i), baseline, label);
        }
        label.setAlpha(255);
        canvas.drawText(VideoMessageZoomDial.format(ratio), x, baseline, label);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!hasStops() || getAlpha() < 0.5f) return false;
                downX = event.getX();
                dragging = false;
                lastStop = scale.nearest(ratio);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging && Math.abs(event.getX() - downX) > touchSlop) dragging = true;
                if (dragging) {
                    final float next = ratioAt(event.getX());
                    tick(next);
                    listener.onZoom(next, true);
                }
                return true;
            case MotionEvent.ACTION_UP:
                final float picked = ratioAt(event.getX());
                final float target = dragging ? scale.snap(picked) : scale.stops[scale.nearest(picked)];
                tick(target);
                dragging = false;
                listener.onZoom(target, false);
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                return true;
        }
        return false;
    }

    private void tick(float next) {
        final int stop = scale.nearest(next);
        if (stop == lastStop) return;
        lastStop = stop;
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
    }

    @Override
    public CharSequence getContentDescription() {
        return LocaleController.getString(R.string.NormaRoundZoom) + " " + VideoMessageZoomDial.format(ratio);
    }
}
