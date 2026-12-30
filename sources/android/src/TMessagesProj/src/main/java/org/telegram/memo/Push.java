package org.telegram.memo;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessaging;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.PushListenerController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.LaunchActivity;

import static org.telegram.messenger.LocaleController.getString;

public final class Push {
    private static final String WORKS = "push_works", CHANNEL = "norma_connection";
    private static final int NOTICE = 85020;

    private Push() {}

    public static boolean configured() {
        return !FirebaseApp.getApps(ApplicationLoader.applicationContext).isEmpty();
    }

    // Telegram accepts a token even when it cannot deliver to it, so only a push that arrived proves the route.
    static boolean works() {return configured() && ChatLock.local().getBoolean(WORKS, false);}

    public static boolean own(boolean standard) {return standard || !works();}

    public static void request() {
        if (!configured()) {
            register(null);
            return;
        }
        FirebaseMessaging.getInstance().getToken().addOnCompleteListener(task -> {
            if (task.isSuccessful()) {
                register(task.getResult());
                return;
            }
            FileLog.e(task.getException());
            SharedConfig.pushStringStatus = "__FIREBASE_FAILED__";
            route(false);
            register(null);
        });
    }

    private static void register(String token) {
        PushListenerController.sendRegistrationToServer(PushListenerController.PUSH_TYPE_FIREBASE, token);
    }

    public static void arrived() {route(true);}

    private static void route(boolean works) {
        if (ChatLock.local().getBoolean(WORKS, false) == works) return;
        ChatLock.local().edit().putBoolean(WORKS, works).apply();
        AndroidUtilities.runOnUIThread(() -> {
            ApplicationLoader.startPushService();
            for (int slot = 0; slot < UserConfig.MAX_ACCOUNT_COUNT; slot++) {
                if (!UserConfig.getInstance(slot).isClientActivated()) continue;
                var connections = ConnectionsManager.getInstance(slot);
                connections.setPushConnectionEnabled(connections.isPushConnectionEnabled());
            }
        });
    }

    public static void channelSettings(android.app.Activity activity) {
        Intent intent = new Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, activity.getPackageName())
                .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, CHANNEL);
        try {
            activity.startActivity(intent);
        } catch (android.content.ActivityNotFoundException ignored) {
            activity.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + activity.getPackageName())));
        }
    }

    public static void hold(Service service) {
        var manager = service.getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26) {
            var channel = new NotificationChannel(CHANNEL, getString(R.string.NormaDelivery), NotificationManager.IMPORTANCE_MIN);
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
        }
        Notification notice = new NotificationCompat.Builder(service, CHANNEL)
                .setSmallIcon(Look.badge())
                .setContentTitle(getString(R.string.NormaConnection))
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(PendingIntent.getActivity(service, NOTICE, new Intent(service, LaunchActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .build();
        try {
            ServiceCompat.startForeground(service, NOTICE, notice, Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING : 0);
        } catch (RuntimeException e) {
            FileLog.e(e);
        }
    }
}
