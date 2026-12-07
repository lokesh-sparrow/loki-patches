/*
 * Copyright (C) 2026 Lokesh Sparrow
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package app.loki.extension;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * Keeps the recorder alive while a call is on. The notification is also the only place the user can see that the
 * app is recording. Android 14 only lets a microphone foreground service start while the app is in the foreground;
 * when the system refuses, {@link CallRecorder} still records from the process the call screen keeps alive.
 */
@SuppressLint({"MissingPermission", "ForegroundServicePermission", "NotificationPermission"})
public final class CallRecorderService extends Service {
    static final String ACTION_START = "app.loki.extension.action.RECORD_START";
    static final String ACTION_STOP = "app.loki.extension.action.RECORD_STOP";

    private static final String CHANNEL = "loki_call_recording";
    private static final int NOTIFICATION = 7401;

    private boolean foreground;

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                NotificationManager manager = getSystemService(NotificationManager.class);
                if (manager != null && manager.getNotificationChannel(CHANNEL) == null) {
                    NotificationChannel channel = new NotificationChannel(
                            CHANNEL, "Call recording", NotificationManager.IMPORTANCE_LOW);
                    channel.setDescription("Shown while Loki Patches records a call");
                    channel.setShowBadge(false);
                    manager.createNotificationChannel(channel);
                }
            } catch (Throwable error) {
                LokiLog.note("call recording: could not create the notification channel: " + error);
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            startForeground(NOTIFICATION, notification());
            foreground = true;
        } catch (Throwable error) {
            // Android 12+ can refuse a foreground service started from the background, and Android 14 refuses a
            // microphone one. Record from the process instead and close the service before its five-second limit.
            LokiLog.note("call recording: could not show the notification: " + error);
            CallRecorder.begin(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        CallRecorder.begin(this);
        return START_NOT_STICKY;
    }

    private Notification notification() {
        Intent open = new Intent(this, CallRecordingsActivity.class);
        int flags = Build.VERSION.SDK_INT >= 23
                ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent content = PendingIntent.getActivity(this, 0, open, flags);
        Intent stopIntent = new Intent(this, CallRecorderService.class).setAction(ACTION_STOP);
        PendingIntent stop = PendingIntent.getService(this, 1, stopIntent, flags);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop);
        return builder
                .setSmallIcon(android.R.drawable.ic_menu_call)
                .setContentTitle("Recording call")
                .setContentText("Loki Patches is recording this call")
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(content)
                .build();
    }

    @Override
    public void onDestroy() {
        // Only a foreground service owns the recording. A refused one handed it to the process on purpose.
        if (foreground) CallRecorder.finish(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
