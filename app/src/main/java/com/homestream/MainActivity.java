package com.homestream;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class MainActivity extends Activity {
    static final int TAB_HOME = 0;
    static final int TAB_LIBRARY = 1;
    static final int TAB_ACTIVITY = 2;
    static final int TAB_SETTINGS = 3;

    private static final int REQUEST_FOLDER = 40;
    private static final int REQUEST_NOTIFICATIONS = 41;
    private static final long START_TIMEOUT_MS = 15000;
    private static final String MESSAGE_STARTING = "Starting server...";
    private static final String[] TAB_LABELS = {"Home", "Library", "Activity", "Settings"};
    private static final int[] TAB_ICONS = {R.drawable.ic_ui_home, R.drawable.ic_ui_library,
            R.drawable.ic_ui_activity, R.drawable.ic_ui_settings};

    final Ui ui = new Ui(this);
    final Map<String, FolderScanner.Info> folderInfo = new HashMap<>();

    int state = PowerOrbView.OFF;
    boolean running;
    boolean locked;
    Set<String> roots = new HashSet<>();
    String message = "";
    String address = "";
    int port;
    long startedAt;
    long lastSessionMs;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<String> scanning = new HashSet<>();
    private final Map<String, Future<?>> scanTasks = new HashMap<>();
    private final Map<String, Object> scanTokens = new HashMap<>();
    private final View[] pages = new View[4];
    private final ImageView[] tabIcons = new ImageView[4];
    private final TextView[] tabLabels = new TextView[4];
    private final View[] tabIndicators = new View[4];
    private AuroraView aurora;
    private HomePage home;
    private LibraryPage library;
    private ActivityPage activity;
    private SettingsPage settings;
    private int currentTab = TAB_HOME;
    private boolean resumed;
    private boolean pendingStart;
    private long startRequestedAt;
    private Object backCallback;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!resumed) {
                return;
            }
            if (startRequestedAt != 0 && SystemClock.elapsedRealtime() - startRequestedAt > START_TIMEOUT_MS) {
                startRequestedAt = 0;
                refreshAll();
            }
            home.tick();
            activity.tick();
            main.postDelayed(this, 1000);
        }
    };

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            startRequestedAt = 0;
            refreshAll();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        loadState();
        refreshAll();
    }

    @Override
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    protected void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter(MediaServerService.ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(statusReceiver, filter);
        }
        resumed = true;
        aurora.setAnimating(true);
        home.setAnimating(true);
        refreshAll();
        main.removeCallbacks(ticker);
        main.post(ticker);
    }

    @Override
    protected void onPause() {
        try {
            unregisterReceiver(statusReceiver);
        } catch (IllegalArgumentException ignored) {
            // The receiver may already have been unregistered during activity teardown.
        }
        resumed = false;
        aurora.setAnimating(false);
        home.setAnimating(false);
        main.removeCallbacks(ticker);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        super.onDestroy();
    }

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        aurora = new AuroraView(this);
        root.addView(aurora, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout shell = ui.column();
        root.addView(shell, new FrameLayout.LayoutParams(-1, -1));

        FrameLayout container = new FrameLayout(this);
        shell.addView(container, new LinearLayout.LayoutParams(-1, 0, 1f));

        home = new HomePage(this);
        library = new LibraryPage(this);
        activity = new ActivityPage(this);
        settings = new SettingsPage(this);
        pages[TAB_HOME] = home.view;
        pages[TAB_LIBRARY] = library.view;
        pages[TAB_ACTIVITY] = activity.view;
        pages[TAB_SETTINGS] = settings.view;
        for (int i = 0; i < pages.length; i++) {
            container.addView(pages[i], new FrameLayout.LayoutParams(-1, -1));
            pages[i].setVisibility(i == currentTab ? View.VISIBLE : View.GONE);
        }

        View divider = new View(this);
        divider.setBackgroundColor(0x14FFFFFF);
        shell.addView(divider, new LinearLayout.LayoutParams(-1, ui.dp(1)));
        LinearLayout nav = buildNav();
        shell.addView(nav, new LinearLayout.LayoutParams(-1, -2));

        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 35) {
                container.setPadding(0, insets.getSystemWindowInsetTop(), 0, 0);
                nav.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(10) + insets.getSystemWindowInsetBottom());
            }
            return insets;
        });

        View first = pages[currentTab];
        first.setAlpha(0f);
        first.setTranslationY(ui.dp(16));
        first.animate().alpha(1f).translationY(0f).setDuration(520)
                .setInterpolator(new DecelerateInterpolator(2f)).start();
        return root;
    }

    private LinearLayout buildNav() {
        LinearLayout nav = ui.row();
        nav.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(10));
        nav.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xF20C1222, 0xFF080C18}));
        for (int i = 0; i < TAB_LABELS.length; i++) {
            final int tab = i;
            LinearLayout item = ui.column();
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(0, ui.dp(2), 0, ui.dp(2));
            FrameLayout iconHolder = new FrameLayout(this);
            View indicator = new View(this);
            indicator.setBackground(ui.pill(0x2EFFB25C, 0));
            iconHolder.addView(indicator, new FrameLayout.LayoutParams(ui.dp(58), ui.dp(30), Gravity.CENTER));
            ImageView icon = ui.icon(TAB_ICONS[i], Ui.MUTED, 22);
            iconHolder.addView(icon, new FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER));
            item.addView(iconHolder, new LinearLayout.LayoutParams(ui.dp(58), ui.dp(30)));
            TextView label = ui.single(TAB_LABELS[i], 11, Ui.MUTED, 700);
            item.addView(label, ui.lp(-2, -2, 4));
            item.setContentDescription(TAB_LABELS[i]);
            item.setBackground(Ui.ripple(ui.rounded(0x00000000, 16)));
            item.setOnClickListener(view -> navigate(tab));
            nav.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
            tabIcons[i] = icon;
            tabLabels[i] = label;
            tabIndicators[i] = indicator;
        }
        styleTabs();
        return nav;
    }

    private void styleTabs() {
        for (int i = 0; i < tabIcons.length; i++) {
            boolean selected = i == currentTab;
            tabIcons[i].setImageTintList(android.content.res.ColorStateList.valueOf(selected ? Ui.ACCENT : Ui.MUTED));
            tabLabels[i].setTextColor(selected ? Ui.TEXT : Ui.MUTED);
            tabIndicators[i].animate().alpha(selected ? 1f : 0f).scaleX(selected ? 1f : 0.6f)
                    .setDuration(220).start();
        }
    }

    void navigate(int tab) {
        if (tab == currentTab) {
            return;
        }
        View from = pages[currentTab];
        View to = pages[tab];
        currentTab = tab;
        styleTabs();
        from.animate().cancel();
        from.setVisibility(View.GONE);
        to.setVisibility(View.VISIBLE);
        to.setAlpha(0f);
        to.setTranslationY(ui.dp(12));
        to.animate().alpha(1f).translationY(0f).setDuration(260)
                .setInterpolator(new DecelerateInterpolator(2f)).start();
        updateBackHandling();
        if (tab == TAB_LIBRARY) {
            refreshAll();
        }
    }

    private void updateBackHandling() {
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }
        OnBackInvokedDispatcher dispatcher = getOnBackInvokedDispatcher();
        if (currentTab != TAB_HOME && backCallback == null) {
            OnBackInvokedCallback callback = () -> navigate(TAB_HOME);
            dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
            backCallback = callback;
        } else if (currentTab == TAB_HOME && backCallback != null) {
            dispatcher.unregisterOnBackInvokedCallback((OnBackInvokedCallback) backCallback);
            backCallback = null;
        }
    }

    private void loadState() {
        SharedPreferences preferences = AppPrefs.preferences(this);
        running = preferences.getBoolean(AppPrefs.RUNNING, false);
        boolean stopping = preferences.getBoolean(AppPrefs.STOPPING, false);
        boolean starting = !running && !stopping && startRequestedAt != 0
                && SystemClock.elapsedRealtime() - startRequestedAt < START_TIMEOUT_MS;
        state = stopping ? PowerOrbView.STOPPING : running ? PowerOrbView.LIVE
                : starting ? PowerOrbView.STARTING : PowerOrbView.OFF;
        locked = state != PowerOrbView.OFF;
        roots = AppPrefs.roots(this);
        message = preferences.getString(AppPrefs.MESSAGE, "");
        address = preferences.getString(AppPrefs.ADDRESS, "");
        port = preferences.getInt(AppPrefs.PORT, 0);
        startedAt = preferences.getLong(AppPrefs.STARTED_AT, 0);
        lastSessionMs = preferences.getLong(AppPrefs.LAST_SESSION_MS, 0);
    }

    void refreshAll() {
        if (home == null) {
            return;
        }
        loadState();
        aurora.setLive(state == PowerOrbView.LIVE);
        home.refresh();
        library.refresh();
        activity.refresh();
        settings.refresh();
        if (currentTab == TAB_LIBRARY) {
            for (String root : roots) {
                scanFolder(root);
            }
        }
    }

    boolean hasError() {
        return state == PowerOrbView.OFF && !message.isEmpty() && !"Stopped".equals(message)
                && !MESSAGE_STARTING.equals(message) && !"Stopping server...".equals(message)
                && !message.startsWith("Your library");
    }

    String serverName() {
        String name = AppPrefs.preferences(this).getString(AppPrefs.SERVER_NAME, "");
        return name == null || name.trim().isEmpty() ? AppPrefs.DEFAULT_SERVER_NAME : name.trim();
    }

    int autoStopMinutes() {
        return AppPrefs.preferences(this).getInt(AppPrefs.AUTO_STOP_MINUTES, 0);
    }

    int mediaCount() {
        int total = 0;
        for (String root : roots) {
            FolderScanner.Info info = folderInfo.get(root);
            if (info != null) {
                total += info.mediaCount;
            }
        }
        return total;
    }

    String folderName(String root) {
        FolderScanner.Info info = folderInfo.get(root);
        return info != null && info.name != null ? info.name : FolderScanner.fallbackName(root);
    }

    void toggleServer() {
        if (state == PowerOrbView.STARTING || state == PowerOrbView.STOPPING) {
            return;
        }
        if (running) {
            long requestedAt = SystemClock.elapsedRealtime();
            state = PowerOrbView.STOPPING;
            locked = true;
            message = "Stopping server...";
            AppPrefs.preferences(this).edit()
                    .putBoolean(AppPrefs.STOPPING, true)
                    .putString(AppPrefs.MESSAGE, message)
                    .apply();
            home.refresh();
            Intent stop = new Intent(this, MediaServerService.class)
                    .setAction(MediaServerService.ACTION_STOP)
                    .putExtra(MediaServerService.EXTRA_REQUESTED_AT, requestedAt);
            startService(stop);
            return;
        }
        if (roots.isEmpty()) {
            Toast.makeText(this, "Add a folder first", Toast.LENGTH_SHORT).show();
            navigate(TAB_LIBRARY);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingStart = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
            return;
        }
        startMediaServer();
    }

    private void startMediaServer() {
        if (AppPrefs.roots(this).isEmpty()) {
            return;
        }
        startRequestedAt = SystemClock.elapsedRealtime();
        state = PowerOrbView.STARTING;
        locked = true;
        running = false;
        message = MESSAGE_STARTING;
        cancelFolderScans();
        AppPrefs.preferences(this).edit()
                .putBoolean(AppPrefs.STOPPING, false)
                .putString(AppPrefs.MESSAGE, MESSAGE_STARTING)
                .apply();
        Intent start = new Intent(this, MediaServerService.class)
                .setAction(MediaServerService.ACTION_START)
                .putExtra(MediaServerService.EXTRA_REQUESTED_AT, startRequestedAt);
        startForegroundService(start);
        home.refresh();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_NOTIFICATIONS || !pendingStart) {
            return;
        }
        pendingStart = false;
        if (grantResults.length == 0 || grantResults[0] != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Notifications are off; stop HomeStream from the app.", Toast.LENGTH_LONG).show();
        }
        startMediaServer();
    }

    void chooseFolder(String relativePath) {
        if (locked) {
            showLockedHint();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        if (relativePath != null) {
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                    DocumentsContract.buildDocumentUri(FolderScanner.STORAGE_AUTHORITY, "primary:" + relativePath));
        }
        startActivityForResult(intent, REQUEST_FOLDER);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_FOLDER || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if ((data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
            Toast.makeText(this, "HomeStream needs read access to share that folder.", Toast.LENGTH_LONG).show();
            return;
        }
        Set<String> saved = AppPrefs.roots(this);
        if (saved.contains(uri.toString())) {
            Toast.makeText(this, "That folder is already in your library", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException exception) {
            Toast.makeText(this, "HomeStream could not keep access to that folder.", Toast.LENGTH_LONG).show();
            return;
        }
        saved.add(uri.toString());
        AppPrefs.saveRoots(this, saved);
        refreshAll();
    }

    void removeFolder(String root) {
        Set<String> saved = AppPrefs.roots(this);
        if (!saved.remove(root)) {
            return;
        }
        AppPrefs.saveRoots(this, saved);
        folderInfo.remove(root);
        try {
            getContentResolver().releasePersistableUriPermission(Uri.parse(root), Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // The grant may already have been revoked by the document provider.
        }
        refreshAll();
    }

    private void scanFolder(String root) {
        if (folderInfo.containsKey(root) || !scanning.add(root)) {
            return;
        }
        Context appContext = getApplicationContext();
        Object token = new Object();
        scanTokens.put(root, token);
        Future<?> task = io.submit(() -> {
            FolderScanner.Info info = FolderScanner.scan(appContext, root);
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            main.post(() -> {
                if (scanTokens.get(root) != token) {
                    return;
                }
                scanning.remove(root);
                scanTasks.remove(root);
                scanTokens.remove(root);
                if (isDestroyed() || !AppPrefs.roots(this).contains(root)) {
                    return;
                }
                folderInfo.put(root, info);
                library.refresh();
                home.refresh();
            });
        });
        scanTasks.put(root, task);
    }

    private void cancelFolderScans() {
        for (Future<?> task : scanTasks.values()) {
            task.cancel(true);
        }
        scanTasks.clear();
        scanTokens.clear();
        scanning.clear();
    }

    void copyAddress() {
        if (address.isEmpty() || port == 0) {
            return;
        }
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("HomeStream address", "http://" + address + ":" + port));
            if (Build.VERSION.SDK_INT < 33) {
                Toast.makeText(this, "Address copied", Toast.LENGTH_SHORT).show();
            }
        }
    }

    void showLockedHint() {
        Toast.makeText(this, "Stop HomeStream to change your folders", Toast.LENGTH_SHORT).show();
    }

    boolean batteryUnrestricted() {
        PowerManager power = getSystemService(PowerManager.class);
        return power != null && power.isIgnoringBatteryOptimizations(getPackageName());
    }

    boolean notificationsEnabled() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        return manager != null && manager.areNotificationsEnabled();
    }

    @SuppressLint("BatteryLife")
    void fixBattery() {
        Intent intent = batteryUnrestricted()
                ? new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                : new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + getPackageName()));
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException exception) {
            openAppSettings();
        }
    }

    void openNotificationSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        } catch (ActivityNotFoundException exception) {
            openAppSettings();
        }
    }

    void openAppSettings() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())));
    }

    void editServerName() {
        EditText input = new EditText(this);
        input.setText(serverName());
        input.setSelection(input.getText().length());
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(28)});
        input.setTextColor(Ui.TEXT);
        input.setTypeface(Fonts.get(this, 600));
        FrameLayout holder = new FrameLayout(this);
        holder.setPadding(ui.dp(22), ui.dp(8), ui.dp(22), 0);
        holder.addView(input);
        new AlertDialog.Builder(this)
                .setTitle("Name on your TV")
                .setMessage("This is how HomeStream appears in VLC.")
                .setView(holder)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (dialog, which) -> {
                    String value = input.getText().toString().trim();
                    AppPrefs.preferences(this).edit().putString(AppPrefs.SERVER_NAME, value).apply();
                    if (running) {
                        Toast.makeText(this, "Restart HomeStream so TVs pick up the new name",
                                Toast.LENGTH_LONG).show();
                    }
                    refreshAll();
                })
                .show();
    }

    void pickAutoStop() {
        String[] labels = new String[AutoStop.OPTIONS.length];
        int checked = 0;
        int current = autoStopMinutes();
        for (int i = 0; i < labels.length; i++) {
            labels[i] = AutoStop.label(AutoStop.OPTIONS[i]);
            if (AutoStop.OPTIONS[i] == current) {
                checked = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Auto-stop after")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    AppPrefs.preferences(this).edit()
                            .putInt(AppPrefs.AUTO_STOP_MINUTES, AutoStop.OPTIONS[which]).apply();
                    if (running) {
                        Toast.makeText(this, "Applies the next time you go live", Toast.LENGTH_SHORT).show();
                    }
                    dialog.dismiss();
                    refreshAll();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
