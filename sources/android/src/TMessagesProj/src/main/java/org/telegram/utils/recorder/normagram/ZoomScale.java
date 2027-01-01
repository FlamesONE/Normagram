package org.telegram.utils.recorder.normagram;

import java.util.ArrayList;
import java.util.Collections;

public final class ZoomScale {
    public final float min, max;
    public final boolean front;
    public final float[] stops;

    public ZoomScale(boolean front, float lower, float upper, float... optics) {
        this.front=front;
        min=front || !(lower>0) ? 1 : Math.min(1,lower);
        max=Math.max(1,Math.min(front?4:10,upper));
        ArrayList<Float> values=new ArrayList<>();
        if(min<.98f)values.add(min);
        values.add(1f);
        if(max>=2)values.add(2f);
        if(!front)for(float lens:optics){
            float ratio=Math.round(lens*10)/10f;
            if(ratio<=1 || ratio>max)continue;
            boolean near=false;
            for(float v:values)if(Math.abs(Math.log(v/ratio))<.09)near=true;
            if(!near && values.size()<5)values.add(ratio);
        }
        Collections.sort(values);
        stops=new float[values.size()];
        for(int i=0;i<stops.length;i++)stops[i]=values.get(i);
    }
    public float clamp(float value){return Math.max(min,Math.min(max,value));}
    public float position(float value){return max==min?0:(float)(Math.log(clamp(value)/min)/Math.log(max/min));}
    public float at(float position){return clamp((float)(min*Math.pow(max/min,position)));}
    public float snap(float value){
        for(float stop:stops)if(Math.abs(Math.log(stop/value))<.035)return stop;
        return clamp(value);
    }
    /** Where the ratio lies among the stops: 0 is the first one, 0.5 halfway (in log scale) to the second. */
    public float stopPosition(float ratio){
        for(int i=1;i<stops.length;i++)if(ratio<stops[i])
            return Math.max(0,i-1+(float)(Math.log(ratio/stops[i-1])/Math.log(stops[i]/stops[i-1])));
        return stops.length-1;
    }
    public float atStop(float position){
        float p=Math.max(0,Math.min(stops.length-1,position));
        int i=Math.min(stops.length-1,(int)p);
        return i==stops.length-1?stops[i]:(float)(stops[i]*Math.pow(stops[i+1]/stops[i],p-i));
    }
    public int nearest(float ratio){
        int best=0;
        for(int i=1;i<stops.length;i++)if(Math.abs(Math.log(ratio/stops[i]))<Math.abs(Math.log(ratio/stops[best])))best=i;
        return best;
    }
}
