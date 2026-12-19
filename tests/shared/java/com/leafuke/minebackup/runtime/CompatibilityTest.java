package com.leafuke.minebackup.runtime;

import com.google.gson.JsonArray;
import com.leafuke.minebackup.api.v2.*;
import com.leafuke.minebackup.config.Config.JoinStatusNotificationMode;
import com.leafuke.minebackup.interop.InteropClient;
import com.leafuke.minebackup.interop.InteropFiles;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import static com.leafuke.minebackup.interop.InteropWire.object;
import static org.junit.jupiter.api.Assertions.*;

class CompatibilityTest {
    @Test void joinPolicyDoesNotDependOnTheLoader() {
        for (var pref : JoinStatusNotificationMode.values()) {
            assertTrue(WelcomeModel.of(CurrentWorldAutomationState.unavailable(), pref, true).isEmpty());
            for (var mode : CurrentWorldAutomationMode.values()) {
                boolean off = mode == CurrentWorldAutomationMode.OFF;
                var state = new CurrentWorldAutomationState(true, Optional.of("world"), mode,
                        off ? Optional.empty() : Optional.of(Duration.ofMinutes(30)), Optional.empty());
                var model = WelcomeModel.of(state, pref, true);
                assertEquals(pref == JoinStatusNotificationMode.ALWAYS
                        || !off && pref == JoinStatusNotificationMode.ENABLED_ONLY, model.isPresent());
                model.ifPresent(message -> {
                    assertEquals(off ? 1 : 2, message.buttons().size());
                    assertTrue(WelcomeModel.of(state, pref, false).orElseThrow().buttons().isEmpty());
                    assertEquals(off ? "/mb auto start " : "/mb auto stop", message.buttons().get(0).command());
                });
            }
        }
    }

    @Test void cosmeticErrorsDoNotEscapeTheGameThreadCallback() {
        assertDoesNotThrow(() -> OptionalFeedback.run("join", () -> { throw new NoSuchMethodError(); }));
        assertDoesNotThrow(() -> OptionalFeedback.run("reminder", () -> { throw new IllegalStateException(); }));
        assertThrows(AssertionError.class, () -> OptionalFeedback.run("test", () -> { throw new AssertionError(); }));
    }

    @Test void downloadingRequiresBothTheBoundBackendAndTheSelectedRow() throws Exception {
        var endpoint = new InteropFiles.Endpoint("folderrewind", UUID.randomUUID(), UUID.randomUUID(), "test");
        for (var environment : List.of("integrated", "dedicated")) {
            var world = new InteropClient.World(UUID.randomUUID(), Path.of("world"), environment);
            for (var caps : List.of(Set.of("restoreCloud", "restoreIntegrated"), Set.of("restoreIntegrated"),
                    Set.of("restoreCloud", "restoreSidecar"), Set.of("restoreSidecar"))) {
                var choice = new InteropClient.Choice(endpoint, "target", "world", "World", caps);
                var binding = new InteropClient.Binding(world, choice, UUID.randomUUID());
                boolean expected = caps.contains("restoreCloud") && caps.contains(
                        environment.equals("dedicated") ? "restoreSidecar" : "restoreIntegrated");
                assertEquals(expected, binding.canDownloadRestore());
                assertFalse(new InteropClient.Binding(world, choice, null).canDownloadRestore());
                var projection = InteropRequests.projectCapabilities(new InteropClient.CapabilitySnapshot(
                        choice, true, 1, "", binding.canDownloadRestore()));
                assertEquals(expected, projection.commands().get("RESTORE").parameters().containsKey("allow_cloud_download"));
                var rows = new JsonArray();
                rows.add(object("backupRef", "one", "local", false, "cloudRestorable", true));
                rows.add(object("backupRef", "two", "local", false));
                var view = BackupViews.parse(binding, false, Optional.empty(), rows);
                assertEquals(expected, view.entries().get(0).cloudRestorable());
                assertFalse(view.entries().get(1).cloudRestorable());
                assertFalse(view.entries().get(0).ready());
                var e = view.entries().get(0);
                assertFalse(new BackupView.Entry(e.reference(), e.detail(), false, false).cloudRestorable());
            }
        }
        assertTrue(InteropRequests.options(Map.of("allow_cloud_download", "true")).get("allowCloudDownload").getAsBoolean());
        assertThrows(IllegalArgumentException.class,
                () -> InteropRequests.options(Map.of("allow_cloud_download", "false")));
    }
}
