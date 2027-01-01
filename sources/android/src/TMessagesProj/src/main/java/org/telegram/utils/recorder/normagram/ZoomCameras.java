package org.telegram.utils.recorder.normagram;

import android.hardware.camera2.*;
import android.os.Build;
import java.util.*;

final class ZoomCameras {
    final ZoomScale scale;
    final String wideId;
    private float tele = Float.POSITIVE_INFINITY;

    float cameraRatio(float target) {
        if (target < 1f) return target;
        return target >= tele ? tele : 1f;
    }
    static float focal(CameraCharacteristics c){
        float[] f=c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        var s=c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        return f==null || f.length==0 || s==null || s.getWidth()<=0?0:f[0]/s.getWidth();
    }
    static float min(CameraCharacteristics c){
        var range=Build.VERSION.SDK_INT>=30?c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE):null;
        return range==null?1:range.getLower();
    }
    ZoomCameras(CameraManager manager,CameraCharacteristics c,boolean front,float max){
        float lower=min(c),main=focal(c);
        ArrayList<Float> lenses=new ArrayList<>();
        String wide=null;
        if(!front && main>0)try{
            Set<String> ids=Build.VERSION.SDK_INT>=28?c.getPhysicalCameraIds():Collections.emptySet();
            for(String id:ids){
                try{lenses.add(focal(manager.getCameraCharacteristics(id))/main);}
                catch(CameraAccessException|RuntimeException ignored){}
            }
            if(ids.isEmpty() && lower>=1)for(String id:manager.getCameraIdList()){
                var other=manager.getCameraCharacteristics(id);
                if(!Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK).equals(other.get(CameraCharacteristics.LENS_FACING)))continue;
                float value=focal(other)/main;
                var map=other.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                Float digital=other.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
                if(value>.2f && value<.9f && value<lower && map!=null && map.isOutputSupportedFor(android.graphics.SurfaceTexture.class) && digital!=null && digital*value>=.98f){
                    wide=id;lower=value;
                }
            }
        }catch(CameraAccessException|RuntimeException ignored){}
        wideId=wide;
        Collections.sort(lenses);
        if (Build.VERSION.SDK_INT >= 30 && c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) != null) {
            for (float lens : lenses) {
                if (lens > 1.2f && lens <= max) {
                    tele = Math.round(lens * 10f) / 10f;
                    break;
                }
            }
        }
        float[] values=new float[lenses.size()];
        for(int i=0;i<values.length;i++)values[i]=lenses.get(i);
        scale=new ZoomScale(front,lower,max,values);
    }
}
