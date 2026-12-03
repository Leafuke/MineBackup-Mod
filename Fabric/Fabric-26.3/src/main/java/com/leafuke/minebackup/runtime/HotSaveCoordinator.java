package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.interop.InteropSnapshot.Ack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** Owns the save, drain, and thaw of one v3 step on its original server thread. */
final class HotSaveCoordinator<W> {
    private static final Logger LOGGER = LoggerFactory.getLogger(HotSaveCoordinator.class);
    private static final long MAX_FREEZE_NANOS = TimeUnit.SECONDS.toNanos(180);

    interface WorldSave<W> {
        boolean save(W world);
        boolean freeze(W world, UUID step);
        CompletableFuture<Void> drain(W world);
        boolean continuous(W world);
        void unfreeze(UUID step);
        void execute(W world, Runnable task);
    }

    private enum Phase { SAVING, DRAINING, FROZEN }

    private static final class Step<W> {
        final W world;
        final UUID id;
        final long actionDeadline;
        final BooleanSupplier live;
        final CompletableFuture<Ack> answer;
        final java.util.function.Consumer<Boolean> released;
        Phase phase = Phase.SAVING;
        long freezeDeadline;
        ScheduledFuture<?> timeout;

        Step(W world, UUID id, long actionDeadline, BooleanSupplier live, CompletableFuture<Ack> answer, java.util.function.Consumer<Boolean> released) {
            this.released = released;
            this.world = world;
            this.id = id;
            this.actionDeadline = actionDeadline;
            this.live = live;
            this.answer = answer;
        }
    }

    private final WorldSave<W> worldSave;
    private final ScheduledExecutorService scheduler;
    private final LongSupplier nanoTime;
    private Step<W> current;

    HotSaveCoordinator(WorldSave<W> worldSave, ScheduledExecutorService scheduler, LongSupplier nanoTime) {
        this.worldSave = worldSave;
        this.scheduler = scheduler;
        this.nanoTime = nanoTime;
    }

    void begin(W world, UUID id, long actionDeadline, BooleanSupplier live, CompletableFuture<Ack> answer,
            java.util.function.Consumer<Boolean> released) {
        if (!live.getAsBoolean() || actionDeadline - nanoTime.getAsLong() <= 0) {
            answer.complete(Ack.of("abandoned"));
            return;
        }
        if (current != null) {
            answer.complete(Ack.of("failed"));
            return;
        }

        // Vanilla may service the chunk executor while waiting for save-ready chunks.
        // Reserve this step before entering that wait.
        var step = new Step<>(world, id, actionDeadline, live, answer, released);
        current = step;
        try {
            boolean saved = worldSave.save(world);
            if (current != step) return;
            if (!live.getAsBoolean() || actionDeadline - nanoTime.getAsLong() <= 0) {
                release(step, "abandoned");
                return;
            }
            if (!saved || !worldSave.freeze(world, id)) {
                release(step, "failed");
                return;
            }

            step.phase = Phase.DRAINING;
            step.freezeDeadline = nanoTime.getAsLong() + MAX_FREEZE_NANOS;
            scheduleTimeout(step);
            worldSave.drain(world).whenComplete((ignored, failure) ->
                    dispatch(step, () -> finishDrain(step, failure)));
        } catch (RuntimeException failure) {
            fail(step, failure);
        }
    }

    boolean isActive(W world) {
        return current != null && current.world == world;
    }

    Ack thaw(W world, UUID releasedStep) {
        var step = current;
        boolean continuous = false;
        if (step != null && step.world == world && step.id.equals(releasedStep)) {
            continuous = step.phase == Phase.FROZEN && remaining(step) > 0 && worldSave.continuous(world);
            release(step, "abandoned", continuous);
        }
        return new Ack("thawed", continuous, null);
    }

    void tick(W world) {
        if (isActive(world)) checkFreeze(current);
    }

    void beforeForcedSave(W world) {
        if (isActive(world) && current.phase != Phase.SAVING) release(current, "abandoned");
    }

    void stop(W world) {
        if (isActive(world)) release(current, "abandoned");
    }

    private void finishDrain(Step<W> step, Throwable failure) {
        if (current != step || checkFreeze(step)) return;
        if (failure != null) {
            fail(step, failure);
            return;
        }
        try {
            step.phase = Phase.FROZEN;
            scheduleTimeout(step);
            if (!step.live.getAsBoolean() || step.actionDeadline - nanoTime.getAsLong() <= 0) {
                release(step, "abandoned");
            } else {
                step.answer.complete(Ack.of("frozen"));
            }
        } catch (RejectedExecutionException stopping) {
            release(step, "abandoned");
        }
    }

    private boolean checkFreeze(Step<W> step) {
        if (step.phase == Phase.SAVING) return false;
        if (remaining(step) <= 0 || !worldSave.continuous(step.world)
                || step.phase == Phase.DRAINING && !step.live.getAsBoolean()) {
            release(step, "abandoned");
            return true;
        }
        return false;
    }

    private long remaining(Step<W> step) {
        long now = nanoTime.getAsLong();
        long freezeRemaining = step.freezeDeadline - now;
        return step.phase == Phase.FROZEN ? freezeRemaining : Math.min(freezeRemaining, step.actionDeadline - now);
    }

    private void scheduleTimeout(Step<W> step) {
        if (step.timeout != null) step.timeout.cancel(false);
        // The integrated server can skip tick events when paused. Its task queue still runs.
        step.timeout = scheduler.schedule(() -> dispatch(step, () -> {
            if (current == step) checkFreeze(step);
        }), remaining(step), TimeUnit.NANOSECONDS);
    }

    private void dispatch(Step<W> step, Runnable task) {
        try {
            worldSave.execute(step.world, task);
        } catch (RejectedExecutionException stopping) {
            // SERVER_STOPPING restores the old world's flags before vanilla saves and closes it.
            step.answer.complete(Ack.of("abandoned"));
        }
    }

    private void fail(Step<W> step, Throwable failure) {
        if (current != step) return;
        LOGGER.warn("Failed to prepare MineBackup freeze step {}", step.id, failure);
        release(step, "failed");
    }

    private void release(Step<W> step, String pendingOutcome) {
        release(step, pendingOutcome, false);
    }

    private void release(Step<W> step, String pendingOutcome, boolean normal) {
        if (step.timeout != null) step.timeout.cancel(false);
        if (step.phase != Phase.SAVING) worldSave.unfreeze(step.id);
        current = null;
        step.answer.complete(Ack.of(pendingOutcome));
        if (step.phase != Phase.SAVING) step.released.accept(normal);
    }
}
