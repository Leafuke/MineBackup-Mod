package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.api.v2.*;
import com.leafuke.minebackup.interop.InteropBindingFixture;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class PreparedRestoreTest {
    @TempDir Path temporary;

    @Test void idIsReservedBeforeSubmissionAndSurvivesRejection() {
        var scheduler = new ManualScheduler();
        var operations = new CurrentWorldOperationCoordinator(request -> {
            throw new AssertionError("Countdown must not write to backend");
        }, scheduler, () -> true, () -> false, () -> 10,
                new CurrentWorldOperationCoordinator.CountdownListener() {
                    public void onStarted(InternalRestoreHandle h, int seconds) {}
                    public void onTick(InternalRestoreHandle h, int seconds) {}
                    public void onConfirmed(InternalRestoreHandle h) {}
                    public void onCancelled(InternalRestoreHandle h) {}
                    public void onSubmitted(InternalRestoreHandle h) {}
                }, scheduler::now);
        try {
            operations.worldStarted(Path.of("world"));
            operations.bindLifecycle(() -> true, (token, presentation, failure, complete) -> complete.run());
            var request = RestoreRequest.file("test:bound", "a.zip");
            UUID id = UUID.randomUUID();
            var reservation = new PreparedRestore(id, () -> operations.restoreCurrent(request, null, id));
            assertFalse(operations.isBusy());
            var first = reservation.submit();
            assertEquals(id, first.id());
            reservation.close();
            assertThrows(IllegalStateException.class, reservation::submit);
            UUID second = UUID.randomUUID();
            var rejected = operations.restoreCurrent(request, null, second);
            assertEquals(second, rejected.id());
            assertEquals(OperationPhase.REJECTED, rejected.phase());
            assertEquals(RestoreCancelResult.NOT_PENDING,
                    operations.cancelRestore(RestoreCancelRequest.create("test:bound", second)));
            assertEquals(RestoreCancelResult.CANCELLED,
                    operations.cancelRestore(RestoreCancelRequest.create("test:bound", id)));
            var abandoned = new PreparedRestore(second, () -> rejected);
            abandoned.close();
            assertThrows(IllegalStateException.class, abandoned::submit);
        } finally {
            operations.close();
            scheduler.shutdownNow();
        }
    }

    @Test void oldSnapshotConstructorCannotManufactureAReceipt() {
        var snapshot = new LinkedOperationStatus.Snapshot("restore", "target", 2, "finished",
                Optional.of("succeeded"), Optional.of("committed"), false, Optional.of("eligible"),
                Optional.of("scriptStarted"), Optional.empty(), true, Optional.empty());
        assertTrue(snapshot.restoredBackup().isEmpty());
    }

    @Test void staleBindingIsRejectedBeforeSubmissionAndWhenCountdownExpires() throws Exception {
        var scheduler = new ManualScheduler();
        var operations = new CurrentWorldOperationCoordinator(request -> {
            throw new AssertionError("A stale binding must not send a request");
        }, scheduler, () -> true, () -> false, () -> 10,
                new CurrentWorldOperationCoordinator.CountdownListener() {
                    public void onStarted(InternalRestoreHandle h, int seconds) {}
                    public void onTick(InternalRestoreHandle h, int seconds) {}
                    public void onConfirmed(InternalRestoreHandle h) {}
                    public void onCancelled(InternalRestoreHandle h) {}
                    public void onSubmitted(InternalRestoreHandle h) {}
                }, scheduler::now);
        try (var backend = new InteropBindingFixture(temporary)) {
            operations.worldStarted(temporary);
            operations.bindLifecycle(() -> true, (token, presentation, failure, complete) -> complete.run());
            operations.useInterop(new InteropRequests(backend.client()));
            var original = backend.client().binding();
            var request = RestoreRequest.file("test:bound", "a.zip");

            UUID firstId = UUID.randomUUID();
            var preparation = new PreparedRestore(firstId, () -> operations.restoreCurrent(request, original, firstId));
            backend.client().leave(false);
            var rejected = preparation.submit();
            assertEquals(firstId, rejected.id());
            assertEquals(RestoreResult.Outcome.REJECTED, rejected.completion().toCompletableFuture().get(4, TimeUnit.SECONDS).outcome());
            assertEquals("stale_binding", rejected.completion().toCompletableFuture().get(4, TimeUnit.SECONDS).failure().orElseThrow().message());

            backend.client().enter(temporary, false);
            assertEquals("connected", backend.client().refresh().get(4, TimeUnit.SECONDS).code());
            var rebound = backend.client().binding();
            assertNotSame(original, rebound);
            UUID secondId = UUID.randomUUID();
            var countdown = operations.restoreCurrent(request, rebound, secondId);
            assertEquals(OperationPhase.COUNTING_DOWN, countdown.phase());
            backend.client().enter(temporary, false);
            assertEquals("connected", backend.client().refresh().get(4, TimeUnit.SECONDS).code());
            assertNotSame(rebound, backend.client().binding());
            scheduler.advance(Duration.ofSeconds(10));
            var result = countdown.completion().toCompletableFuture().get(4, TimeUnit.SECONDS);
            assertEquals(RestoreResult.Outcome.REJECTED, result.outcome());
            assertEquals("stale_binding", result.failure().orElseThrow().message());
            assertFalse(operations.isBusy());
            assertEquals(0, backend.submissions());
        } finally {
            operations.close();
            scheduler.shutdownNow();
        }
    }
}
