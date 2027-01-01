package org.telegram.utils.recorder.normagram;

import android.hardware.camera2.*;
import android.os.Build;
import org.json.*;

final class ZoomTrace {
    private final JSONArray frames=new JSONArray();
    private long previous,maxGap;
    private static Object value(Object v){return v==null?JSONObject.NULL:v;}
    synchronized void frame(CaptureRequest request,TotalCaptureResult result,String id){
        Long t=result.get(CaptureResult.SENSOR_TIMESTAMP);
        if(t==null || t<=previous)return;
        if(previous!=0)maxGap=Math.max(maxGap,t-previous);
        previous=t;
        try{
            JSONObject row=new JSONObject().put("timestamp_ns",t).put("active_physical_id",value(id));
            if(Build.VERSION.SDK_INT>=30)row.put("requested_zoom_ratio",value(request.get(CaptureRequest.CONTROL_ZOOM_RATIO)))
                    .put("actual_zoom_ratio",value(result.get(CaptureResult.CONTROL_ZOOM_RATIO)));
            frames.put(row);
        }catch(JSONException ignored){}
    }
    synchronized JSONObject report(){
        try{return new JSONObject().put("frames",frames).put("max_gap_ms",maxGap/1e6);}
        catch(JSONException e){throw new IllegalStateException(e);}
    }
}
