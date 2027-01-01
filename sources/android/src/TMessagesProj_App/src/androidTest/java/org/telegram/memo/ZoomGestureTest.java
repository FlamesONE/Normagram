package org.telegram.memo;

import android.test.InstrumentationTestCase;
import android.view.MotionEvent;
import android.view.View;
import org.telegram.ui.Components.RoundZoomView;
import org.telegram.utils.recorder.normagram.ZoomScale;
import static org.telegram.messenger.AndroidUtilities.dp;

public class ZoomGestureTest extends InstrumentationTestCase {
    private boolean touch(RoundZoomView view,int action,int x,int y){
        MotionEvent event=MotionEvent.obtain(0,0,action,dp(x),dp(y),0);
        try{return view.dispatchTouchEvent(event);}finally{event.recycle();}
    }

    public void testWheelBoundsAndPinch() throws Throwable {
        float[] ratio={0};
        var scale=new ZoomScale(false,.67f,20,3.5f);
        runTestOnUiThread(()->{
            var view=new RoundZoomView(getInstrumentation().getTargetContext(),v->ratio[0]=v);
            view.configure(scale);
            view.measure(View.MeasureSpec.makeMeasureSpec(dp(360),View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(dp(74),View.MeasureSpec.EXACTLY));
            view.layout(0,0,dp(360),dp(74));
            assertFalse(touch(view,MotionEvent.ACTION_DOWN,12,59));
            assertFalse(touch(view,MotionEvent.ACTION_DOWN,342,63));
            assertFalse(touch(view,MotionEvent.ACTION_DOWN,44,20));
            // At 360dp the track spans x=90..314. No waiting for animation frames.
            assertTrue(touch(view,MotionEvent.ACTION_DOWN,202,20));
            assertEquals(scale.at(.5f),ratio[0],.02f);
            touch(view,MotionEvent.ACTION_MOVE,314,20);
            assertEquals(scale.max,ratio[0],.06f);
            touch(view,MotionEvent.ACTION_MOVE,82,55);
            assertEquals(scale.min,ratio[0],.001f);
            touch(view,MotionEvent.ACTION_UP,202,20);
            assertEquals(scale.at(.5f),ratio[0],.02f);
            view.startPinch();
            view.pinch(2/ratio[0]);
            view.finishGesture();
            assertEquals(2f,ratio[0],.001f);
            view.configure(new ZoomScale(true,1,10));
            assertEquals(1f,ratio[0],.001f);
            view.configure(scale);
            assertEquals(2f,ratio[0],.001f);
            view.stop();
        });
    }

    public void testZoomPanelHasClearEdges() throws Throwable {
        runTestOnUiThread(() -> {
            var view = new RoundZoomView(getInstrumentation().getTargetContext(), v -> {});
            view.configure(new ZoomScale(false, .67f, 10, 3.5f));
            view.startPinch();
            for (int width : new int[]{280, 320, 412}) {
                int w = dp(width), h = dp(74);
                view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
                view.layout(0, 0, w, h);
                var bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
                view.draw(new android.graphics.Canvas(bitmap));
                int y = h - dp(24);
                assertEquals(0, bitmap.getPixel(dp(8), y));
                assertEquals(0, bitmap.getPixel(w - dp(8), y));
                assertEquals(0, bitmap.getPixel(w / 2, 0));
                assertTrue(bitmap.getPixel(w / 2, y) != 0);
                bitmap.recycle();
            }
            view.stop();
        });
    }

    public void testReleaseCannotLeaveZoomDrifting() throws Throwable {
        float[] value = {0};
        runTestOnUiThread(() -> {
            var view = new RoundZoomView(getInstrumentation().getTargetContext(), v -> value[0] = v);
            view.configure(new ZoomScale(true, 1, 4));
            view.startPinch();
            view.pinch(3.5f);
            view.pinch(1.2f);
            view.finishGesture();
            assertEquals(1.2f, value[0], .001f);
        });
        android.os.SystemClock.sleep(200);
        runTestOnUiThread(() -> assertEquals(1.2f, value[0], .001f));
    }
}
