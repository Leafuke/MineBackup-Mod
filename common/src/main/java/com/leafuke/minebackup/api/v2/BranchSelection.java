package com.leafuke.minebackup.api.v2;

import java.util.Objects;
import java.util.UUID;

/** A preview for the originating game session, binding and workspace revision. */
public record BranchSelection(BranchTip tip, UUID sessionId, UUID bindingId, String preview) {
    public BranchSelection {
        Objects.requireNonNull(tip);
        Objects.requireNonNull(sessionId);
        Objects.requireNonNull(bindingId);
        if (Objects.requireNonNull(preview).isBlank()) throw new IllegalArgumentException("Empty checkout preview");
    }
}
