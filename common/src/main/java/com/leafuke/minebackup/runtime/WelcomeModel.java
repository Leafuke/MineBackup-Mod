package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.api.v2.CurrentWorldAutomationMode;
import com.leafuke.minebackup.api.v2.CurrentWorldAutomationState;
import com.leafuke.minebackup.config.Config.JoinStatusNotificationMode;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;

/** No game types. UI adapters supply translated components and native chat events. */
record WelcomeModel(String key, String modeKey, long minutes, Optional<String> next, List<Button> buttons) {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    record Button(String name, String command, boolean run) {}

    static Optional<WelcomeModel> of(CurrentWorldAutomationState state,
            JoinStatusNotificationMode preference, boolean manage) {
        boolean off = state.mode() == CurrentWorldAutomationMode.OFF;
        if (!state.currentWorldAvailable() || preference == JoinStatusNotificationMode.NEVER
                || off && preference == JoinStatusNotificationMode.ENABLED_ONLY) return Optional.empty();
        boolean backup = state.mode() == CurrentWorldAutomationMode.BACKUP;
        var buttons = !manage ? List.<Button>of() : off
                ? List.of(new Button("enable", "/mb auto start ", false))
                : List.of(new Button("disable", "/mb auto stop", true),
                          new Button("config", "/mb auto start ", false));
        return Optional.of(new WelcomeModel(
                "minebackup.message.auto.welcome." + (off ? "disabled" : backup ? "enabled" : "remind"),
                off ? "" : "minebackup.message.auto.mode." + (backup ? "backup" : "remind"),
                off ? 0 : state.interval().orElseThrow().toMinutes(),
                state.nextRun().map(TIME::format), buttons));
    }
}
