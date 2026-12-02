package com.leafuke.minebackup.api.v2;

import java.util.Objects;
import java.util.Optional;

public record BranchCatalogRequest(String callerId, Optional<BranchTip> tip) {
    public BranchCatalogRequest {
        callerId = CallerId.normalize(callerId);
        Objects.requireNonNull(tip);
    }
    public static BranchCatalogRequest list(String callerId) {
        return new BranchCatalogRequest(callerId, Optional.empty());
    }
    public static BranchCatalogRequest preview(String callerId, BranchTip tip) {
        return new BranchCatalogRequest(callerId, Optional.of(tip));
    }
}
