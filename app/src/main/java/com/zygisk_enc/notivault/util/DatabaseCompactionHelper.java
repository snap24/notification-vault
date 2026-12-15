package com.zygisk_enc.notivault.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.zygisk_enc.notivault.database.AppDatabase;

import java.io.File;
import java.util.Locale;

/**
 * Tracks one-time storage migration and disk compaction when upgrading to the FTS4 schema
 * (`MIGRATION_13_14`), persists pre/post database sizes so biometric-locked or background-started
 * upgrades still present the storage savings summary to the user, and formats saved byte counts.
 */
public final class DatabaseCompactionHelper {

    public static final int STATE_NONE = 0;
    public static final int STATE_INDEXING = 1;
    public static final int STATE_COMPACTING = 2;
    public static final int STATE_AWAITING_OK = 3;

    private static final String PREFS_NAME = "notivault_fts_compaction_prefs";
    private static final String KEY_STATE = "fts_compaction_state";
    private static final String KEY_BEFORE_BYTES = "fts_compaction_before_bytes";
    private static final String KEY_AFTER_BYTES = "fts_compaction_after_bytes";

    public static final class CompactionSnapshot {
        public final int state;
        public final long beforeBytes;
        public final long afterBytes;

        public CompactionSnapshot(int state, long beforeBytes, long afterBytes) {
            this.state = state;
            this.beforeBytes = Math.max(0L, beforeBytes);
            this.afterBytes = Math.max(0L, afterBytes);
        }

        public long getSavedBytes() {
            return computeSavedBytes(beforeBytes, afterBytes);
        }
    }

    public interface CompactionListener {
        @MainThread
        void onStateChanged(@NonNull CompactionSnapshot snapshot);
    }

    private static final Object STATE_LOCK = new Object();
    private static volatile Handler mainHandler;
    private static volatile Context appContextRef;
    private static volatile CompactionListener activeListener;
    private static volatile boolean migrationActiveInProcess = false;

    private DatabaseCompactionHelper() {}

    public static void prepareAppContext(@Nullable Context context) {
        if (context != null) {
            appContextRef = context.getApplicationContext();
        }
    }

    public static void setListener(@Nullable CompactionListener listener) {
        activeListener = listener;
    }

    /**
     * Called at the start of {@link AppDatabase#MIGRATION_13_14} before dropping `search_tokens`,
     * so we capture the true pre-upgrade encrypted database footprint on disk.
     */
    public static void onFtsMigrationStarted() {
        Context ctx = appContextRef;
        if (ctx == null) return;

        migrationActiveInProcess = true;
        long beforeBytes = measureDatabaseDiskBytes(ctx);
        synchronized (STATE_LOCK) {
            getPrefs(ctx).edit()
                    .putInt(KEY_STATE, STATE_INDEXING)
                    .putLong(KEY_BEFORE_BYTES, beforeBytes)
                    .putLong(KEY_AFTER_BYTES, 0L)
                    .commit();
        }
        notifyListener(new CompactionSnapshot(STATE_INDEXING, beforeBytes, 0L));
    }

    /**
     * Returns true if an FTS4 upgrade compaction is pending (either just migrated or resumed after
     * an interrupted compaction) and advances state to {@link #STATE_COMPACTING}.
     */
    public static boolean beginCompactionIfPending(@Nullable Context context) {
        if (context == null) return false;
        Context appCtx = context.getApplicationContext();
        appContextRef = appCtx;
        migrationActiveInProcess = false;

        CompactionSnapshot updated = null;
        synchronized (STATE_LOCK) {
            SharedPreferences prefs = getPrefs(appCtx);
            int state = prefs.getInt(KEY_STATE, STATE_NONE);
            if (state != STATE_INDEXING && state != STATE_COMPACTING) {
                return false;
            }
            long beforeBytes = prefs.getLong(KEY_BEFORE_BYTES, 0L);
            if (beforeBytes <= 0L) {
                beforeBytes = measureDatabaseDiskBytes(appCtx);
            }
            prefs.edit()
                    .putInt(KEY_STATE, STATE_COMPACTING)
                    .putLong(KEY_BEFORE_BYTES, beforeBytes)
                    .commit();
            updated = new CompactionSnapshot(STATE_COMPACTING, beforeBytes, 0L);
        }
        notifyListener(updated);
        return true;
    }

    /**
     * Marks compaction complete, measures the compacted encrypted DB + WAL + SHM footprint, and
     * transitions state to {@link #STATE_AWAITING_OK} until the user presses OK.
     */
    public static void onFtsCompactionFinished(@Nullable Context context) {
        if (context == null) return;
        Context appCtx = context.getApplicationContext();
        long afterBytes = measureDatabaseDiskBytes(appCtx);

        CompactionSnapshot updated = null;
        synchronized (STATE_LOCK) {
            SharedPreferences prefs = getPrefs(appCtx);
            int state = prefs.getInt(KEY_STATE, STATE_NONE);
            if (state != STATE_INDEXING && state != STATE_COMPACTING) {
                return;
            }
            long beforeBytes = prefs.getLong(KEY_BEFORE_BYTES, 0L);
            if (beforeBytes <= 0L) {
                beforeBytes = afterBytes;
            }
            prefs.edit()
                    .putInt(KEY_STATE, STATE_AWAITING_OK)
                    .putLong(KEY_BEFORE_BYTES, beforeBytes)
                    .putLong(KEY_AFTER_BYTES, afterBytes)
                    .commit();
            updated = new CompactionSnapshot(STATE_AWAITING_OK, beforeBytes, afterBytes);
        }
        notifyListener(updated);
    }

    @NonNull
    public static CompactionSnapshot getSnapshot(@Nullable Context context) {
        if (context == null) {
            return new CompactionSnapshot(STATE_NONE, 0L, 0L);
        }
        Context appCtx = context.getApplicationContext();
        synchronized (STATE_LOCK) {
            SharedPreferences prefs = getPrefs(appCtx);
            int state = prefs.getInt(KEY_STATE, STATE_NONE);
            long beforeBytes = prefs.getLong(KEY_BEFORE_BYTES, 0L);
            long afterBytes = prefs.getLong(KEY_AFTER_BYTES, 0L);
            return new CompactionSnapshot(state, beforeBytes, afterBytes);
        }
    }

    public static boolean hasPendingDialog(@Nullable Context context) {
        if (context == null) return false;
        return getSnapshot(context).state != STATE_NONE;
    }

    public static boolean isMigrationActiveInProcess() {
        return migrationActiveInProcess;
    }

    public static void acknowledgeCompletion(@Nullable Context context) {
        if (context == null) return;
        Context appCtx = context.getApplicationContext();
        synchronized (STATE_LOCK) {
            getPrefs(appCtx).edit()
                    .putInt(KEY_STATE, STATE_NONE)
                    .remove(KEY_BEFORE_BYTES)
                    .remove(KEY_AFTER_BYTES)
                    .apply();
        }
    }

    public static long measureDatabaseDiskBytes(@NonNull Context context) {
        long total = 0L;
        try {
            File dbFile = context.getApplicationContext().getDatabasePath(AppDatabase.DATABASE_NAME);
            if (dbFile != null) {
                if (dbFile.exists()) {
                    total += dbFile.length();
                }
                File parent = dbFile.getParentFile();
                if (parent != null) {
                    File walFile = new File(parent, AppDatabase.DATABASE_NAME + "-wal");
                    File shmFile = new File(parent, AppDatabase.DATABASE_NAME + "-shm");
                    if (walFile.exists()) total += walFile.length();
                    if (shmFile.exists()) total += shmFile.length();
                }
            }
        } catch (Exception ignored) {}
        return total;
    }

    public static long computeSavedBytes(long beforeBytes, long afterBytes) {
        if (beforeBytes <= 0L || afterBytes < 0L || afterBytes >= beforeBytes) {
            return 0L;
        }
        return beforeBytes - afterBytes;
    }

    @NonNull
    public static String formatByteSize(long bytes) {
        long safe = Math.max(0L, bytes);
        if (safe < 1024L) {
            return safe + " B";
        } else if (safe < 1024L * 1024L) {
            return String.format(Locale.US, "%.1f KB", safe / 1024.0);
        } else if (safe < 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.2f MB", safe / (1024.0 * 1024.0));
        } else {
            return String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0));
        }
    }

    private static SharedPreferences getPrefs(@NonNull Context appCtx) {
        return appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static void notifyListener(@NonNull CompactionSnapshot snapshot) {
        if (activeListener == null) return;
        Handler handler = mainHandler;
        if (handler == null) {
            handler = new Handler(Looper.getMainLooper());
            mainHandler = handler;
        }
        handler.post(() -> {
            CompactionListener listener = activeListener;
            if (listener != null) {
                listener.onStateChanged(snapshot);
            }
        });
    }
}
