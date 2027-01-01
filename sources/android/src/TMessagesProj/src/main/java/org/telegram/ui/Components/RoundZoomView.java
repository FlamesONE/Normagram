package org.telegram.ui.Components;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.utils.recorder.normagram.ZoomScale;
import org.telegram.utils.settings.SharedSettings;

import java.text.NumberFormat;

import static org.telegram.messenger.AndroidUtilities.dp;

public final class RoundZoomView extends FrameLayout {
    public interface Listener { void change(float ratio); }
    private final Listener listener;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] saved = {1, 1};
    private final LinearLayout keys;
    private final NumberFormat format;
    private ZoomScale scale;
    private float ratio = 1, pinch;
    private int pointer = -1;
    private ValueAnimator animation;
    private String label;

    public RoundZoomView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        format = NumberFormat.getNumberInstance(LocaleController.getInstance().getCurrentLocale());
        setWillNotDraw(false);
        keys = new LinearLayout(context);
        keys.setLayoutDirection(LAYOUT_DIRECTION_LTR);
        keys.setGravity(Gravity.CENTER);
        addView(keys, LayoutHelper.createFrame(-2, 32, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, 0, 0, 3));
        setVisibility(GONE);
    }

    public void begin() {
        stop();
        scale = null;
        for (int i = 0; i < 2; i++) {
            saved[i] = SharedSettings.rememberZoom.get()
                    ? getContext().getSharedPreferences("round_zoom", 0).getFloat("ratio_" + i, 1) : 1;
        }
        setVisibility(GONE);
    }

    public void configure(ZoomScale next) {
        if (next == scale) {
            if (getVisibility() != VISIBLE) listener.change(ratio);
            return;
        }
        stop();
        scale = next;
        keys.removeAllViews();
        for (float stop : scale.stops) {
            TextView key = new TextView(getContext());
            key.setGravity(Gravity.CENTER);
            key.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 13);
            key.setTypeface(AndroidUtilities.bold());
            String text = number(stop);
            key.setText(text + "×");
            key.setContentDescription(LocaleController.getString(scale.front
                    ? R.string.NormaCropZoom : R.string.NormaZoom) + " " + text);
            key.setOnClickListener(v -> select(stop));
            keys.addView(key, dp(48), dp(32));
        }
        apply(scale.clamp(saved[next.front ? 1 : 0]));
        setVisibility(next.max > next.min ? VISIBLE : GONE);
    }

    private String number(float value) {
        format.setMaximumFractionDigits(value < 1 ? 2 : 1);
        return format.format(value);
    }

    private void apply(float value) {
        ratio = saved[scale.front ? 1 : 0] = value;
        listener.change(value);
        label = number(value) + "×";
        for (int i = 0; i < keys.getChildCount(); i++) {
            TextView key = (TextView) keys.getChildAt(i);
            boolean selected = Math.abs(value - scale.stops[i]) < .005f;
            if (selected != key.isSelected() || key.getTag() == null) {
                key.setTag(Boolean.TRUE);
                key.setSelected(selected);
                key.setTextColor(Color.WHITE);
                key.setBackground(selected ? Theme.createRoundRectDrawable(dp(16), 0x38ffffff) : null);
            }
        }
        invalidate();
    }

    // Animate presets only. A finger on the track always owns the exact position.
    private void select(float stop) {
        stop();
        if (ratio == stop) return;
        animation = ValueAnimator.ofFloat(scale.position(ratio), scale.position(stop));
        animation.setDuration(145);
        animation.addUpdateListener(a -> {
            boolean done = a.getAnimatedFraction() >= 1f;
            apply(done ? stop : scale.at((float) a.getAnimatedValue()));
            if (done) remember();
        });
        animation.start();
    }

    private void remember() {
        if (scale != null && SharedSettings.rememberZoom.get()) {
            getContext().getSharedPreferences("round_zoom", 0).edit()
                    .putFloat("ratio_" + (scale.front ? 1 : 0), ratio).apply();
        }
    }

    public void stop() {
        if (animation != null) animation.cancel();
        animation = null;
        pointer = -1;
        pinch = 0;
        remember();
    }

    public void startPinch() {
        if (scale == null) return;
        stop();
        pinch = ratio;
    }

    public void pinch(float factor) {
        if (scale != null && pinch > 0) moveTo(scale.clamp(pinch * factor));
    }

    public void finishGesture() {
        pinch = 0;
        remember();
    }

    private float panelWidth() { return Math.min(dp(312), getWidth() - dp(24)); }
    private float left() { return (getWidth() - panelWidth()) / 2f; }
    private float trackStart() { return left() + dp(66); }
    private float trackWidth() { return Math.max(1, panelWidth() - dp(88)); }

    private void moveTo(float value) {
        if (value != ratio) apply(value);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (scale == null) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (event.getY() >= keys.getTop() || event.getX() < trackStart() - dp(16)
                    || event.getX() > getWidth() - left()) return false;
            stop();
            pointer = event.getPointerId(0);
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        }
        if (pointer == -1) return false;
        int index = event.findPointerIndex(pointer);
        if (index >= 0 && action != MotionEvent.ACTION_CANCEL) {
            float position = (event.getX(index) - trackStart()) / trackWidth();
            moveTo(scale.at(Math.max(0, Math.min(1, position))));
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || index < 0
                || (action == MotionEvent.ACTION_POINTER_UP && event.getActionIndex() == index)) {
            pointer = -1;
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
            finishGesture();
        }
        return true;
    }

    @Override protected void onDraw(Canvas canvas) {
        if (scale == null) return;
        float y = dp(21);
        float start = trackStart(), end = start + trackWidth();
        float knob = start + scale.position(ratio) * trackWidth();
        paint.setColor(0xd9212328);
        canvas.drawRoundRect(left(), dp(2), left() + panelWidth(), getHeight(), dp(22), dp(22), paint);
        paint.setTypeface(AndroidUtilities.bold());
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(dp(15));
        paint.setColor(Color.WHITE);
        canvas.drawText(label, left() + dp(33), y - (paint.ascent() + paint.descent()) / 2, paint);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(dp(3));
        paint.setColor(0x55ffffff);
        canvas.drawLine(start, y, end, y, paint);
        paint.setColor(Color.WHITE);
        canvas.drawLine(start, y, knob, y, paint);
        for (float stop : scale.stops) {
            canvas.drawCircle(start + scale.position(stop) * trackWidth(), y, dp(2.5f), paint);
        }
        paint.setColor(0x35ffffff);
        canvas.drawCircle(knob, y, dp(13), paint);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(knob, y, dp(7), paint);
    }

    @Override protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }
}
