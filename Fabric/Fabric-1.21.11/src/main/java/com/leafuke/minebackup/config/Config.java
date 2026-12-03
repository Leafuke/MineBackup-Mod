package com.leafuke.minebackup.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;

public final class Config {
    private static final Logger LOGGER = LoggerFactory.getLogger("minebackup");
    private static final String CONFIG_FILE = "minebackup.properties";
    private static final String LEGACY_CONFIG_FILE = "minebackup-auto.properties";

    private static final boolean HOST_REOPEN_ENABLED_DEFAULT = true;
    private static final int HOST_REOPEN_RETRY_COUNT_DEFAULT = 6;
    private static final int HOST_REOPEN_RETRY_INTERVAL_TICKS_DEFAULT = 40;
    private static final boolean HOST_REOPEN_RANDOM_FALLBACK_DEFAULT = true;
    private static final boolean CLIENT_RECONNECT_ENABLED_DEFAULT = true;
    private static final int CLIENT_RECONNECT_INITIAL_DELAY_TICKS_DEFAULT = 200;
    private static final int CLIENT_RECONNECT_RETRY_INTERVAL_TICKS_DEFAULT = 100;
    private static final int CLIENT_RECONNECT_MAX_DURATION_TICKS_DEFAULT = 1800;
    private static final boolean UPDATE_CHECK_ENABLED_DEFAULT = true;
    private static final JoinStatusNotificationMode JOIN_STATUS_NOTIFICATION_MODE_DEFAULT =
            JoinStatusNotificationMode.ALWAYS;
    private static final int RESTORE_COUNTDOWN_SECONDS_DEFAULT = 10;
    private static final int SIDECAR_START_TIMEOUT_SECONDS_DEFAULT = 5;
    private static final int WORLD_RELEASE_TIMEOUT_SECONDS_DEFAULT = 8;
    private static final int OPERATION_TIMEOUT_SECONDS_DEFAULT = 3600;
    public static final int MAX_RESTORE_COUNTDOWN_SECONDS = 300;
    public static final int MAX_AUTO_BACKUP_INTERVAL_MINUTES = 525_600;

    private static final AtomicReference<Snapshot> CURRENT = new AtomicReference<>(defaults());
    private static boolean legacyAutoBackupMigrationPending;
    private static boolean readable;

    private Config() {
    }

    public static synchronized Snapshot load() {
        return load(configPath());
    }

    static synchronized Snapshot load(Path configPath) {
        readable = false;
        if (migrateLegacyConfig(configPath)) {
            LOGGER.info("Migrated {} to {}", LEGACY_CONFIG_FILE, CONFIG_FILE);
        }
        if (Files.notExists(configPath)) {
            Snapshot defaults = defaults();
            CURRENT.set(defaults);
            readable = true;
            write(configPath, defaults);
            return defaults;
        }

        try {
            Properties source = readProperties(configPath);
            Snapshot snapshot = fromProperties(source);
            CURRENT.set(snapshot);
            readable = true;
            if (!sameKnownValues(source, toProperties(snapshot))) {
                write(configPath, snapshot);
            }
            return snapshot;
        } catch (IOException | IllegalArgumentException exception) {
            LOGGER.error("Failed to load MineBackup config; using defaults for this session", exception);
            Snapshot defaults = defaults();
            CURRENT.set(defaults);
            return defaults;
        }
    }

    private static Properties readProperties(Path path) throws IOException {
        Properties source = new Properties();
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            source.load(reader);
        }
        return source;
    }

    /** Recover the editing baseline without normalizing, creating or moving files. */
    public static synchronized boolean recoverForEditing() {
        return recoverForEditing(configPath());
    }

    static synchronized boolean recoverForEditing(Path path) {
        if (readable) return true;
        try {
            CURRENT.set(fromProperties(readProperties(path)));
            readable = true;
            return true;
        } catch (IOException | IllegalArgumentException exception) {
            LOGGER.warn("Cannot reread MineBackup configuration", exception);
            return false;
        }
    }

    public static synchronized boolean readable() {
        return readable;
    }

    public static synchronized EditResult commit(ConfigDraft draft, boolean hostSettingsAllowed) {
        return commit(configPath(), draft, hostSettingsAllowed);
    }

    static synchronized EditResult commit(Path path, ConfigDraft draft, boolean hostSettingsAllowed) {
        if (!readable) return new EditResult(EditStatus.READ_FAILED, null);
        Snapshot latest = CURRENT.get();
        Properties merged = toProperties(latest);
        for (ConfigField field : draft.changed()) {
            if (field.hostOnly && !hostSettingsAllowed) return new EditResult(EditStatus.FORBIDDEN, field);
            String value = field.normalize(draft.value(field));
            if (value == null) return new EditResult(EditStatus.INVALID, field);
            String current = merged.getProperty(field.key);
            if (!current.equals(value) && !current.equals(draft.baseValue(field))) {
                return new EditResult(EditStatus.CONFLICT, field);
            }
            merged.setProperty(field.key, value);
        }
        // All patch values are canonical here. Untouched values came from the latest snapshot.
        Snapshot candidate = fromProperties(merged);
        if (candidate.equals(latest)) return new EditResult(EditStatus.NO_CHANGES, null);
        if (!write(path, candidate)) return new EditResult(EditStatus.IO_FAILED, null);
        CURRENT.set(candidate);
        return new EditResult(EditStatus.SAVED, null);
    }

    public enum EditStatus { SAVED, NO_CHANGES, READ_FAILED, FORBIDDEN, INVALID, CONFLICT, IO_FAILED }
    public record EditResult(EditStatus status, ConfigField field) {}

    public static Snapshot get() {
        return CURRENT.get();
    }

    public static synchronized boolean clearLegacyCurrentWorldAutoBackup() {
        Snapshot updated = CURRENT.get().withAutoBackup(null);
        if (!readable || !write(configPath(), updated)) {
            return false;
        }
        CURRENT.set(updated);
        return true;
    }

    public static synchronized boolean consumeLegacyAutoBackupMigrationNotice() {
        boolean pending = legacyAutoBackupMigrationPending;
        legacyAutoBackupMigrationPending = false;
        return pending;
    }

    static Snapshot fromProperties(Properties properties) {
        boolean hasLegacyAutoBackup = properties.containsKey("auto.configId")
                || properties.containsKey("auto.folder")
                || properties.containsKey("auto.intervalMinutes")
                || properties.containsKey("configId")
                || properties.containsKey("worldIndex")
                || properties.containsKey("internalTime");
        if (hasLegacyAutoBackup) {
            legacyAutoBackupMigrationPending = true;
        }

        int intervalMinutes = parseInt(
                properties.getProperty("auto.currentWorld.intervalMinutes"),
                -1,
                -1,
                MAX_AUTO_BACKUP_INTERVAL_MINUTES);
        AutoBackup autoBackup = intervalMinutes >= 1
                ? new AutoBackup(intervalMinutes)
                : null;
        Restore restore = new Restore(parseInt(
                properties.getProperty("restore.countdownSeconds"),
                RESTORE_COUNTDOWN_SECONDS_DEFAULT, ConfigField.COUNTDOWN.min, ConfigField.COUNTDOWN.max));

        HostReopen hostReopen = new HostReopen(
                parseBoolean(first(properties, "lan.hostReopen.enabled", "autoReopenLanAfterRestore"),
                        HOST_REOPEN_ENABLED_DEFAULT),
                parseInt(first(properties, "lan.hostReopen.retryCount", "lanReopenRetryCount"),
                        HOST_REOPEN_RETRY_COUNT_DEFAULT, ConfigField.ATTEMPTS.min, ConfigField.ATTEMPTS.max),
                parseInt(first(properties, "lan.hostReopen.retryIntervalTicks", "lanReopenRetryIntervalTicks"),
                        HOST_REOPEN_RETRY_INTERVAL_TICKS_DEFAULT, ConfigField.HOST_WAIT.min, ConfigField.HOST_WAIT.max),
                parseBoolean(first(properties, "lan.hostReopen.allowRandomPortFallback",
                                "lanReopenAllowRandomPortFallback"),
                        HOST_REOPEN_RANDOM_FALLBACK_DEFAULT));

        ClientReconnect clientReconnect = new ClientReconnect(
                parseBoolean(first(properties, "lan.clientReconnect.enabled",
                                "autoReconnectLanClientAfterRestore"),
                        CLIENT_RECONNECT_ENABLED_DEFAULT),
                parseInt(first(properties, "lan.clientReconnect.initialDelayTicks",
                                "lanClientReconnectInitialDelayTicks"),
                        CLIENT_RECONNECT_INITIAL_DELAY_TICKS_DEFAULT, ConfigField.DELAY.min, ConfigField.DELAY.max),
                parseInt(first(properties, "lan.clientReconnect.retryIntervalTicks",
                                "lanClientReconnectIntervalTicks"),
                        CLIENT_RECONNECT_RETRY_INTERVAL_TICKS_DEFAULT, ConfigField.RETRY.min, ConfigField.RETRY.max),
                parseInt(first(properties, "lan.clientReconnect.maxDurationTicks",
                                "lanClientReconnectMaxDurationTicks"),
                        CLIENT_RECONNECT_MAX_DURATION_TICKS_DEFAULT, ConfigField.LIMIT.min, ConfigField.LIMIT.max));

        boolean updateCheckEnabled = parseBoolean(
                first(properties, "updateCheck.enabled", "enableUpdateCheck"),
                UPDATE_CHECK_ENABLED_DEFAULT);
        DedicatedRestore dedicatedRestore = new DedicatedRestore(
                DedicatedRestoreMode.parse(properties.getProperty("dedicatedRestore.mode")),
                properties.getProperty("dedicatedRestore.restartScript", "").trim(),
                parseInt(
                        properties.getProperty("dedicatedRestore.sidecarStartTimeoutSeconds"),
                        SIDECAR_START_TIMEOUT_SECONDS_DEFAULT,
                        1,
                        60),
                parseInt(
                        properties.getProperty("dedicatedRestore.worldReleaseTimeoutSeconds"),
                        WORLD_RELEASE_TIMEOUT_SECONDS_DEFAULT,
                        1,
                        120),
                parseInt(
                        properties.getProperty("dedicatedRestore.operationTimeoutSeconds"),
                        OPERATION_TIMEOUT_SECONDS_DEFAULT,
                        30,
                        86_400));
        return new Snapshot(
                autoBackup,
                restore,
                hostReopen,
                clientReconnect,
                dedicatedRestore,
                updateCheckEnabled,
                JoinStatusNotificationMode.parse(
                        properties.getProperty("automation.joinStatusNotification.mode")));
    }

    static Properties toProperties(Snapshot snapshot) {
        Properties properties = new Properties();
        AutoBackup autoBackup = snapshot.autoBackup();
        if (autoBackup != null) {
            properties.setProperty(
                    "auto.currentWorld.intervalMinutes",
                    String.valueOf(autoBackup.intervalMinutes()));
        }
        properties.setProperty(
                "restore.countdownSeconds",
                String.valueOf(snapshot.restore().countdownSeconds()));

        HostReopen host = snapshot.hostReopen();
        properties.setProperty("lan.hostReopen.enabled", String.valueOf(host.enabled()));
        properties.setProperty("lan.hostReopen.retryCount", String.valueOf(host.retryCount()));
        properties.setProperty("lan.hostReopen.retryIntervalTicks", String.valueOf(host.retryIntervalTicks()));
        properties.setProperty("lan.hostReopen.allowRandomPortFallback",
                String.valueOf(host.allowRandomPortFallback()));

        ClientReconnect client = snapshot.clientReconnect();
        properties.setProperty("lan.clientReconnect.enabled", String.valueOf(client.enabled()));
        properties.setProperty("lan.clientReconnect.initialDelayTicks", String.valueOf(client.initialDelayTicks()));
        properties.setProperty("lan.clientReconnect.retryIntervalTicks", String.valueOf(client.retryIntervalTicks()));
        properties.setProperty("lan.clientReconnect.maxDurationTicks", String.valueOf(client.maxDurationTicks()));
        properties.setProperty("updateCheck.enabled", String.valueOf(snapshot.updateCheckEnabled()));
        properties.setProperty(
                "automation.joinStatusNotification.mode",
                snapshot.joinStatusNotificationMode().name());
        DedicatedRestore dedicated = snapshot.dedicatedRestore();
        properties.setProperty("dedicatedRestore.mode", dedicated.mode().name());
        properties.setProperty("dedicatedRestore.restartScript", dedicated.restartScript());
        properties.setProperty(
                "dedicatedRestore.sidecarStartTimeoutSeconds",
                String.valueOf(dedicated.sidecarStartTimeoutSeconds()));
        properties.setProperty(
                "dedicatedRestore.worldReleaseTimeoutSeconds",
                String.valueOf(dedicated.worldReleaseTimeoutSeconds()));
        properties.setProperty(
                "dedicatedRestore.operationTimeoutSeconds",
                String.valueOf(dedicated.operationTimeoutSeconds()));
        return properties;
    }

    private static boolean sameKnownValues(Properties source, Properties canonical) {
        if (source.size() != canonical.size()) {
            return false;
        }
        for (String key : canonical.stringPropertyNames()) {
            if (!Objects.equals(source.getProperty(key), canonical.getProperty(key))) {
                return false;
            }
        }
        return true;
    }

    private static boolean write(Path target, Snapshot snapshot) {
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            Files.createDirectories(target.getParent());
            try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                toProperties(snapshot).store(writer, "MineBackup 3 configuration");
            }
            try {
                Files.move(temporary, target,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException exception) {
            LOGGER.error("Failed to save MineBackup config", exception);
            return false;
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException exception) {
                LOGGER.debug("Failed to remove temporary MineBackup config", exception);
            }
        }
    }

    private static Path configPath() {
        return FabricLoader.getInstance().getConfigDir().resolve(CONFIG_FILE);
    }

    public static Path restartDirectory() {
        return FabricLoader.getInstance().getConfigDir().resolve("minebackup").resolve("restart");
    }

    public static Path worldAutomationDirectory() {
        return FabricLoader.getInstance().getConfigDir().resolve("minebackup").resolve("worlds");
    }

    static boolean migrateLegacyConfig(Path target) {
        Path legacy = target.resolveSibling(LEGACY_CONFIG_FILE);
        if (Files.exists(target) || !Files.isRegularFile(legacy)) {
            return false;
        }
        try {
            try {
                Files.move(legacy, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(legacy, target);
            }
            return true;
        } catch (IOException exception) {
            return false;
        }
    }

    static Snapshot defaults() {
        return new Snapshot(
                null,
                new Restore(RESTORE_COUNTDOWN_SECONDS_DEFAULT),
                new HostReopen(
                        HOST_REOPEN_ENABLED_DEFAULT,
                        HOST_REOPEN_RETRY_COUNT_DEFAULT,
                        HOST_REOPEN_RETRY_INTERVAL_TICKS_DEFAULT,
                        HOST_REOPEN_RANDOM_FALLBACK_DEFAULT),
                new ClientReconnect(
                        CLIENT_RECONNECT_ENABLED_DEFAULT,
                        CLIENT_RECONNECT_INITIAL_DELAY_TICKS_DEFAULT,
                        CLIENT_RECONNECT_RETRY_INTERVAL_TICKS_DEFAULT,
                        CLIENT_RECONNECT_MAX_DURATION_TICKS_DEFAULT),
                new DedicatedRestore(
                        DedicatedRestoreMode.SIDECAR,
                        "",
                        SIDECAR_START_TIMEOUT_SECONDS_DEFAULT,
                        WORLD_RELEASE_TIMEOUT_SECONDS_DEFAULT,
                        OPERATION_TIMEOUT_SECONDS_DEFAULT),
                UPDATE_CHECK_ENABLED_DEFAULT,
                JOIN_STATUS_NOTIFICATION_MODE_DEFAULT);
    }

    private static String first(Properties properties, String canonicalKey, String legacyKey) {
        String canonical = properties.getProperty(canonicalKey);
        return canonical != null ? canonical : properties.getProperty(legacyKey);
    }

    private static int parseInt(String value, int fallback, int minimum, int maximum) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Math.clamp(Integer.parseInt(value.trim()), minimum, maximum);
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private static boolean parseBoolean(String value, boolean fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return switch (value.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "true" -> true;
            case "false" -> false;
            default -> fallback;
        };
    }

    public record Snapshot(
            AutoBackup autoBackup,
            Restore restore,
            HostReopen hostReopen,
            ClientReconnect clientReconnect,
            DedicatedRestore dedicatedRestore,
            boolean updateCheckEnabled,
            JoinStatusNotificationMode joinStatusNotificationMode) {
        public Snapshot {
            Objects.requireNonNull(restore, "restore");
            Objects.requireNonNull(hostReopen, "hostReopen");
            Objects.requireNonNull(clientReconnect, "clientReconnect");
            Objects.requireNonNull(dedicatedRestore, "dedicatedRestore");
            Objects.requireNonNull(joinStatusNotificationMode, "joinStatusNotificationMode");
        }

        public Snapshot withAutoBackup(AutoBackup value) {
            return new Snapshot(
                    value,
                    restore,
                    hostReopen,
                    clientReconnect,
                    dedicatedRestore,
                    updateCheckEnabled,
                    joinStatusNotificationMode);
        }
    }

    public record AutoBackup(int intervalMinutes) {
        public AutoBackup {
            if (intervalMinutes < 1 || intervalMinutes > MAX_AUTO_BACKUP_INTERVAL_MINUTES) {
                throw new IllegalArgumentException("Automatic backup interval is outside the supported range");
            }
        }
    }

    public record Restore(int countdownSeconds) {
        public Restore {
            if (countdownSeconds < 0 || countdownSeconds > MAX_RESTORE_COUNTDOWN_SECONDS) {
                throw new IllegalArgumentException("Restore countdown is outside the supported range");
            }
        }
    }

    public record HostReopen(
            boolean enabled,
            int retryCount,
            int retryIntervalTicks,
            boolean allowRandomPortFallback) {
    }

    public record ClientReconnect(
            boolean enabled,
            int initialDelayTicks,
            int retryIntervalTicks,
            int maxDurationTicks) {
        public static boolean allowsFirstAttempt(int delay, int limit) {
            // Timeout is checked before decrementing the wait or attempting a connection.
            return limit > delay + 1;
        }
    }

    public enum JoinStatusNotificationMode {
        ALWAYS,
        ENABLED_ONLY,
        NEVER;

        static JoinStatusNotificationMode parse(String value) {
            if (value == null || value.isBlank()) {
                return JOIN_STATUS_NOTIFICATION_MODE_DEFAULT;
            }
            try {
                return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException exception) {
                return JOIN_STATUS_NOTIFICATION_MODE_DEFAULT;
            }
        }
    }

    public enum DedicatedRestoreMode {
        SIDECAR,
        DISABLED;

        static DedicatedRestoreMode parse(String value) {
            if (value == null || value.isBlank()) {
                return SIDECAR;
            }
            try {
                return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException exception) {
                return SIDECAR;
            }
        }
    }

    public record DedicatedRestore(
            DedicatedRestoreMode mode,
            String restartScript,
            int sidecarStartTimeoutSeconds,
            int worldReleaseTimeoutSeconds,
            int operationTimeoutSeconds) {
        public DedicatedRestore {
            Objects.requireNonNull(mode, "mode");
            restartScript = restartScript == null ? "" : restartScript.trim();
            if (sidecarStartTimeoutSeconds < 1
                    || worldReleaseTimeoutSeconds < 1
                    || operationTimeoutSeconds < 30) {
                throw new IllegalArgumentException("Dedicated restore timeouts are invalid");
            }
        }
    }
}
