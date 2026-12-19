package com.leafuke.minebackup.config;

import java.util.List;

/** Editable properties only. The file loader also uses these numeric limits. */
public enum ConfigField {
    UPDATE("updateCheck.enabled", Group.GENERAL, false, "false", "true"),
    JOIN("automation.joinStatusNotification.mode", Group.GENERAL, true, "ALWAYS", "ENABLED_ONLY", "NEVER"),
    COUNTDOWN("restore.countdownSeconds", Group.RESTORE, true, 0, 300),
    HOST("lan.hostReopen.enabled", Group.LAN, true, "false", "true"),
    FALLBACK("lan.hostReopen.allowRandomPortFallback", Group.LAN, true, "false", "true"),
    CLIENT("lan.clientReconnect.enabled", Group.LAN, false, "false", "true"),
    ATTEMPTS("lan.hostReopen.retryCount", Group.ADVANCED, true, 1, 30),
    HOST_WAIT("lan.hostReopen.retryIntervalTicks", Group.ADVANCED, true, 10, 200),
    DELAY("lan.clientReconnect.initialDelayTicks", Group.ADVANCED, false, 40, 600),
    RETRY("lan.clientReconnect.retryIntervalTicks", Group.ADVANCED, false, 20, 200),
    LIMIT("lan.clientReconnect.maxDurationTicks", Group.ADVANCED, false, 200, 7200);

    public enum Group { GENERAL, RESTORE, LAN, ADVANCED }
    public final String key;
    public final Group group;
    public final boolean hostOnly;
    public final int min;
    public final int max;
    public final List<String> choices;

    ConfigField(String key, Group group, boolean hostOnly, String... choices) {
        this(key, group, hostOnly, 0, 0, choices);
    }

    ConfigField(String key, Group group, boolean hostOnly, int min, int max, String... choices) {
        this.key = key;
        this.group = group;
        this.hostOnly = hostOnly;
        this.min = min;
        this.max = max;
        this.choices = List.of(choices);
    }

    public String normalize(String raw) {
        if (!choices.isEmpty()) return choices.contains(raw) ? raw : null;
        try {
            int value = Integer.parseInt(raw.strip());
            return value >= min && value <= max ? Integer.toString(value) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
