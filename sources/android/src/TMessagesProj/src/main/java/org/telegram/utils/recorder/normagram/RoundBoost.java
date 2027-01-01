package org.telegram.utils.recorder.normagram;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.TotalCaptureResult;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Size;
import android.view.Surface;
import com.google.android.gms.cameralowlight.*;
import com.google.android.gms.common.GoogleApiAvailability;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.tasks.Tasks;
import org.json.JSONObject;
import org.telegram.memo.MemoPrefs;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DispatchQueue;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class RoundBoost {
    private static final DispatchQueue checks=new DispatchQueue("roundLightSupport");
    private static volatile Set<String> cameras=Collections.emptySet();
    private static volatile Set<Integer> lenses=Collections.emptySet();
    private static volatile boolean supported,installed;
    private static volatile String state="unchecked";
    private static long checked;
    public static boolean available() {return RoundCameraProfile.defaultWide() || supported && !cameras.isEmpty();}
    public static boolean ready(String id) {return supported && installed && cameras.contains(id);}
    static boolean auto(RoundVideoSession.CameraFacing facing) {
        int lens=facing==RoundVideoSession.CameraFacing.FRONT?CameraCharacteristics.LENS_FACING_FRONT:CameraCharacteristics.LENS_FACING_BACK;
        return Build.VERSION.SDK_INT>=30 && MemoPrefs.lowLight() && installed && lenses.contains(lens) && RoundLight.dark();
    }
    public static void check(Context context,boolean install,Consumer<Boolean> done) {
        if (Build.VERSION.SDK_INT<30) {state="requires_android_11";done.accept(available());return;}
        var app=context.getApplicationContext();
        checks.postRunnable(()->{
            if ((!install || installed) && checked!=0 && SystemClock.elapsedRealtime()-checked<60000) {
                AndroidUtilities.runOnUIThread(()->done.accept(available()));
                return;
            }
            try {
                inspect(app,install);
            } catch (Exception | LinkageError ignored) {
                state="unavailable";
                installed=supported=false;
            }
            checked=SystemClock.elapsedRealtime();
            AndroidUtilities.runOnUIThread(()->done.accept(available()));
        });
    }

    private static void inspect(Context app,boolean install) throws Exception {
        if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app)!=0) {
            state="no_play_services";supported=installed=false;return;
        }
        var client=LowLightBoost.getClient(app);
        supported=Tasks.await(client.isDeviceSupported(),4,TimeUnit.SECONDS);
        if (!supported) {state="unsupported_device";installed=false;return;}
        installed=Tasks.await(client.isModuleInstalled(),4,TimeUnit.SECONDS);
        var manager=app.getSystemService(CameraManager.class);
        Set<String> ids=new HashSet<>();
        Set<Integer> directions=new HashSet<>();
        for (String id:manager.getCameraIdList()) {
            var camera=manager.getCameraCharacteristics(id);
            var lens=camera.get(CameraCharacteristics.LENS_FACING);
            if (lens==null || lens==CameraCharacteristics.LENS_FACING_EXTERNAL) continue;
            try {
                if (Tasks.await(client.isCameraSupported(id),3,TimeUnit.SECONDS)) {
                    ids.add(id);
                    directions.add(lens);
                }
            } catch (Exception unavailable) {
                // Some versions cannot answer the camera query until the module is installed.
                if (!installed) ids.add(id);
            }
        }
        cameras=Collections.unmodifiableSet(ids);
        lenses=Collections.unmodifiableSet(directions);
        state=ids.isEmpty()?"unsupported_camera":installed?"installed":"not_installed";
        if (!installed && install && !ids.isEmpty() && MemoPrefs.lowLight()) {
            state="installing";
            boolean ok=Tasks.await(client.installModule(),120,TimeUnit.SECONDS);
            if (ok) inspect(app,false); else state="install_failed";
        }
    }

    static JSONObject status(String id) throws org.json.JSONException {
        return new JSONObject().put("device_supported",supported).put("module",state)
                .put("camera_supported",installed?cameras.contains(id):JSONObject.NULL).put("strength",JSONObject.NULL);
    }

    private LowLightBoostSession session;
    private final Handler handler;
    private final RoundEncoding encoding;
    private Runnable resume;
    private final Runnable disconnected;
    private volatile boolean closed;
    Surface input;
    RoundBoost(Handler handler,RoundEncoding encoding,Runnable disconnected) {
        this.handler=handler;
        this.encoding=encoding;
        this.disconnected=disconnected;
    }

    void connect(Context context,String id,Surface output,Size size,Runnable resume) {
        this.resume=resume;
        try {
            var options=new LowLightBoostOptions(output,id,size.getWidth(),size.getHeight(),true);
            var client=LowLightBoost.getClient(context);
            client.createSession(options,new LowLightBoostCallback(){
                public void onSessionDisconnected(Status status) {handler.post(()->fail("module_disconnected"));}
                public void onSessionDestroyed() {handler.post(()->fail("module_destroyed"));}
            }).addOnCompleteListener(task->{
                var result=task.isSuccessful()?task.getResult():null;
                if (closed || !handler.post(()->connected(result))) release(result);
            });
            handler.postDelayed(()->{if (this.resume!=null) fail("session_timeout");},700);
        } catch (RuntimeException | LinkageError e) {fail("session_unavailable");}
    }

    private void connected(LowLightBoostSession result) {
        if (closed || resume==null) {release(result);return;}
        session=result;
        try {
            input=result==null?null:result.getCameraSurface();
            if (input==null || !input.isValid()) {fail("invalid_surface");return;}
            encoding.boostActive=true;
            Runnable start=resume;
            resume=null;
            start.run();
        } catch (RuntimeException e) {fail("session_error");}
    }

    void frame(TotalCaptureResult result) {
        if (session==null || closed) return;
        try {session.processCaptureResult(result);}
        catch (RuntimeException e) {fail("capture_error");}
    }

    private void fail(String reason) {
        if (closed) return;
        encoding.boostFailure=reason;
        var start=resume;
        if (start==null) disconnected.run();
        close();
        if (start!=null) start.run();
    }

    private static void release(LowLightBoostSession session) {
        try {if (session!=null) session.release();} catch (RuntimeException ignored) {}
    }

    void close() {
        closed=true;
        encoding.boostActive=false;
        resume=null;
        release(session);
        session=null;
        input=null;
    }
}
