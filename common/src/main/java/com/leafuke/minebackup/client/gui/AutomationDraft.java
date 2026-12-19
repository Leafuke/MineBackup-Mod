package com.leafuke.minebackup.client.gui;

import com.leafuke.minebackup.config.Config;
import com.leafuke.minebackup.config.WorldAutomationConfigStore.Mode;
import com.leafuke.minebackup.config.WorldAutomationConfigStore.Settings;
import com.leafuke.minebackup.runtime.WorldAutomationEdit;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Optional;

/** Independent of widget APIs. Keeps the original edit token until the next successful read. */
final class AutomationDraft {
    WorldAutomationEdit base;
    Mode mode = Mode.OFF;
    String minutes = "30";
    boolean stale;

    boolean accept(WorldAutomationEdit state) {
        stale = state.status() != WorldAutomationEdit.Status.OK;
        if (stale) return false;
        base = state;
        mode = state.settings().mode();
        minutes = mode == Mode.OFF ? "30" : Integer.toString(state.settings().intervalMinutes());
        return true;
    }

    Optional<String> nextRun() {
        return base.nextRun().map(time -> DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
                .withZone(ZoneId.systemDefault()).format(time));
    }

    void cycle() {
        Mode[] modes = Mode.values();
        mode = modes[(mode.ordinal() + 1) % modes.length];
    }

    void reset() {
        mode = Mode.OFF;
        minutes = "30";
    }

    Settings target() {
        if (mode == Mode.OFF) return Settings.off();
        try {
            int n = Integer.parseInt(minutes.strip());
            return n >= 1 && n <= Config.MAX_AUTO_BACKUP_INTERVAL_MINUTES ? new Settings(mode, n) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    boolean dirty() { return base != null && !base.settings().equals(target()); }
    boolean canSave() { return base != null && !stale && target() != null; }
}
