package com.aqishi.toolbox.util;

import com.aqishi.toolbox.infra.concurrency.DaemonThreads;
import com.aqishi.toolbox.vault.ApplicationPaths;
import com.aqishi.toolbox.vault.AtomicFiles;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * 非敏感本地配置门面。
 */
public final class ConfigManager {
    private static final Object IO_LOCK = new Object();
    private static final ScheduledExecutorService SAVE_EXECUTOR = DaemonThreads.scheduled("preferences");
    private static final long SAVE_DELAY_MS = 350;

    private static IOException lastSaveError;
    private static Initialization currentInitialization;
    private static ScheduledFuture<?> deferredSave;

    private ConfigManager() {
    }

    static Initialization initialize(ApplicationPaths paths, AtomicFiles atomicFiles) {
        List<IOException> warnings = Collections.emptyList();
        IOException directoryError = null;
        try {
            warnings = paths.createPrivateDirectories();
        } catch (IOException error) {
            directoryError = error;
        }

        ConfigStore configStore = new ConfigStore(
                paths.getConfigFile(), paths.getLegacyConfigFile(), atomicFiles);
        try {
            configStore.load();
        } catch (IOException ignored) {
            // Keep empty preferences; write failures surface later through save().
        }
        return new Initialization(configStore, warnings, directoryError);
    }

    private static Initialization initialization() {
        if (currentInitialization == null) {
            currentInitialization =
                    initialize(ApplicationPaths.systemDefault(), new AtomicFiles());
        }
        return currentInitialization;
    }

    static Initialization install(Initialization replacement) {
        synchronized (IO_LOCK) {
            synchronized (ConfigManager.class) {
                cancelDeferredSave();
                Initialization previous = currentInitialization;
                currentInitialization = replacement;
                lastSaveError = null;
                return previous;
            }
        }
    }

    static void restore(Initialization previous) {
        install(previous);
    }

    static synchronized boolean hasInitialization() {
        return currentInitialization != null;
    }

    public static void load() {
        synchronized (IO_LOCK) {
            Initialization state;
            synchronized (ConfigManager.class) {
                state = initialization();
            }
            try {
                state.store.load();
            } catch (IOException ignored) {
                // Keep the last valid in-memory preferences. Saves report their errors explicitly.
            }
        }
    }

    public static boolean save() {
        return save(null);
    }

    /** Coalesces frequent, non-critical preference changes into one background write. */
    public static synchronized void saveSoon() {
        Initialization state = initialization();
        cancelDeferredSave();
        deferredSave = SAVE_EXECUTOR.schedule(() -> save(state), SAVE_DELAY_MS, TimeUnit.MILLISECONDS);
    }

    private static boolean save(Initialization expected) {
        synchronized (IO_LOCK) {
            Initialization state;
            synchronized (ConfigManager.class) {
                if (expected != null && expected != currentInitialization) {
                    return false;
                }
                if (expected == null) {
                    cancelDeferredSave();
                }
                state = initialization();
            }
            IOException failure = state.directoryError;
            if (failure == null) {
                try {
                    state.store.save();
                } catch (IOException error) {
                    failure = error;
                }
            }
            synchronized (ConfigManager.class) {
                lastSaveError = failure;
            }
            return failure == null;
        }
    }

    private static void cancelDeferredSave() {
        if (deferredSave != null) {
            deferredSave.cancel(false);
            deferredSave = null;
        }
    }

    public static synchronized String get(String key, String def) {
        return initialization().store.get(key, def);
    }

    public static synchronized void set(String key, String val) {
        initialization().store.set(key, val);
    }

    public static synchronized int getInt(String key, int def) {
        return initialization().store.getInt(key, def);
    }

    public static synchronized void setInt(String key, int val) {
        initialization().store.setInt(key, val);
    }

    public static synchronized void remove(String key) {
        initialization().store.remove(key);
    }

    public static synchronized IOException getLastSaveError() {
        return lastSaveError;
    }

    public static synchronized List<IOException> getDirectoryWarnings() {
        return initialization().directoryWarnings;
    }

    public static synchronized IOException getDirectoryError() {
        return initialization().directoryError;
    }

    static final class Initialization {
        private final ConfigStore store;
        private final List<IOException> directoryWarnings;
        private final IOException directoryError;

        private Initialization(
                ConfigStore store, List<IOException> directoryWarnings,
                IOException directoryError) {
            this.store = store;
            this.directoryWarnings = Collections.unmodifiableList(
                    new ArrayList<>(directoryWarnings));
            this.directoryError = directoryError;
        }

        List<IOException> getDirectoryWarnings() {
            return directoryWarnings;
        }

        IOException getDirectoryError() {
            return directoryError;
        }
    }
}
