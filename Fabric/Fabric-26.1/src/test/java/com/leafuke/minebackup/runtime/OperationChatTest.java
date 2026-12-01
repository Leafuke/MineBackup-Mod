package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.api.v2.MessageSlot;
import com.leafuke.minebackup.api.v2.MessageTemplate;
import com.leafuke.minebackup.api.v2.OperationPresentation;
import com.leafuke.minebackup.interop.InteropSnapshot;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static com.leafuke.minebackup.interop.InteropWire.object;
import static org.junit.jupiter.api.Assertions.*;

class OperationChatTest {
    private final UUID id = UUID.randomUUID();
    private final List<Component> received = new ArrayList<>();

    private OperationChat chat(String caller, OperationPresentation presentation) {
        return new OperationChat(id, null, "target", Component.literal("Meadow"), "", presentation, caller,
                new FeedbackRouter(() -> null), (text, attention) -> received.add(text));
    }

    private InteropSnapshot snapshot(String state, String effect) throws Exception {
        var data = object("operationId", id, "kind", "backup", "targetRef", "target", "rev", 1, "state", state);
        if (effect != null) {
            var result = object("outcome", "succeeded", "effect", effect);
            if (effect.equals("created")) result.addProperty("backupRef", "version-78");
            data.add("result", result);
        }
        return InteropSnapshot.parse(data);
    }

    private static TranslatableContents translated(Component component) {
        return assertInstanceOf(TranslatableContents.class, component.getContents());
    }

    @Test void duplicateReceiptsAndLateNameProduceOneStartAndOneResult() throws Exception {
        var chat = chat("minebackup:console", OperationPresentation.defaults());
        var name = new CompletableFuture<String>();
        var done = snapshot("finished", "created");
        chat.observe(snapshot("queued", null), unused -> fail());
        chat.observe(snapshot("running", null), unused -> fail());
        chat.observe(done, exact -> { assertEquals("version-78", exact); return name; });
        chat.observe(done, unused -> fail());
        assertEquals(1, received.size());
        name.complete("Meadow before the raid.7z");
        var message = translated(received.getLast());
        assertEquals("minebackup.broadcast.backup.success", message.getKey());
        assertEquals("Meadow before the raid.7z", ((Component) message.getArgs()[1]).getString());
        assertEquals(2, received.size());
    }

    @Test void automaticBackupUsesExplicitIdFallbackAndOmitsProgress() throws Exception {
        var chat = chat("minebackup:auto", OperationPresentation.defaults());
        chat.observe(snapshot("queued", null), unused -> fail());
        chat.released(true);
        chat.observe(snapshot("finished", "created"), ref -> CompletableFuture.completedFuture(""));
        assertEquals(1, received.size());
        var idText = translated((Component) translated(received.getFirst()).getArgs()[1]);
        assertEquals("minebackup.message.backup_ref", idText.getKey());
        assertEquals("version-78", idText.getArgs()[0]);
    }

    @Test void uncertaintyCanResolveAndNoChangesUsesItsOwnTemplate() throws Exception {
        var presentation = OperationPresentation.defaults().withTemplate(MessageSlot.BACKUP_NO_CHANGES,
                new MessageTemplate("example.unchanged", Optional.of("No changes in %s")));
        var chat = chat("addon:test", presentation);
        chat.unknown(false);
        chat.observe(snapshot("unresolved", null), unused -> fail());
        chat.observe(snapshot("finished", "unchanged"), unused -> fail());
        assertEquals(2, received.size());
        assertEquals("minebackup.broadcast.backup.notice", translated(received.getFirst()).getKey());
        assertEquals("No changes in Meadow", received.getLast().getString());
    }

    @Test void laterRestoreFollowUpDoesNotRepeatTheFileResult() throws Exception {
        var presentation = OperationPresentation.defaults().withTemplate(MessageSlot.RESTORE_FAILED,
                new MessageTemplate("example.restore.failure", Optional.of("%s / %s / %s")));
        var chat = chat("minebackup:console", presentation);
        var data = object("operationId", id, "kind", "restore", "targetRef", "world", "rev", 3,
                "state", "finished", "disk", "committed", "recoveryPending", false, "reopen", "eligible",
                "followUp", "waiting", "result", object("outcome", "succeeded", "backupRef", "exact"));
        chat.observe(InteropSnapshot.parse(data), unused -> fail());
        data.addProperty("followUp", "openFailed");
        var update = InteropSnapshot.parse(data);
        chat.observe(update, unused -> fail());
        chat.observe(update, unused -> fail());
        assertEquals(2, received.size());
        assertEquals("minebackup.broadcast.restore.success", translated(received.getFirst()).getKey());
        var failure = translated(received.getLast());
        assertEquals("example.restore.failure", failure.getKey());
        assertEquals("exact", ((Component) failure.getArgs()[1]).getString());
        assertEquals(3, failure.getArgs().length);
    }

    @Test void callerManagedDoesNotLookUpNamesOrDeliverLateWarnings() throws Exception {
        var chat = chat("addon:test", OperationPresentation.callerManaged());
        chat.observe(snapshot("running", null), unused -> fail());
        chat.released(false);
        chat.unknown(false);
        chat.observe(snapshot("finished", "created"), unused -> fail());
        assertTrue(received.isEmpty());
    }
}
