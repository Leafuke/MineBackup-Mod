package com.leafuke.minebackup.api.v2;

import java.util.Objects;
import java.util.UUID;

/** Persistent identity within one backend domain and managed source. */
public record BranchRef(UUID domainId, String targetRef, UUID branchId) {
    public BranchRef {
        Objects.requireNonNull(domainId);
        Objects.requireNonNull(branchId);
        if (Objects.requireNonNull(targetRef).isBlank()) throw new IllegalArgumentException("Empty target reference");
    }
}
