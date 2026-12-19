package com.leafuke.minebackup.api.v2;

import java.util.Objects;
import java.util.UUID;
import java.util.Optional;

public record BranchEntry(BranchRef branch, String name, State state, Optional<BranchTip> tip,
                          Optional<UUID> checkpointId, Optional<UUID> versionId, Optional<BranchSelection> selection) {
    public enum State {
        AVAILABLE, READY, PREPARE_REQUIRED, ALREADY_CURRENT, MULTIPLE_TIPS, EMPTY_BRANCH, BRANCH_UNAVAILABLE,
        STALE_BRANCH, PLUGIN_UNAVAILABLE, BRANCH_MAPPING_REQUIRED, WORKING_STATE_CONFLICT
    }
    public BranchEntry {
        Objects.requireNonNull(branch);
        Objects.requireNonNull(name);
        Objects.requireNonNull(state);
        Objects.requireNonNull(tip);
        Objects.requireNonNull(checkpointId);
        Objects.requireNonNull(versionId);
        Objects.requireNonNull(selection);
    }
}
