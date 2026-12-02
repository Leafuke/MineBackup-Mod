package com.leafuke.minebackup.api.v2;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public record BranchCatalogResult(String project, String source, String activeName,
                                  Optional<UUID> activeBranchId, Optional<UUID> activeUpdateId,
                                  List<BranchEntry> entries, Optional<OperationFailure> failure) {
    public BranchCatalogResult {
        entries = List.copyOf(entries);
    }
    public static BranchCatalogResult failed(OperationFailure failure) {
        return new BranchCatalogResult("", "", "", Optional.empty(), Optional.empty(), List.of(), Optional.of(failure));
    }
}
