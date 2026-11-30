package com.leafuke.minebackup.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.leafuke.minebackup.config.Config.EditStatus.*;
import static com.leafuke.minebackup.config.ConfigField.*;

class ConfigEditTest {
    @TempDir Path directory;

    @Test void failedReadRequiresRecoveryAndPreservesHiddenFields() throws Exception {
        Path path = directory.resolve("minebackup.properties");
        Files.writeString(path, "invalid=\\uZZZZ\n");
        ConfigDraft draft = new ConfigDraft(Config.load(path));
        draft.set(JOIN, "NEVER");
        String good = "dedicatedRestore.restartScript=启动.bat\nlan.hostReopen.retryCount=19\n";
        Files.writeString(path, good);
        assertEquals(READ_FAILED, Config.commit(path, draft, true).status());
        assertEquals(good, Files.readString(path));
        assertTrue(Config.recoverForEditing(path));
        assertEquals(good, Files.readString(path));
        draft.rebase(Config.get());
        assertEquals(SAVED, Config.commit(path, draft, true).status());
        var restored = Config.load(path);
        assertEquals("启动.bat", restored.dedicatedRestore().restartScript());
        assertEquals(19, restored.hostReopen().retryCount());
        assertEquals(Config.JoinStatusNotificationMode.NEVER, restored.joinStatusNotificationMode());
    }

    @Test void commitsMergeIndependentFieldsAndProtectSameFieldAndScope() {
        Path path = directory.resolve("config.properties");
        var base = Config.load(path);
        var first = new ConfigDraft(base);
        first.set(COUNTDOWN, "20");
        assertEquals(FORBIDDEN, Config.commit(path, first, false).status());
        assertEquals(SAVED, Config.commit(path, first, true).status());
        var second = new ConfigDraft(base);
        second.set(UPDATE, "false");
        assertEquals(SAVED, Config.commit(path, second, false).status());
        assertEquals(NO_CHANGES, Config.commit(path, first, true).status());
        first.set(COUNTDOWN, "30");
        assertEquals(CONFLICT, Config.commit(path, first, true).status());
        assertFalse(Config.get().updateCheckEnabled());
        assertEquals(20, Config.get().restore().countdownSeconds());
        assertEquals("30", first.value(COUNTDOWN));
    }

    @Test void failedWriteAndInvalidValuesLeaveSnapshotAndDraftIntact() throws Exception {
        Path path = directory.resolve("minebackup.properties");
        var base = Config.load(path);
        var draft = new ConfigDraft(base);
        for (var raw : new String[]{"", "x", "-1", "301", "9999999999999999999"}) {
            draft.set(COUNTDOWN, raw);
            assertEquals(INVALID, Config.commit(path, draft, true).status());
        }
        draft.set(COUNTDOWN, "300");
        Path blocked = directory.resolve("blocked");
        Files.writeString(blocked, "regular file");
        assertEquals(IO_FAILED, Config.commit(blocked.resolve("config"), draft, true).status());
        assertSame(base, Config.get());
        assertEquals("300", draft.value(COUNTDOWN));
        assertEquals(SAVED, Config.commit(path, draft, true).status());
    }

    @Test void staleDraftCannotReintroduceMigratedInterval() throws Exception {
        Path path = directory.resolve("minebackup.properties");
        Files.writeString(path, "auto.currentWorld.intervalMinutes=40\n");
        var draft = new ConfigDraft(Config.load(path));
        draft.set(UPDATE, "false");
        Files.writeString(path, "updateCheck.enabled=true\n");
        Config.load(path);
        assertEquals(SAVED, Config.commit(path, draft, true).status());
        assertFalse(Files.readString(path).contains("auto.currentWorld.intervalMinutes"));
    }
}
