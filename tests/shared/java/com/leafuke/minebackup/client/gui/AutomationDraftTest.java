package com.leafuke.minebackup.client.gui;

import com.leafuke.minebackup.config.WorldAutomationConfigStore.*;
import com.leafuke.minebackup.runtime.WorldAutomationEdit;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AutomationDraftTest {
    @Test void invalidAndStaleDraftsCannotOverwriteAnotherSession() {
        var draft = new AutomationDraft();
        assertFalse(draft.canSave());
        var initial = new WorldAutomationEdit(WorldAutomationEdit.Status.OK, 1L, null,
                new Settings(Mode.BACKUP, 20), 4L, Optional.empty());
        assertTrue(draft.accept(initial));
        assertFalse(draft.dirty());
        draft.minutes = "0";
        assertFalse(draft.canSave());
        draft.reset();
        assertTrue(draft.dirty());
        assertTrue(draft.canSave());
        assertFalse(draft.accept(new WorldAutomationEdit(WorldAutomationEdit.Status.CONFLICT,
                -1L, null, null, -1L, Optional.empty())));
        assertSame(initial, draft.base);
        assertFalse(draft.canSave());
    }
}
