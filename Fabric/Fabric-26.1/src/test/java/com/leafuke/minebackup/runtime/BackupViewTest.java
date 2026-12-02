package com.leafuke.minebackup.runtime;

import com.google.gson.JsonArray;
import com.leafuke.minebackup.api.v2.*;
import com.leafuke.minebackup.interop.*;
import java.io.IOException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static com.leafuke.minebackup.interop.InteropWire.object;
import static org.junit.jupiter.api.Assertions.*;

class BackupViewTest {
    private final UUID domain = UUID.randomUUID(), branch = UUID.randomUUID();
    private final InteropClient.Binding binding = new InteropClient.Binding(null, new InteropClient.Choice(
            new InteropFiles.Endpoint("folderrewind", domain, UUID.randomUUID(), "test"), "project/world", "world", "World", Set.of()), UUID.randomUUID());

    @Test void branchScopeAndPayloadAvailabilityStayAttachedToEachRef() throws IOException {
        var rows = new JsonArray();
        rows.add(object("activeBranch",branch,"activeName","main","branchId",branch,"name","main","divergent",true,"revision","r1"));
        rows.add(object("backupRef","abc","label","file","local",false));
        var view = BackupViews.parse(binding,true,Optional.empty(),rows);
        assertTrue(view.divergent());
        assertFalse(view.entries().getFirst().local());
        assertEquals(new BackupReference(domain,"project/world",BackupId.of("abc")), view.entries().getFirst().reference());
        assertThrows(IOException.class, () -> BackupViews.parse(binding,true,Optional.of(new BranchRef(domain,"project/world",UUID.randomUUID())),rows));
    }

    @Test void cloudReceiptRequiresTheSelectedBackupAndCannotRequestWorldActions() throws IOException {
        var raw = object("operationId",UUID.randomUUID(),"kind","cloudUpload","targetRef","project/world","state","finished","rev",2,
                "result",object("backupRef","abc","archive","uploaded","metadata","partial","index","disabled","outcome","succeeded"));
        var snap = InteropSnapshot.parse(raw);
        assertEquals(CloudOperationResult.Publication.PARTIAL, CloudOperations.result(snap,null).upload().orElseThrow().metadata());
        assertThrows(IOException.class, () -> CloudOperations.result(snap,new BackupReference(domain,"project/world",BackupId.of("different"))));
        raw.add("step",object("kind","saveAndFreeze"));
        assertThrows(IOException.class, () -> InteropSnapshot.parse(raw));
    }
}
