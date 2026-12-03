package com.leafuke.minebackup.api.v2;

import java.util.Objects;
import java.util.Optional;

public record BranchCatalogRequest(String callerId, Optional<BranchTip> tip, boolean browseOnly) {
    public BranchCatalogRequest(String callerId, Optional<BranchTip> tip) {
        this(callerId, tip, false);
    }
    /** List branch identities without preparing checkout availability. */
    public static BranchCatalogRequest names(String callerId) {
        return new BranchCatalogRequest(callerId, Optional.empty(), true);
    }
    public BranchCatalogRequest {
        callerId = CallerId.normalize(callerId);
        Objects.requireNonNull(tip);
        if (browseOnly && tip.isPresent()) throw new IllegalArgumentException("A checkout preview needs its readiness assessment");
    }
    public static BranchCatalogRequest list(String callerId) {
        return new BranchCatalogRequest(callerId, Optional.empty());
    }
    public static BranchCatalogRequest preview(String callerId, BranchTip tip) {
        return new BranchCatalogRequest(callerId, Optional.of(tip));
    }
}
