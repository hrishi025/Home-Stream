package com.homestream;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class MediaServerService extends Service {
    static final String ACTION_START = "com.homestream.action.START";
    static final String ACTION_STOP = "com.homestream.action.STOP";
    static final String ACTION_STATUS = "com.homestream.action.STATUS";
    static final String EXTRA_REQUESTED_AT = "com.homestream.extra.REQUESTED_AT";

    private static final String TAG = "HomeStream";
    private static final String CHANNEL_ID = "homestream_server";
    private static final int NOTIFICATION_ID = 17;
    private static final long WAKE_LOCK_TIMEOUT_MS = TimeUnit.HOURS.toMillis(12);

    private final ExecutorService commands = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService maintenance = Executors.newSingleThreadScheduledExecutor();
    private volatile DlnaServer server;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.MulticastLock multicastLock;
    private boolean foreground;
    private ScheduledFuture<?> autoStop;

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        maintenance.scheduleWithFixedDelay(this::refreshWakeLock, 8, 8, TimeUnit.HOURS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        long callbackAt = SystemClock.elapsedRealtime();
        long requestedAt = intent == null ? 0
                : intent.getLongExtra(EXTRA_REQUESTED_AT, 0);
        if (ACTION_STOP.equals(action)) {
            long stopRequestedAt = requestedAt > 0 ? requestedAt : callbackAt;
            android.util.Log.d(TAG, "stop phase=service_dispatch durationMs="
                    + (callbackAt - stopRequestedAt));
            publishStoppingStatus();
            if (foreground) {
                enterForeground("Stopping HomeStream...");
            }
            commands.execute(() -> stopServer(startId, stopRequestedAt));
            return START_NOT_STICKY;
        }

        long startRequestedAt = requestedAt > 0 ? requestedAt : callbackAt;
        android.util.Log.d(TAG, "start phase=service_dispatch durationMs="
                + (callbackAt - startRequestedAt));
        enterForeground("Starting your media server...");
        commands.execute(() -> startServer(startId, startRequestedAt));
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        DlnaServer runningServer = server;
        server = null;
        if (runningServer != null) {
            runningServer.stop();
        }
        releaseLocks();
        commands.shutdownNow();
        maintenance.shutdownNow();
        super.onDestroy();
    }

    private void startServer(int startId, long requestedAt) {
        long workStartedAt = SystemClock.elapsedRealtime();
        if (server != null && server.isRunning()) {
            android.util.Log.i(TAG, "start skipped; server is already running");
            return;
        }

        Set<String> savedRoots = AppPrefs.roots(this);
        if (savedRoots.isEmpty()) {
            finishWithError(startId, "Add at least one folder before starting.");
            return;
        }

        DlnaServer newServer = new DlnaServer(getApplicationContext(), savedRoots);
        try {
            long lockStartedAt = SystemClock.elapsedRealtime();
            acquireLocks();
            android.util.Log.d(TAG, "start phase=acquire_locks durationMs="
                    + (SystemClock.elapsedRealtime() - lockStartedAt));

            long serverStartedAt = SystemClock.elapsedRealtime();
            newServer.start();
            android.util.Log.d(TAG, "start phase=server_setup durationMs="
                    + (SystemClock.elapsedRealtime() - serverStartedAt));
            server = newServer;
            AppPrefs.preferences(this).edit()
                    .putLong(AppPrefs.STARTED_AT, System.currentTimeMillis()).apply();
            scheduleAutoStop();
            publishStatus(true, newServer.getAddress(), newServer.getPort(),
                    "Your library is live.");
            enterForeground("Streaming to your TV 00b7 tap to open");
            long readyAt = SystemClock.elapsedRealtime();
            android.util.Log.i(TAG, "start ready workerQueueMs="
                    + (workStartedAt - requestedAt)
                    + " workerMs=" + (readyAt - workStartedAt)
                    + " tapToReadyMs=" + (readyAt - requestedAt));
        } catch (Exception exception) {
            newServer.stop();
            android.util.Log.i(TAG, "start failed workerMs="
                    + (SystemClock.elapsedRealtime() - workStartedAt));
            finishWithError(startId, readableError(exception));
        }
    }

    private void stopServer(int startId, long requestedAt) {
        long workStartedAt = SystemClock.elapsedRealtime();
        finishWithError(startId, "Stopped");
        long stoppedAt = SystemClock.elapsedRealtime();
        android.util.Log.i(TAG, "stop workerQueueMs=" + (workStartedAt - requestedAt)
                + " workerMs=" + (stoppedAt - workStartedAt)
                + " tapToStoppedMs=" + (stoppedAt - requestedAt));
    }

    private void scheduleAutoStop() {
        int minutes = AppPrefs.preferences(this).getInt(AppPrefs.AUTO_STOP_MINUTES, 0);
        if (minutes > 0) {
            autoStop = maintenance.schedule(() -> commands.execute(() -> finishWithError(-1,
                    "Stopped automatically after " + AutoStop.label(minutes))), minutes, TimeUnit.MINUTES);
        }
    }

    private void endSession() {
        if (autoStop != null) {
            autoStop.cancel(false);
            autoStop = null;
        }
        SharedPreferences preferences = AppPrefs.preferences(this);
        long startedAt = preferences.getLong(AppPrefs.STARTED_AT, 0);
        if (startedAt > 0) {
            preferences.edit()
                    .putLong(AppPrefs.LAST_SESSION_MS, System.currentTimeMillis() - startedAt)
                    .putLong(AppPrefs.STARTED_AT, 0)
                    .apply();
        }
    }

    private void finishWithError(int startId, String message) {
        endSession();
        DlnaServer runningServer = server;
        server = null;
        if (runningServer != null) {
            runningServer.stop();
        }
        releaseLocks();
        publishStatus(false, "", 0, message);
        leaveForeground();
        if (startId < 0) {
            stopSelf();
        } else {
            stopSelf(startId);
        }
    }

    private void acquireLocks() {
        if (wakeLock == null || !wakeLock.isHeld()) {
            PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                    "HomeStream:MediaServer");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS);
        }

        if (multicastLock == null || !multicastLock.isHeld()) {
            WifiManager wifiManager = (WifiManager) getApplicationContext()
                    .getSystemService(WIFI_SERVICE);
            if (wifiManager != null) {
                multicastLock = wifiManager.createMulticastLock("HomeStream:SSDP");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        }
    }

    private void releaseLocks() {
        if (multicastLock != null && multicastLock.isHeld()) {
            multicastLock.release();
        }
        multicastLock = null;
        PowerManager.WakeLock currentWakeLock = wakeLock;
        wakeLock = null;
        if (currentWakeLock != null) {
            synchronized (currentWakeLock) {
                if (currentWakeLock.isHeld()) {
                    currentWakeLock.release();
                }
            }
        }
    }

    private void refreshWakeLock() {
        PowerManager.WakeLock currentWakeLock = wakeLock;
        if (server == null || currentWakeLock == null) {
            return;
        }
        synchronized (currentWakeLock) {
            if (server == null || wakeLock != currentWakeLock) {
                return;
            }
            if (currentWakeLock.isHeld()) {
                currentWakeLock.release();
            }
            currentWakeLock.acquire(WAKE_LOCK_TIMEOUT_MS);
        }
    }

    private void publishStatus(boolean running, String address, int port, String message) {
        SharedPreferences preferences = AppPrefs.preferences(this);
        preferences.edit()
                .putBoolean(AppPrefs.RUNNING, running)
                .putBoolean(AppPrefs.STOPPING, false)
                .putString(AppPrefs.ADDRESS, address)
                .putInt(AppPrefs.PORT, port)
                .putString(AppPrefs.MESSAGE, message)
                .apply();

        sendStatusBroadcast();
    }

    private void publishStoppingStatus() {
        SharedPreferences preferences = AppPrefs.preferences(this);
        if (!preferences.getBoolean(AppPrefs.RUNNING, false)) {
            return;
        }
        preferences.edit()
                .putBoolean(AppPrefs.STOPPING, true)
                .putString(AppPrefs.MESSAGE, "Stopping server...")
                .apply();
        sendStatusBroadcast();
    }

    private void sendStatusBroadcast() {
        Intent status = new Intent(ACTION_STATUS);
        status.setPackage(getPackageName());
        sendBroadcast(status);
    }

    private void enterForeground(String message) {
        Notification notification = buildNotification(message);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        foreground = true;
    }

    private void leaveForeground() {
        if (foreground) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            foreground = false;
        }
    }

    private Notification buildNotification(String message) {
        Intent openApp = new Intent(this, MainActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(this, 1, openApp,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, MediaServerService.class).setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(this, 2, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        long startedAt = AppPrefs.preferences(this).getLong(AppPrefs.STARTED_AT, 0);
        boolean live = server != null && startedAt > 0;
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_homestream)
                .setColor(0xFFFF9F45)
                .setContentTitle(live ? "HomeStream is live" : "HomeStream")
                .setShowWhen(live)
                .setWhen(live ? startedAt : System.currentTimeMillis())
                .setUsesChronometer(live)
                .setContentText(message)
                .setContentIntent(openPending)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(android.R.drawable.ic_media_pause, "Stop", stopPending)
                .build();
    }

    private void createNotificationChannel() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                "HomeStream server", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Shows when HomeStream is sharing media on your local network.");
        manager.createNotificationChannel(channel);
    }

    private String readableError(Exception exception) {
        String detail = exception.getMessage();
        if (detail == null || detail.trim().isEmpty()) {
            return "Could not start the server. Check that Wi-Fi is connected.";
        }
        if (detail.contains("1900") || detail.contains("Address already in use")) {
            return "Could not claim the local discovery port. Stop another media server and try again.";
        }
        if (detail.contains("network") || detail.contains("Network")) {
            return "No local network found. Connect this phone and your TV to the same Wi-Fi.";
        }
        return "Could not start: " + detail;
    }
}
