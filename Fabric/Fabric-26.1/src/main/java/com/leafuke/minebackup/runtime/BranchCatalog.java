package com.leafuke.minebackup.runtime;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.leafuke.minebackup.api.v2.*;
import com.leafuke.minebackup.interop.InteropClient;
import com.leafuke.minebackup.interop.InteropWire;
import com.leafuke.minebackup.knotlink.KnotLinkCommunicationException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

final class BranchCatalog {
    static OperationFailure unavailable(InteropRequests gateway, InteropClient.Binding binding) {
        return unavailable(gateway, binding, false);
    }

    private static OperationFailure unavailable(InteropRequests gateway, InteropClient.Binding binding, boolean browsing) {
        if (binding == null) return gateway.unavailableBackup();
        if (binding.id() == null) return new OperationFailure(OperationFailure.Code.BACKEND_REJECTED, "target_not_found");
        if (!binding.choice().scope().equals("world"))
            return new OperationFailure(OperationFailure.Code.BACKEND_REJECTED, "branch_direct_source_required");
        if (!binding.choice().capabilities().contains("branchCheckout") && !(browsing && binding.choice().capabilities().contains("branchBackupCatalog")))
            return new OperationFailure(OperationFailure.Code.UNSUPPORTED, "unsupported_option");
        return null;
    }

    static boolean matches(BranchRef ref, InteropClient.Binding binding) {
        return ref.domainId().equals(binding.endpoint().domain()) && ref.targetRef().equals(binding.choice().target());
    }

    static CompletableFuture<BranchCatalogResult> read(InteropRequests gateway, BranchCatalogRequest request) {
        var client = gateway.client();
        var b = client.binding();
        var failure = unavailable(gateway, b, request.tip().isEmpty());
        if (failure != null) return CompletableFuture.completedFuture(BranchCatalogResult.failed(failure));
        var filter = InteropWire.object("sessionId", b.world().session(), "bindingId", b.id(), "targetRef", b.choice().target());
        filter.addProperty("limit", 12);
        if (request.tip().isEmpty() && b.choice().capabilities().contains("branchBackupCatalog")
                && (request.browseOnly() || !b.choice().capabilities().contains("branchCheckout")))
            filter.addProperty("browseOnly", true);
        if (request.tip().isPresent()) {
            var tip = request.tip().get();
            if (!matches(tip.branch(), b)) return CompletableFuture.completedFuture(BranchCatalogResult.failed(
                    new OperationFailure(OperationFailure.Code.BACKEND_REJECTED, "stale_branch")));
            filter.addProperty("branchId", tip.branch().branchId().toString());
            filter.addProperty("updateId", tip.updateId().toString());
        }
        return client.catalog(b, request.tip().isPresent() ? "branch" : "branches", filter).handle((rows, error) -> {
            if (error != null) return BranchCatalogResult.failed(KnotLinkCommunicationException.failure(error));
            try {
                var result = parse(b, rows, request);
                if (client.binding() != b) throw new InteropWire.Rejection("stale_binding");
                return result;
            } catch (InteropWire.Rejection stale) {
                return BranchCatalogResult.failed(KnotLinkCommunicationException.failure(stale));
            } catch (IOException | RuntimeException invalid) {
                return BranchCatalogResult.failed(new OperationFailure(OperationFailure.Code.PROTOCOL_ERROR, "invalid_message"));
            }
        });
    }

    private static Optional<UUID> id(JsonObject row, String field) throws IOException {
        return row.has(field) && !row.get(field).isJsonNull() ? Optional.of(InteropWire.uuid(row, field)) : Optional.empty();
    }

    private static BranchCatalogResult parse(InteropClient.Binding b, JsonArray rows, BranchCatalogRequest request) throws IOException {
        var header = rows.get(0).getAsJsonObject();
        var entries = new ArrayList<BranchEntry>();
        var seen = new java.util.HashSet<UUID>();
        for (int i = 1; i < rows.size(); i++) {
            var row = rows.get(i).getAsJsonObject();
            var ref = new BranchRef(b.endpoint().domain(), b.choice().target(), InteropWire.uuid(row, "branchId"));
            if (!seen.add(ref.branchId())) throw new IOException("duplicate_branch");
            var tip = id(row, "updateId").map(update -> new BranchTip(ref, update));
            var state = BranchEntry.State.valueOf(InteropWire.string(row, "state").toUpperCase(Locale.ROOT));
            var version = id(row, "versionId");
            boolean switchable = state == BranchEntry.State.READY || state == BranchEntry.State.PREPARE_REQUIRED;
            if (switchable && (tip.isEmpty() || version.isEmpty())) throw new IOException("incomplete_branch");
            Optional<BranchSelection> selection = Optional.empty();
            if (request.tip().isPresent()) {
                if (!request.tip().equals(tip)) throw new IOException("wrong_branch");
                if (switchable || state == BranchEntry.State.ALREADY_CURRENT)
                    selection = Optional.of(new BranchSelection(tip.orElseThrow(), b.world().session(), b.id(), InteropWire.string(row, "preview")));
            }
            entries.add(new BranchEntry(ref, InteropWire.string(row, "name"), state, tip,
                    id(row, "checkpointId"), version, selection));
        }
        if (request.tip().isPresent() && entries.size() != 1) throw new IOException("missing_branch");
        return new BranchCatalogResult(InteropWire.string(header,"project"), InteropWire.string(header,"source"),
                header.has("activeName") && !header.get("activeName").isJsonNull() ? header.get("activeName").getAsString() : "",
                id(header,"activeBranch"), id(header,"activeUpdate"), entries, Optional.empty());
    }
}
