package com.leafuke.minebackup.api.v2;

import java.util.Objects;
import java.util.UUID;

public record BranchTip(BranchRef branch, UUID updateId) {
    public BranchTip {
        Objects.requireNonNull(branch);
        Objects.requireNonNull(updateId);
    }
}
