package com.leafuke.minebackup.command;

import com.leafuke.minebackup.api.v2.BackupView;
import com.leafuke.minebackup.interop.InteropClient;
import com.leafuke.minebackup.interop.InteropFiles;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BackupActionsTest {
    @Test void onlyRestoreCanSuggestCloudRowsAndOnlyAnExplicitSelectionOptsIn() {
        var cloud = new BackupView.Entry(null, null, false, false, true);
        assertTrue(BackupActions.selectable(cloud, CommandCapability.RESTORE));
        assertFalse(BackupActions.selectable(cloud, CommandCapability.CLOUD_UPLOAD));
        var endpoint = new InteropFiles.Endpoint("folderrewind", UUID.randomUUID(), UUID.randomUUID(), "test");
        var choice = new InteropClient.Choice(endpoint, "target", "world", "W",
                Set.of("restoreCloud", "restoreIntegrated"));
        var binding = new InteropClient.Binding(new InteropClient.World(UUID.randomUUID(), Path.of("W"), "integrated"),
                choice, UUID.randomUUID());
        assertEquals("true", BackupActions.restore("test", "abc", binding).parameters().get("allow_cloud_download"));
        assertTrue(BackupActions.restore("test", "", binding).parameters().isEmpty());
        assertTrue(BackupActions.restore("test", "abc", null).parameters().isEmpty());
    }
}
