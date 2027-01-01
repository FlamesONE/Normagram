package org.telegram.memo;

import android.content.Intent;
import android.os.SystemClock;
import android.test.InstrumentationTestCase;

import org.telegram.messenger.BuildVars;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.tlgen.TLGen_UserStatus_userStatusEmpty;
import org.telegram.tlgen.TLGen_User_user;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.utils.recorder.normagram.RoundVideoSession;
import org.telegram.utils.recorder.normagram.ZoomScale;

/** Opens an offline chat in a throwaway package and keeps it on screen. */
public class RoundStand extends InstrumentationTestCase {
    private static TLGen_User_user user(long id, String name) {
        var user = new TLGen_User_user();
        user.id = id;
        user.first_name = name;
        user.access_hash = 1;
        user.status = new TLGen_UserStatus_userStatusEmpty();
        return user;
    }

    public void testStand() throws Throwable {
        open("Blue");
    }

    public void testStandDark() throws Throwable {
        open("Night");
    }

    private static Object field(Object target, String name) throws Exception {
        for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
            try {
                var f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(name);
    }

    /** The emulated camera has no zoom range: a phone's one instead. */
    private static void phoneZoom() throws Exception {
        var fragment = Class.forName("org.telegram.ui.LaunchActivity").getMethod("getLastFragment").invoke(null);
        if (fragment == null) return;
        var camera = field(fragment, "instantCameraView");
        if (camera == null) return;
        var session = field(camera, "session");
        if (session == null || field(camera, "capabilities") == null) return;
        var lenses = field(field(session, "cameraController"), "lenses");
        if (lenses == null || ((ZoomScale) field(lenses, "scale")).stops.length > 1) return;
        boolean front = ((ZoomScale) field(lenses, "scale")).front;
        var scale = lenses.getClass().getDeclaredField("scale");
        scale.setAccessible(true);
        scale.set(lenses, front ? new ZoomScale(true, 1, 10) : new ZoomScale(false, .6f, 10, 3f));
        ((RoundVideoSession.Listener) field(camera, "sessionListener"))
                .onCameraCapabilitiesChanged((RoundVideoSession.CameraCapabilities) field(camera, "capabilities"));
    }

    private void open(String theme) throws Throwable {
        var context = getInstrumentation().getTargetContext();
        assertEquals("app.normagram.qa", context.getPackageName());
        runTestOnUiThread(() -> {
            BuildVars.APP_ID = 1;
            BuildVars.APP_HASH = "00000000000000000000000000000000";
            UserConfig.getInstance(0).setCurrentUser(user(1001, "Антон"));
            MessagesController.getInstance(0).putUser(user(1002, "Марина Соколова"), false);
        });
        context.startActivity(new Intent("com.tmessages.openchat1").setClassName(context, "org.telegram.ui.LaunchActivity")
                .putExtra("userId", 1002L).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        SystemClock.sleep(2500);
        runTestOnUiThread(() -> Theme.applyTheme(Theme.getTheme(theme)));
        for (int i = 0; i < 7_000; i++) {
            SystemClock.sleep(200);
            runTestOnUiThread(() -> {
                try {
                    phoneZoom();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        }
    }
}
