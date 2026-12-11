package com.leafuke.minebackup.runtime;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.leafuke.minebackup.api.v2.*;
import com.leafuke.minebackup.interop.InteropClient;
import com.leafuke.minebackup.interop.InteropWire;
import com.leafuke.minebackup.knotlink.KnotLinkCommunicationException;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;

final class BackupViews {
    static CompletableFuture<BackupView> read(InteropRequests gateway, Optional<BranchRef> branch) {
        var client = gateway.client();
        var b = client.binding();
        if (b == null) return CompletableFuture.completedFuture(BackupView.failed(gateway.unavailableBackup()));
        var filtered = b.choice().capabilities().contains("branchBackupCatalog");
        if (b.id() == null || branch.isPresent() && (!filtered || !BranchCatalog.matches(branch.get(), b)))
            return CompletableFuture.completedFuture(BackupView.failed(new OperationFailure(
                    OperationFailure.Code.BACKEND_REJECTED, "stale_binding")));
        var request = InteropWire.object("targetRef", b.choice().target());
        if (filtered) {
            request.addProperty("sessionId", b.world().session().toString());
            request.addProperty("bindingId", b.id().toString());
            branch.ifPresent(ref -> request.addProperty("branchId", ref.branchId().toString()));
        }
        return client.catalog(b, filtered ? "branchBackups" : "backups", request).handle((rows, error) -> {
            if (error != null) return BackupView.failed(KnotLinkCommunicationException.failure(error));
            try {
                if (client.binding() != b) throw new InteropWire.Rejection("stale_binding");
                return parse(b, filtered, branch, rows);
            } catch (IOException | RuntimeException ex) {
                return BackupView.failed(KnotLinkCommunicationException.failure(ex));
            }
        });
    }

    private static Optional<BackupView.Branch> branch(InteropClient.Binding b, JsonObject header, String id, String name) throws IOException {
        if (header.get(id) == null || header.get(id).isJsonNull()) return Optional.empty();
        return Optional.of(new BackupView.Branch(new BranchRef(b.endpoint().domain(), b.choice().target(),
                InteropWire.uuid(header, id)), InteropWire.string(header, name)));
    }

    static BackupView parse(InteropClient.Binding b, boolean filtered, Optional<BranchRef> requested, JsonArray rows) throws IOException {
        Optional<BackupView.Branch> active = Optional.empty(), viewed = Optional.empty();
        String revision = "";
        boolean divergent = false;
        var scope = b.endpoint().product().equals("folderrewind") ? BackupView.Scope.ALL_BRANCHES : BackupView.Scope.FLAT;
        if (filtered) {
            var header = rows.get(0).getAsJsonObject();
            active = branch(b, header, "activeBranch", "activeName");
            viewed = branch(b, header, "branchId", "name");
            if (!viewed.map(BackupView.Branch::reference).equals(requested.isPresent() ? requested : active.map(BackupView.Branch::reference)))
                throw new IOException("wrong_branch");
            revision = InteropWire.string(header, "revision");
            divergent = InteropWire.bool(header, "divergent");
            scope = BackupView.Scope.BRANCH;
        }
        var entries = new ArrayList<BackupView.Entry>();
        var seen = new HashSet<BackupId>();
        for (int i = filtered ? 1 : 0; i < rows.size(); i++) {
            var row = rows.get(i).getAsJsonObject();
            var detail = BackupCatalogParser.detail(row);
            if (!seen.add(detail.backupId())) {
                if (filtered) throw new IOException("duplicate_backup");
                continue; // Older FolderRewind source catalogs may repeat a version reused by several checkpoints.
            }
            boolean local = !row.has("local") || InteropWire.bool(row, "local");
            boolean cloudRestorable = b.choice().capabilities().contains("restoreCloud")
                    && row.has("cloudRestorable") && InteropWire.bool(row, "cloudRestorable");
            entries.add(new BackupView.Entry(new BackupReference(b.endpoint().domain(), b.choice().target(), detail.backupId()),
                    detail, local, row.has("ready") ? InteropWire.bool(row, "ready") : local, cloudRestorable));
        }
        return new BackupView(scope, active, viewed, divergent, revision, entries, Optional.empty());
    }
}
