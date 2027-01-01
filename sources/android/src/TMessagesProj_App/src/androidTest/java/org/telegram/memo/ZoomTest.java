package org.telegram.memo;

import org.telegram.utils.recorder.normagram.ZoomScale;
import java.util.Arrays;

public class ZoomTest extends junit.framework.TestCase {
    private final ZoomScale rear=new ZoomScale(false,.67f,20,.67f,1,3.5f);
    public void testThreeLenses(){
        assertTrue(Arrays.equals(new float[]{.67f,1,2,3.5f},rear.stops));
        assertEquals(10f,rear.max,0);
    }
    public void testSingle(){
        ZoomScale front=new ZoomScale(true,1,10);
        assertTrue(Arrays.equals(new float[]{1,2},front.stops));
        assertEquals(4f,front.max,0);
    }
    public void testNoWide(){assertTrue(Arrays.equals(new float[]{1,2,3},new ZoomScale(false,1,8,.65f,3).stops));}
    public void testFixed(){
        var fixed=new ZoomScale(false,1,1);
        assertEquals(1,fixed.stops.length);
        assertEquals(1f,fixed.at(.5f),0);
        assertEquals(0f,fixed.position(1),0);
    }
    public void testLog(){
        for(int i=0;i<=100;i++)assertEquals(i/100f,rear.position(rear.at(i/100f)),.00001f);
        assertEquals((float)Math.sqrt(6.7),rear.at(.5f),.0001f);
    }
    public void testSnap(){
        assertEquals(2f,rear.snap(1.96f),0);
        assertEquals(1.86f,rear.snap(1.86f),0);
        assertEquals(.67f,rear.snap(.1f),0);
    }
    public void testStops(){
        assertEquals(1f,rear.stopPosition(1),.0001f);
        assertEquals(1.5f,rear.stopPosition((float)Math.sqrt(2)),.0001f);
        assertEquals(0f,rear.stopPosition(.1f),0);
        assertEquals(3f,rear.stopPosition(9),0);
        for(int i=0;i<=30;i++)assertEquals(i/10f,rear.stopPosition(rear.atStop(i/10f)),.0001f);
        assertEquals(.67f,rear.atStop(-2),0);
        assertEquals(3.5f,rear.atStop(7),0);
    }
}
