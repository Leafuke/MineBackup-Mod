package com.leafuke.minebackup.client;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.interop.WorldAdmission;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.GenericDirtMessageScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.SymlinkWarningScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Reserve on the shared target gate before calling Minecraft's level-opening flow. */
public final class WorldOpenGate {
    private static final ThreadLocal<Boolean> INSIDE = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> AUTOMATIC = new ThreadLocal<>();
    private static final ExecutorService io =
            Executors.newSingleThreadExecutor(
                    task -> {
                        Thread thread = new Thread(task, "minebackup-world-open");
                        thread.setDaemon(true);
                        return thread;
                    });

    private record Opening(Path root, UUID fence, WorldAdmission.Reservation reservation, boolean legacy) {}

    private static final AtomicReference<Opening> opening = new AtomicReference<>();
    private static boolean pending;

    private WorldOpenGate() {}

    static void automatic(Runnable action) {
        AUTOMATIC.set(true);
        try {
            action.run();
        } finally {
            AUTOMATIC.remove();
        }
    }

    public static boolean intercept(WorldOpenFlows flows, String levelId, Runnable onCancel) {
        return intercept(levelId, onCancel, cancel -> ForgeWorldOpen.openModern(flows, levelId, cancel), false);
    }

    public static boolean intercept(WorldOpenFlows flows, Screen parent, String levelId) {
        return intercept(levelId, () -> Minecraft.getInstance().setScreen(parent),
                cancel -> ForgeWorldOpen.openLegacy(flows, parent, levelId, cancel), true);
    }

    private static boolean intercept(String levelId, Runnable onCancel, Consumer<Runnable> open, boolean legacy) {
        if (Boolean.TRUE.equals(INSIDE.get())) return false;
        Minecraft mc = Minecraft.getInstance();
        if (pending || opening.get() != null) return true;
        Path base = mc.getLevelSource().getBaseDir().toAbsolutePath().normalize();
        Path root = base.resolve(levelId).normalize();
        if (!base.equals(root.getParent())) {
            onCancel.run();
            return true;
        }
        var permit =
                Boolean.TRUE.equals(AUTOMATIC.get()) ? MineBackup.openingPermission(root) : null;
        if (Boolean.TRUE.equals(AUTOMATIC.get()) && permit == null) {
            onCancel.run();
            return true;
        }
        pending = true;
        var previous = mc.screen;
        CompletableFuture.supplyAsync(
                        () -> {
                            try {
                                UUID fence =
                                        permit == null
                                                ? MineBackup.knotLink()
                                                        .client()
                                                        .checkManualOpen(root)
                                                : permit.operation();
                                return new Opening(
                                        root,
                                        fence,
                                        WorldAdmission.enter(
                                                root,
                                                permit == null ? null : permit.operation(),
                                                permit == null ? null : permit.domain()),
                                        legacy);
                            } catch (Exception e) {
                                throw new CompletionException(e);
                            }
                        },
                        io)
                .whenComplete(
                        (gate, error) ->
                                mc.execute(
                                        () -> {
                                            pending = false;
                                            if (error != null
                                                    || mc.screen != previous
                                                    || mc.level != null
                                                    || permit != null
                                                            && (System.nanoTime()
                                                                            >= permit.startBefore()
                                                                    || !permit.equals(
                                                                            MineBackup
                                                                                    .openingPermission(
                                                                                            root)))) {
                                                if (gate != null) release(gate, false);
                                                onCancel.run();
                                                if (error != null)
                                                    mc.setScreen(
                                                            new LinkStatusScreen(
                                                                    previous, "world_in_use"));
                                                return;
                                            }
                                            opening.set(gate);
                                            INSIDE.set(true);
                                            try {
                                                if (legacy) {
                                                    mc.setScreen(new GenericDirtMessageScreen(
                                                            Component.translatable("selectWorld.resource_load")));
                                                }
                                                open.accept(() -> {
                                                    if (abandon(gate)) onCancel.run();
                                                });
                                            } catch (RuntimeException ex) {
                                                MineBackup.LOGGER.warn("Opening the reserved world failed", ex);
                                                if (abandon(gate)) onCancel.run();
                                            } finally {
                                                INSIDE.remove();
                                            }
                                        }));
        return true;
    }

    static void tick(Minecraft client) {
        Opening active = opening.get();
        // Some legacy failure paths display their own page instead of the supplied fallback.
        if (active != null && active.legacy() && client.getSingleplayerServer() == null
                && (client.screen instanceof TitleScreen || client.screen instanceof SymlinkWarningScreen)) {
            abandon(active);
        }
    }

    public static void opened(Path root) {
        Opening o = opening.get();
        if (o != null && o.root().equals(root.toAbsolutePath().normalize()) && opening.compareAndSet(o, null)) {
            release(o, true);
        }
    }

    private static boolean abandon(Opening o) {
        if (opening.compareAndSet(o, null)) {
            release(o, false);
            return true;
        }
        return false;
    }

    private static void release(Opening opening, boolean opened) {
        io.execute(
                () -> {
                    try {
                        if (opened)
                            MineBackup.knotLink().client().opened(opening.root(), opening.fence());
                    } catch (Exception e) {
                        MineBackup.LOGGER.warn("World fence cleanup needs attention");
                    } finally {
                        try {
                            opening.reservation().close();
                        } catch (Exception e) {
                            MineBackup.LOGGER.warn("World admission cleanup needs attention");
                        }
                    }
                });
    }
}
