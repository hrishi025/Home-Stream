package com.homestream;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

final class AppPrefs {
    static final String FILE = "homestream";
    static final String ROOTS = "selected_roots";
    static final String SERVER_UUID = "server_uuid";
    static final String RUNNING = "server_running";
    static final String STOPPING = "server_stopping";
    static final String ADDRESS = "server_address";
    static final String PORT = "server_port";
    static final String MESSAGE = "server_message";
    static final String STARTED_AT = "server_started_at";
    static final String LAST_SESSION_MS = "last_session_ms";
    static final String SERVER_NAME = "server_name";
    static final String AUTO_STOP_MINUTES = "auto_stop_minutes";
    static final String DEFAULT_SERVER_NAME = "HomeStream";

    private AppPrefs() {
    }

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static Set<String> roots(Context context) {
        Set<String> stored = preferences(context).getStringSet(ROOTS, Collections.emptySet());
        return stored == null ? new HashSet<>() : new HashSet<>(stored);
    }

    static void saveRoots(Context context, Set<String> roots) {
        preferences(context).edit().putStringSet(ROOTS, new HashSet<>(roots)).apply();
    }
}
