package org.telegram.memo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.LinearLayout;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.SeekBarView;

import java.util.function.IntFunction;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

final class LookSlider extends FrameLayout {
    interface Change {
        void set(int value, boolean done);
    }

    private final LinearLayout header;
    private final SeekBarView bar;
    private final TextView number;
    private final Paint tick = new Paint();
    private final int low, high, standard;
    private final IntFunction<String> format;
    private int value;

    LookSlider(Context context, int icon, String title, int low, int high, int standard, int value, IntFunction<String> format, Change change) {
        super(context);
        this.low = low;
        this.high = high;
        this.standard = standard;
        this.value = value;
        this.format = format;
        setWillNotDraw(false);
        tick.setColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon));
        header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setLayoutDirection(org.telegram.messenger.LocaleController.isRTL ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
        header.setPaddingRelative(dp(16), dp(10), dp(17), 0);
        var image = RowIcons.image(context);
        image.setImageResource(icon);
        header.addView(image, dp(24), dp(24));
        var label = text(context, title, Theme.key_windowBackgroundWhiteBlackText);
        label.setPaddingRelative(dp(18), 0, dp(8), 0);
        header.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        number = text(context, "", Theme.key_windowBackgroundWhiteValueText);
        number.setMaxWidth(dp(132));
        number.setGravity(Gravity.END);
        header.addView(number, -2, -2);
        addView(header, -1, -2);
        bar = new SeekBarView(context);
        bar.setReportChanges(true);
        bar.setDelegate(new SeekBarView.SeekBarViewDelegate() {
            @Override public void onSeekBarDrag(boolean stop, float progress) {
                int next = low + Math.round((high - low) * progress);
                if (Math.abs(next - standard) * 40 <= high - low) next = standard;
                if (next != LookSlider.this.value) {
                    LookSlider.this.value = next;
                    if (next == standard) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    label();
                    change.set(next, false);
                }
                if (stop) {
                    bar.setProgress(position(next));
                    change.set(next, true);
                }
            }

            @Override public CharSequence getContentDescription() {
                return title + ", " + format.apply(LookSlider.this.value);
            }

            @Override public int getStepsCount() {
                return Math.min(20, high - low);
            }
        });
        bar.setProgress(position(value));
        addView(bar, LayoutHelper.createFrame(-1, 38, Gravity.TOP, 6, 38, 6, 0));
        label();
    }

    private TextView text(Context context, String value, int color) {
        var view = new TextView(context);
        view.setText(value);
        view.setTextSize(16);
        view.setTextColor(Theme.getColor(color));
        return view;
    }

    private float position(int value) {
        return (float) (value - low) / (high - low);
    }

    private void label() {
        number.setText(value == standard ? getString(R.string.NormaStandard) + " · " + format.apply(value) : format.apply(value));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float x = bar.getLeft() + dp(16) + (bar.getWidth() - dp(32)) * position(standard);
        canvas.drawRect(x - dp(1), bar.getTop() + dp(4), x + dp(1), bar.getTop() + dp(10), tick);
    }

    @Override protected void onMeasure(int width, int height) {
        header.measure(width, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        var params = (LayoutParams) bar.getLayoutParams();
        params.topMargin = header.getMeasuredHeight() + dp(4);
        super.onMeasure(width, MeasureSpec.makeMeasureSpec(params.topMargin + dp(46), MeasureSpec.EXACTLY));
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        bar.getSeekBarAccessibilityDelegate().onInitializeAccessibilityNodeInfoInternal(this, info);
    }

    @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
        return super.performAccessibilityAction(action, arguments) || bar.getSeekBarAccessibilityDelegate().performAccessibilityActionInternal(this, action, arguments);
    }
}
