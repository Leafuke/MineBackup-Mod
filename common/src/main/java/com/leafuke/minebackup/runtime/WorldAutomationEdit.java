package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.config.WorldAutomationConfigStore.Settings;
import com.leafuke.minebackup.config.WorldIdentity;
import java.time.Instant;
import java.util.Optional;

/** Internal editor snapshot. The next deadline is display-only. */
public record WorldAutomationEdit(Status status, long session, WorldIdentity world, Settings settings,
                                  long restoreGeneration, Optional<Instant> nextRun) {
    public enum Status { OK, CONTEXT_CHANGED, CONFLICT, FORBIDDEN, IO_FAILED }

    static WorldAutomationEdit failed(Status status) {
        return new WorldAutomationEdit(status, -1, null, null, -1, Optional.empty());
    }
}
