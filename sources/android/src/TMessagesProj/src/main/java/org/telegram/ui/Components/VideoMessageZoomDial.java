package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.utils.roundvideo.RoundVideoShapes;

import java.util.ArrayList;
import java.util.Locale;

/**
 * The zoom dial, drawn on the circle while zooming by a drag, a pinch or the held record button: a scale of ticks along
 * the bottom edge, longer on whole doublings, a yellow triangle in the middle with the exact value over it. A tick of
 * haptics on every mark and a firmer one on a doubling.
 */
public class VideoMessageZoomDial extends View {

    public interface Listener {
        void onZoom(float ratio);
    }

    private static final int YELLOW = 0xFFFFDB52;

    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final boolean VIGNETTE = false;
    private static final float OCTAVE_DP = 30f; // drag per doubling (1→10× in ~100 dp), the scale's ticks the same
    private final Paint vignette = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path tri = new Path();
    private final ArrayList<Float> lenses = new ArrayList<>();
    private Listener listener;
    private float minRatio = 1f, maxRatio = 1f;
    private float ratio = 1f;          // shown value
    private float shownK, dialK;
    private boolean shown, dialing;
    private long lastMs, lastTouchMs;
    private float downX, downY, downRatio, lastTickLog = Float.NaN;
    private boolean down, moved;
    private final Runnable hide = () -> setShown(false);
    // one runnable, cancelled by the next gesture: a previous lift's late reset would drop the scale mid-drag,
    // leaving only the number
    private final Runnable endDialing = () -> {
        dialing = false;
        invalidate();
    };

    public VideoMessageZoomDial(Context context) {
        super(context);
        label.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        label.setTextAlign(Paint.Align.CENTER);
        tick.setStrokeCap(Paint.Cap.ROUND);
        disc.setColor(0x6B000000);
    }

    private float[] shape;
    private final Path vignetteClip = new Path();

    /** The recorder's shape (RoundVideoShapes radii, null: the circle): the row, the ticks and their
     *  labels keep the same distance from its edge, each still upright along its ray. */
    public void setShape(float[] radii) {
        shape = radii;
        invalidate();
    }

    /** The edge within {@code halfWidthPx} either side of the ray (so a disc or a label stays inside a narrow tip). */
    private float edgeK(float ang, float halfWidthPx, float radiusPx) {
        if (shape == null) return 1f;
        final float da = halfWidthPx / Math.max(1f, radiusPx);
        return Math.min(edgeK(ang), Math.min(edgeK(ang - da), edgeK(ang + da)));
    }

    private float edgeK(float ang) {
        final float[] r = shape;
        if (r == null) return 1f;
        final int n = r.length;
        float f = (float) ((((ang / (2 * Math.PI)) % 1.0) + 1.0) % 1.0) * n;
        final int i0 = (int) f % n, i1 = (i0 + 1) % n;
        f -= (int) f;
        return r[i0] + (r[i1] - r[i0]) * f;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setScale(org.telegram.utils.recorder.normagram.ZoomScale scale) {
        minRatio = scale.min;
        maxRatio = scale.max;
        lenses.clear();
        for (float l : scale.stops) lenses.add(l);
        invalidate();
    }

    public void setRatio(float r) {
        ratio = r;
        invalidate();
    }

    /** Driven from outside (the held record button): shown and dialing at that ratio. */
    public void holdDial(float r) {
        removeCallbacks(endDialing);
        ratio = r;
        if (!shown) setShown(true);
        dialing = true;
        removeCallbacks(hide);
        invalidate();
    }

    public void endHoldDial() {
        if (!dialing) return;
        dialing = false;
        removeCallbacks(hide);
        postDelayed(hide, 2000);
        invalidate();
    }

    public boolean isDragging() {
        return down && moved;
    }

    public boolean isShown2() {
        return shown;
    }

    public void setShown(boolean show) {
        if (shown == show) return;
        shown = show;
        if (!show) dialing = false;
        removeCallbacks(hide);
        if (show) postDelayed(hide, 5000);
        lastMs = 0;
        invalidate();
    }

    private static float log2(float x) {
        return (float) (Math.log(x) / Math.log(2));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final long now = SystemClock.uptimeMillis();
        final float dt = lastMs == 0 ? 1f / 60f : Math.min(0.033f, (now - lastMs) / 1000f);
        lastMs = now;
        final float targetShown = shown ? 1f : 0f, targetDial = dialing ? 1f : 0f;
        shownK += (targetShown - shownK) * Math.min(1f, dt * 14f);
        dialK += (targetDial - dialK) * Math.min(1f, dt * 16f);
        boolean moving = Math.abs(shownK - targetShown) > 0.004f || Math.abs(dialK - targetDial) > 0.004f;
        if (!moving) {
            shownK = targetShown;
            dialK = targetDial;
        }
        if (shownK <= 0.004f || maxRatio <= minRatio * 1.01f) {
            if (moving) invalidate();
            return;
        }
        final float w = getWidth(), h = getHeight(), R = Math.min(w, h) / 2f, cx = w / 2f, cy = h / 2f;
        final float d = AndroidUtilities.dp(1);
        // the soft vignette along the bottom while dialing (off: the scale alone, with its own fade)
        if (VIGNETTE && dialK > 0.01f) {
            vignette.setShader(new RadialGradient(cx, cy, R, new int[]{0x00000000, 0x00000000, (int) (0x70 * dialK) << 24},
                    new float[]{0f, 0.72f, 1f}, Shader.TileMode.CLAMP));
            if (shape != null) {
                RoundVideoShapes.outline(vignetteClip, shape, cx, cy, R);
                canvas.save();
                canvas.clipPath(vignetteClip);
                canvas.drawCircle(cx, cy, R, vignette);
                canvas.restore();
            } else {
                canvas.drawCircle(cx, cy, R, vignette);
            }
        }
        final float logR = log2(ratio);
        // the dial: ticks along the bottom edge (5 dp in), a tenth of a doubling apart, 46 dp per doubling
        if (dialK > 0.01f) {
            final float tickR = R - 5 * d;
            final float a = dialK * shownK;
            final float maxLog = log2(maxRatio);
            for (int k = Math.round(log2(minRatio) * 10); k <= Math.round(maxLog * 10); k++) {
                final float lg = k / 10f;
                final float offset = (lg - logR) * OCTAVE_DP * d;
                final float ang = (float) (Math.PI / 2 - offset / tickR);
                final float fade = Math.max(0f, 1f - Math.abs(offset) / (tickR * 1.1f));
                if (fade <= 0) continue;
                final boolean lens = k % 10 == 0;
                final float len = (lens ? 12 : 7) * d * fade;
                tick.setStrokeWidth((lens ? 1.6f : 1.1f) * d);
                tick.setColor(0xFFFFFFFF);
                tick.setAlpha((int) ((lens ? 255 : 170) * a * fade));
                final float c = (float) Math.cos(ang), sn = (float) Math.sin(ang);
                final float tr = edgeK(ang) * R - 5 * d;
                canvas.drawLine(cx + c * tr, cy + sn * tr, cx + c * (tr - len), cy + sn * (tr - len), tick);
                if (lens && Math.abs(offset) > 30 * d) {
                    label.setTextSize(11 * d);
                    label.setColor(0xFFFFFFFF);
                    label.setAlpha((int) (220 * a * fade));
                    final float lr = edgeK(ang, 8 * d, tickR) * R - 5 * d - 24 * d;
                    canvas.drawText(plain((float) Math.pow(2, lg)), cx + c * lr, cy + sn * lr + 4 * d, label); // only the multiple
                }
            }
            // the middle: a yellow triangle pointing in, the value over it
            tri.rewind();
            final float ty = cy + edgeK((float) (Math.PI / 2), 12 * d, tickR) * R - 5 * d;
            tri.moveTo(cx - 5 * d, ty + 2 * d);
            tri.lineTo(cx + 5 * d, ty + 2 * d);
            tri.lineTo(cx, ty - 5 * d);
            tri.close();
            tick.setStyle(Paint.Style.FILL);
            tick.setColor(YELLOW);
            tick.setAlpha((int) (255 * a));
            canvas.drawPath(tri, tick);
            tick.setStyle(Paint.Style.STROKE);
            label.setTextSize(14 * d);
            label.setColor(YELLOW);
            label.setAlpha((int) (255 * a));
            canvas.drawText(format(ratio), cx, ty - 22 * d, label);
        }
        if (moving) invalidate();
    }

    static String plain(float r) {
        return Math.abs(r - Math.round(r)) < 0.05f ? String.valueOf(Math.round(r)) : String.format(Locale.US, "%.1f", r);
    }

    static String format(float r) {
        if (Math.abs(r - Math.round(r)) < 0.05f) return String.format(Locale.US, "%d×", Math.round(r));
        return String.format(Locale.US, "%.1f×", r);
    }

    /** The circle's touches while the dial is on (the camera view routes single-finger touches here first). */
    public boolean handleTouch(MotionEvent e) {
        if (maxRatio <= minRatio * 1.01f) return false;
        final float d = AndroidUtilities.dp(1);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                removeCallbacks(endDialing);
                down = true;
                moved = false;
                downX = e.getX();
                downY = e.getY();
                downRatio = ratio;
                lastTouchMs = SystemClock.uptimeMillis();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!down) return false;
                if (!moved && Math.abs(e.getX() - downX) > 10 * d) {
                    moved = true;
                    if (!shown) setShown(true);
                    dialing = true;
                    invalidate();
                }
                if (moved) {
                    // left: closer (the scale goes with the finger)
                    final float lg = log2(downRatio) - (e.getX() - downX) / (OCTAVE_DP * d);
                    final float r = (float) Math.pow(2, Math.max(log2(minRatio), Math.min(log2(maxRatio), lg)));
                    final float tickLog = (float) Math.floor(log2(r) * 10);
                    if (tickLog != lastTickLog) {
                        lastTickLog = tickLog;
                        try {
                            performHapticFeedback(tickLog % 10 == 0 ? HapticFeedbackConstants.KEYBOARD_TAP : HapticFeedbackConstants.CLOCK_TICK);
                        } catch (Exception ignore) {
                        }
                    }
                    ratio = r;
                    if (listener != null) listener.onZoom(r);
                    removeCallbacks(hide);
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!down) return false;
                down = false;
                if (moved) {
                    // within 5 % of a lens: it snaps there
                    for (float l : lenses) {
                        if (Math.abs(log2(l) - log2(ratio)) < 0.05f * 1.5f) {
                            ratio = l;
                            if (listener != null) listener.onZoom(l);
                            break;
                        }
                    }
                    removeCallbacks(endDialing);
                    postDelayed(endDialing, 1000);
                    postDelayed(hide, 5000);
                }
                return true;
        }
        return false;
    }
}
