package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.interop.InteropSnapshot.Ack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Delayed;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

class HotSaveCoordinatorTest {
    private final ManualScheduler scheduler = new ManualScheduler();
    private final WorldSave worldSave = new WorldSave();
    private long now;
    private final java.util.List<Boolean> releases = new java.util.ArrayList<>();
    private final HotSaveCoordinator<World> coordinator = new HotSaveCoordinator<>(worldSave, scheduler, () -> now);

    @AfterEach
    void shutdown() {
        scheduler.shutdownNow();
    }

    @Test
    void waitsForDrainOnOriginalGameThreadAndThawsWithContinuity() {
        var world = new World();
        var step = UUID.randomUUID();
        var answer = start(world, step);
        assertEquals(step, world.owner);
        assertFalse(answer.isDone());

        now = SECONDS.toNanos(5);
        world.writes.complete(null);
        assertFalse(answer.isDone());
        world.runTask();
        assertEquals("frozen", answer.join().outcome());
        assertEquals(175, scheduler.last.getDelay(SECONDS));
        assertTrue(releases.isEmpty());

        world.live = false;
        coordinator.tick(world);
        assertTrue(coordinator.thaw(world, step).continuous());
        assertNull(world.owner);
        assertFalse(coordinator.thaw(world, step).continuous());
        assertEquals(java.util.List.of(true), releases);
    }

    @Test
    void claimedDeadlineIncludesVanillaSave() {
        var world = new World();
        world.duringSave = () -> now = SECONDS.toNanos(30);
        var answer = start(world, UUID.randomUUID());
        assertEquals("abandoned", answer.join().outcome());
        assertNull(world.owner);
        assertNull(scheduler.last);
        assertTrue(releases.isEmpty());
    }

    @Test
    void pendingDrainTimesOutWithoutServerTicks() {
        var world = new World();
        var step = UUID.randomUUID();
        var answer = start(world, step);
        assertEquals(30, scheduler.last.getDelay(SECONDS));

        now = SECONDS.toNanos(30);
        scheduler.last.run();
        assertEquals(step, world.owner);
        world.runTask();

        assertEquals("abandoned", answer.join().outcome());
        assertNull(world.owner);
        assertFalse(coordinator.thaw(world, step).continuous());
    }

    @Test
    void drainFailureReleasesBeforeReportingFailure() {
        var world = new World();
        var answer = start(world, UUID.randomUUID());
        var ownerAtReply = answer.thenApply(ignored -> world.owner);
        world.writes.completeExceptionally(new IOException("POI write failed"));
        world.runTask();
        assertEquals("failed", answer.join().outcome());
        assertNull(ownerAtReply.join());
        assertEquals(java.util.List.of(false), releases);
    }

    @Test
    void watchdogRestoresSavingAtHardDeadline() {
        var world = new World();
        var step = UUID.randomUUID();
        var answer = start(world, step);
        world.writes.complete(null);
        world.runTask();
        assertEquals("frozen", answer.join().outcome());

        now = SECONDS.toNanos(180);
        scheduler.last.run();
        world.runTask();

        assertNull(world.owner);
        assertFalse(coordinator.thaw(world, step).continuous());
    }

    @Test
    void obsoleteWorldCompletionsAndThawCannotClearNewFreeze() {
        var oldWorld = new World();
        var oldStep = UUID.randomUUID();
        var oldAnswer = start(oldWorld, oldStep);
        scheduler.last.run();
        coordinator.stop(oldWorld);
        assertEquals("abandoned", oldAnswer.join().outcome());

        var world = new World();
        var step = UUID.randomUUID();
        var answer = start(world, step);
        world.writes.complete(null);
        world.runTask();
        assertEquals("frozen", answer.join().outcome());

        oldWorld.writes.complete(null);
        oldWorld.runTask();
        oldWorld.runTask();
        assertFalse(coordinator.thaw(world, oldStep).continuous());
        assertFalse(coordinator.thaw(oldWorld, step).continuous());
        assertEquals(step, world.owner);
        assertTrue(coordinator.thaw(world, step).continuous());
    }

    @Test
    void forcedSaveOnlyRevokesAnEstablishedFreeze() {
        var world = new World();
        world.duringSave = () -> coordinator.beforeForcedSave(world);
        var step = UUID.randomUUID();
        var answer = start(world, step);
        world.writes.complete(null);
        world.runTask();
        assertEquals("frozen", answer.join().outcome());

        coordinator.beforeForcedSave(world);
        assertNull(world.owner);
        assertFalse(coordinator.thaw(world, step).continuous());
    }

    private CompletableFuture<Ack> start(World world, UUID step) {
        var answer = new CompletableFuture<Ack>();
        coordinator.begin(world, step, now + SECONDS.toNanos(30), () -> world.live, answer, releases::add);
        return answer;
    }

    private static final class World {
        final CompletableFuture<Void> writes = new CompletableFuture<>();
        final Queue<Runnable> gameTasks = new ArrayDeque<>();
        Runnable duringSave = () -> {};
        UUID owner;
        boolean live = true;

        void runTask() {
            gameTasks.remove().run();
        }
    }

    private static final class WorldSave implements HotSaveCoordinator.WorldSave<World> {
        private World frozen;

        @Override
        public boolean save(World world) {
            world.duringSave.run();
            return true;
        }

        @Override
        public boolean freeze(World world, UUID step) {
            assertNull(frozen);
            world.owner = step;
            frozen = world;
            return true;
        }

        @Override
        public CompletableFuture<Void> drain(World world) {
            return world.writes;
        }

        @Override
        public boolean continuous(World world) {
            return frozen == world;
        }

        @Override
        public void unfreeze(UUID step) {
            assertEquals(step, frozen.owner);
            frozen.owner = null;
            frozen = null;
        }

        @Override
        public void execute(World world, Runnable task) {
            world.gameTasks.add(task);
        }
    }

    private static final class ManualScheduler extends ScheduledThreadPoolExecutor {
        private Task last;

        ManualScheduler() {
            super(0);
        }

        @Override
        public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
            last = new Task(command, unit.toNanos(delay));
            return last;
        }

        private static final class Task extends FutureTask<Void> implements ScheduledFuture<Void> {
            private final long delay;

            Task(Runnable command, long delay) {
                super(command, null);
                this.delay = delay;
            }

            @Override
            public long getDelay(TimeUnit unit) {
                return unit.convert(delay, NANOSECONDS);
            }

            @Override
            public int compareTo(Delayed other) {
                return Long.compare(delay, other.getDelay(NANOSECONDS));
            }
        }
    }
}
