package com.leafuke.minebackup.runtime;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import com.leafuke.minebackup.api.v2.BackupView;
import com.leafuke.minebackup.api.v2.BackupId;
import com.leafuke.minebackup.api.v2.PreparedRestore;
import com.leafuke.minebackup.api.v2.BackupReference;
import com.leafuke.minebackup.api.v2.CloudOperationHandle;
import com.leafuke.minebackup.api.v2.BranchRef;
import com.leafuke.minebackup.api.v2.BranchCatalogRequest;
import com.leafuke.minebackup.api.v2.BranchCatalogResult;
import com.leafuke.minebackup.api.v2.BranchCheckoutRequest;
import com.leafuke.minebackup.api.v2.BranchCheckoutResult;
import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.api.v2.AutoBackupState;
import com.leafuke.minebackup.api.v2.BackupCatalogDetailsResult;
import com.leafuke.minebackup.api.v2.BackupCatalogRequest;
import com.leafuke.minebackup.api.v2.BackupCatalogResult;
import com.leafuke.minebackup.api.v2.BackupRequest;
import com.leafuke.minebackup.api.v2.BackupResult;
import com.leafuke.minebackup.api.v2.CurrentWorldAutomationMode;
import com.leafuke.minebackup.api.v2.CurrentWorldAutomationState;
import com.leafuke.minebackup.api.v2.MessageSlot;
import com.leafuke.minebackup.api.v2.MineBackupApi;
import com.leafuke.minebackup.api.v2.OperationFailure;
import com.leafuke.minebackup.api.v2.OperationHandle;
import com.leafuke.minebackup.api.v2.RestoreRequest;
import com.leafuke.minebackup.api.v2.RestoreResult;
import com.leafuke.minebackup.api.v2.RuntimeEnvironment;
import com.leafuke.minebackup.api.v2.RuntimeStatus;
import com.leafuke.minebackup.client.ClientHooks;
import com.leafuke.minebackup.client.RestoreUiMessages;
import com.leafuke.minebackup.command.CommandCapability;
import com.leafuke.minebackup.command.CommandPermissions;
import com.leafuke.minebackup.config.Config;
import com.leafuke.minebackup.config.WorldAutomationConfigStore.Settings;
import com.leafuke.minebackup.api.v2.OperationType;
import com.leafuke.minebackup.dedicated.DedicatedRestoreManager;
import com.leafuke.minebackup.interop.*;
import com.leafuke.minebackup.interop.InteropSnapshot.Ack;
import com.leafuke.minebackup.knotlink.KnotLinkCommunicationException;
import com.leafuke.minebackup.restore.RestoreSession;
import com.mojang.authlib.GameProfile;

import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.function.Consumer;
import com.leafuke.minebackup.api.v2.OperationPresentation;
import net.minecraft.commands.CommandSourceStack;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

public final class MineBackupRuntime implements MineBackupApi, AutoCloseable {

    private final InteropClient link =
            new InteropClient(
                    Config.restartDirectory().resolveSibling("interop-v3"),
                    new InteropClient.Listener() {
                        public void snapshot(InteropSnapshot value, InteropClient.Binding origin) {
                            onSnapshot(value, origin);
                        }

                        public void actionAcknowledged(UUID operation, String kind) {
                            if (!kind.equals("open")) return;
                            Exit previous = exit;
                            if (previous != null && previous.operation.equals(operation)) {
                                synchronized (chats) { chats.remove(operation); }
                                exit = null;
                                MinecraftServer joined = server;
                                if (joined != null)
                                    joined.executeIfPossible(
                                            () ->
                                                    link.enter(
                                                            joined.getWorldPath(LevelResource.ROOT),
                                                            joined.isDedicatedServer()));
                                else link.leave(false);
                            }
                        }

                        @Override public void receiptMissing(UUID id, InteropClient.Binding origin, String kind, String target) {
                            if (kind.equals("cloudUpload") || kind.equals("cloudHistoryPull")) { cloud.uncertain(id); return; }
                            if (kind.equals("setImportance")) return;
                            var chat = chatFor(id, origin, target, kind.equals("backupAll"));
                            if (chat != null) chat.unknown(InteropSnapshot.changesWorld(kind));
                        }

                        public void unconfirmed(UUID id, boolean restore) {
                            OperationChat chat = chatForUnconfirmed(id);
                            if (chat != null) chat.unknown(restore);
                            cloud.uncertain(id);
                            operations.unconfirmed(id);
                            knotLink.unconfirmed(id);
                        }

                        public CompletionStage<Ack> perform(
                                InteropClient.Binding b,
                                InteropSnapshot s,
                                long expiry,
                                BooleanSupplier current) {
                            return gameStep(b, s, expiry, current);
                        }
                    });
    private final InteropRequests knotLink = new InteropRequests(link);
    private volatile Exit exit;

    private static final class Exit {
        final MinecraftServer original;
        final UUID operation;
        final Path root;
        final RestoreSession.RejoinInfo info;
        OperationChat chat;
        boolean checkout;
        volatile boolean stopped, opening;
        volatile long startBefore;

        Exit(MinecraftServer server, UUID id, Path root, RestoreSession.RejoinInfo info) {
            original = server;
            operation = id;
            this.root = root;
            this.info = info;
        }
    }

    private final LinkedHashMap<UUID, OperationChat> chats = new LinkedHashMap<>();
    private final Set<UUID> announcedConnections = new HashSet<>();
    private volatile String currentWorldName = "";
    private final ScheduledExecutorService coordinator = Executors.newSingleThreadScheduledExecutor(
            daemonThreadFactory());
    private final CurrentWorldOperationCoordinator operations = new CurrentWorldOperationCoordinator(
            knotLink::query,
            coordinator,
            () -> this.operationsAvailable,
            () -> this.dedicatedServer,
            () -> Config.get().restore().countdownSeconds(),
            countdownListener());
    private final CloudOperations cloud = new CloudOperations(knotLink, coordinator);
    private final AutoSaveController autoSave = new AutoSaveController();
    private final HotSaveCoordinator<MinecraftServer> hotSave =
            new HotSaveCoordinator<>(autoSave, coordinator, System::nanoTime);

    private final java.util.concurrent.ExecutorService sidecarWorker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "minebackup-sidecar-start");
        thread.setDaemon(true);
        return thread;
    });

    {
        operations.bindLifecycle(link::signalConnected, (token, p, f, done) -> done.run());
        operations.useInterop(knotLink);
        link.checkOperationBusy(operations::isBusy);
    }

    private final AutoBackupScheduler automaticBackups =
            new AutoBackupScheduler(this::submitAutomatic, coordinator, this::broadcastAutomationReminder);
    private final DedicatedRestoreManager dedicatedRestore =
            new DedicatedRestoreManager(Config.restartDirectory());

    // Accessed under the operations lock, alongside locally admitted restores.
    private final Set<UUID> observedRestores = new java.util.HashSet<>();
    private long observedRestoreGeneration;
    private volatile MinecraftServer server;
    private final FeedbackRouter feedback = new FeedbackRouter(() -> server);
    private volatile boolean operationsAvailable;
    private volatile boolean dedicatedServer;



    public void registerEvents() {
        MinecraftForge.EVENT_BUS.addListener(this::onServerStarting);
        MinecraftForge.EVENT_BUS.addListener(this::onServerStarted);
        MinecraftForge.EVENT_BUS.addListener(this::onServerStopping);
        MinecraftForge.EVENT_BUS.addListener(this::onServerStopped);
        MinecraftForge.EVENT_BUS.addListener(this::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(this::onPlayerJoin);
    }

    private void onServerStarted(ServerStartedEvent event) {
        var current = event.getServer();
        if (current.isDedicatedServer()) {
            link.enter(current.getWorldPath(LevelResource.ROOT), true);
        }
    }

    private void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            hotSave.tick(event.getServer());
        }
    }

    public boolean beforeSave(MinecraftServer current, boolean force) {
        if (force) {
            hotSave.beforeForcedSave(current);
            return true;
        }
        return !autoSave.isFrozen(current);
    }

    public boolean defersRegionWrites(ServerLevel level) {
        return autoSave.defersRegionWrites(level);
    }

    public InteropRequests knotLink() {
        return knotLink;
    }


    private void onPlayerJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        MinecraftServer currentServer = server;
        if (currentServer == null) {
            return;
        }
        // Delay 1 second to ensure player is fully loaded
        coordinator.schedule(
                () -> currentServer.executeIfPossible(() -> sendAutomationStatusWelcome(currentServer, player)),
                1L,
                TimeUnit.SECONDS);
    }

    private void sendAutomationStatusWelcome(MinecraftServer joiningServer, ServerPlayer player) {
        if (server != joiningServer || !operationsAvailable
                || joiningServer.getPlayerList().getPlayer(player.getUUID()) != player) {
            return;
        }
        AutomationWelcomeMessage.build(
                        currentWorldAutomation(),
                        Config.get().joinStatusNotificationMode(),
                        CommandPermissions.canUse(
                                player.createCommandSourceStack(), CommandCapability.AUTOMATION))
                .ifPresent(player::sendSystemMessage);
    }

    private void onServerStarting(ServerStartingEvent event) {
        MinecraftServer startingServer = event.getServer();
        synchronized (operations) {
            observedRestores.clear();
        }
        server = startingServer;
        operationsAvailable = true;
        dedicatedServer = startingServer.isDedicatedServer();

        Config.load();
        Path root = startingServer.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        Exit pending = exit;
        boolean expected = pending != null && pending.opening && pending.root.equals(root);
        currentWorldName = startingServer.getWorldData().getLevelName();
        if (currentWorldName.isBlank()) currentWorldName = root.getFileName().toString();
        if (!expected) {
            synchronized (chats) {
                chats.clear();
                announcedConnections.clear();
            }
            exit = null;
            operations.worldStarted(root);
            if (!dedicatedServer) link.enter(root, false);
        }
        sidecarWorker.execute(dedicatedRestore::loadLastResult);

        AutoBackupScheduler.StartupResult autoStartup = automaticBackups.serverStarted(startingServer);

        switch (autoStartup.migration()) {
            case MIGRATED -> {
                MineBackup.LOGGER.info(
                        "Bound the legacy automatic backup schedule to world '{}'.",
                        autoStartup.worldName());
                startingServer.executeIfPossible(() -> feedback.broadcastOnServer(
                        startingServer,
                        Component.translatable(
                                "minebackup.message.auto.world_migrated",
                                autoStartup.worldName())));
            }
            case EXISTING_WORLD_PLAN_PRESERVED -> MineBackup.LOGGER.info(
                    "Kept the existing world automation plan for '{}' while removing the legacy global schedule.",
                    autoStartup.worldName());
            case WORLD_WRITE_FAILED, GLOBAL_CLEAR_FAILED, WORLD_LOAD_FAILED -> {
                MineBackup.LOGGER.error(
                        "Unable to complete automatic backup migration for '{}': {}",
                        autoStartup.worldName(),
                        autoStartup.migration());
                startingServer.executeIfPossible(() -> feedback.broadcastOnServer(
                        startingServer,
                        Component.translatable("minebackup.message.auto.world_migration_failed")));
            }
            case NONE -> {
            }
        }

        if (dedicatedServer) {
            DedicatedRestoreManager.Availability availability = dedicatedRestore.availability(
                    Config.get().dedicatedRestore(),
                    Path.of("").toAbsolutePath());
            if (availability.available()) {
                MineBackup.LOGGER.info("MineBackup dedicated restore sidecar is available.");
            } else {
                MineBackup.LOGGER.warn(
                        "MineBackup dedicated restore is unavailable: {}",
                        availability.reason());
            }
        }

        if (Config.consumeLegacyAutoBackupMigrationNotice()) {
            MineBackup.LOGGER.warn(
                    "Disabled legacy target-based automatic backup. Run /mb auto start <minutes> to configure current-world hot backup.");
            startingServer.executeIfPossible(() ->
                    feedback.broadcastOnServer(
                            startingServer,
                            Component.translatable("minebackup.message.auto.legacy_disabled")));
        }
    }

    private void onServerStopping(ServerStoppingEvent event) {
        MinecraftServer stoppingServer = event.getServer();
        hotSave.stop(stoppingServer);
        if (server != stoppingServer) return;
        operationsAvailable = false;
        automaticBackups.serverStopped();
        operations.serverStopping(exit != null && exit.original == stoppingServer);
        link.leave(exit != null && exit.original == stoppingServer);

        if (dedicatedServer) {
            close();
        }
    }

    private void onServerStopped(ServerStoppedEvent event) {
        MinecraftServer stoppedServer = event.getServer();
        Exit pending = exit;
        if (pending != null && pending.original == stoppedServer)
            pending.stopped = stoppedServer.getPlayerList().getPlayers().isEmpty();
        if (server == stoppedServer) {
            synchronized (chats) {
                chats.entrySet().removeIf(entry -> pending == null || !entry.getKey().equals(pending.operation));
                announcedConnections.clear();
            }
            server = null;
            operationsAvailable = false;
        }
    }

    public boolean presented(UUID id) {
        OperationChat chat;
        synchronized (chats) { chat = chats.get(id); }
        return chat != null && chat.presented();
    }

    /** Register a private audience before an explicit target can produce its first receipt. */
    public void trackTarget(UUID id, CommandSourceStack source, String target, String ref) {
        var b = link.binding();
        if (b == null || b.world() == null) return;
        boolean local = b.id() != null && b.choice().target().equals(target);
        var player = source.getPlayer();
        String caller = player == null ? "minebackup:console" : "minebackup:player:" + player.getUUID();
        Consumer<Component> privateReply = message -> {
            if (player == null || source.getServer().getPlayerList().getPlayer(player.getUUID()) == player)
                source.sendSuccess(() -> message, false);
        };
        remember(id, newChat(id, b, target, ref, caller, OperationPresentation.defaults(),
                local ? null : privateReply, source.getServer()));
    }

    private OperationChat newChat(UUID id, InteropClient.Binding b, String target, String ref, String caller,
            OperationPresentation presentation, Consumer<Component> recipient, MinecraftServer owner) {
        boolean local = b.id() != null && b.choice().target().equals(target);
        Component world = local ? Component.literal(currentWorldName) : link.status().choices().stream()
                .filter(choice -> choice.endpoint().sameProcess(b.endpoint()) && choice.target().equals(target))
                .findFirst().<Component>map(choice -> Component.literal(choice.label()))
                .orElseGet(() -> Component.translatable("minebackup.message.target_ref", target));
        return new OperationChat(id, b, target, world, ref, presentation, caller, feedback, (message, attention) -> {
            Exit pending = exit;
            if (attention && !dedicatedServer && !operationsAvailable && pending != null && pending.operation.equals(id)) {
                ClientHooks.showRestoreNotice(message, () -> exit == pending && !operationsAvailable);
                return;
            }
            owner.executeIfPossible(() -> {
                var current = link.binding();
                if (server != owner || !operationsAvailable || !link.isCurrentWorld(b.world())
                        || current != null && !current.endpoint().domain().equals(b.endpoint().domain())) return;
                if (recipient == null) feedback.broadcastOnServer(owner, message);
                else recipient.accept(message);
            });
        });
    }

    private OperationChat remember(UUID id, OperationChat chat) {
        synchronized (chats) {
            var previous = chats.get(id);
            if (previous != null) return previous;
            if (chats.size() >= 2048) chats.remove(chats.keySet().iterator().next());
            chats.put(id, chat);
            return chat;
        }
    }

    private OperationChat chatForUnconfirmed(UUID id) {
        synchronized (chats) {
            var chat = chats.get(id);
            if (chat != null) return chat;
        }
        var b = link.binding();
        if (b == null || operations.activeSnapshot().filter(h -> h.requestId().equals(id)).isEmpty()) return null;
        return chatFor(id, b, b.choice().target(), false);
    }

    private OperationChat chatFor(UUID id, InteropClient.Binding b, String target, boolean bulk) {
        synchronized (chats) {
            var existing = chats.get(id);
            if (existing != null) return existing;
        }
        MinecraftServer owner = server;
        if (owner == null || b == null || !operationsAvailable || !bulk && !target.equals(b.choice().target())) return null;
        synchronized (operations) {
            var local = operations.activeSnapshot().filter(h -> h.requestId().equals(id));
            return remember(id, newChat(id, b, target, operations.requestedBackup(id),
                    local.map(h -> h.callerId()).orElse(""),
                    local.isPresent() ? operations.activePresentation() : OperationPresentation.defaults(), null, owner));
        }
    }

    private void onSnapshot(InteropSnapshot s, InteropClient.Binding origin) {
        if (origin != null && InteropSnapshot.changesWorld(s.kind())) {
            synchronized (operations) {
                if (s.state().equals("finished") && !s.recoveryPending()) {
                    observedRestores.remove(s.operation());
                } else if (observedRestores.add(s.operation())) {
                    observedRestoreGeneration++;
                }
            }
        }
        try {
            presentSnapshot(s, origin);
        } catch (RuntimeException failure) {
            MineBackup.LOGGER.warn("Could not display operation {}", s.operation(), failure);
        }
        cloud.observe(s);
        knotLink.observed(s);
        operations.observe(s);
    }

    private void presentSnapshot(InteropSnapshot s, InteropClient.Binding origin) {
        if (origin != null && Set.of("backup", "restore", "backupAll", "checkout").contains(s.kind())) {
            var chat = chatFor(s.operation(), origin, s.target(), s.kind().equals("backupAll"));
            if (chat != null) {
                boolean announce = false;
                if (chat.manual && chat.optional()) {
                    synchronized (chats) { announce = announcedConnections.add(chat.binding.endpoint().instance()); }
                }
                if (announce) {
                    var choice = chat.binding.choice();
                    String software = choice.endpoint().product().equals("minebackup") ? "MineBackup" : "FolderRewind";
                    if (!choice.appVersion().isBlank()) software += " " + choice.appVersion();
                    chat.progress(Component.translatable("minebackup.message.handshake.success", software));
                }
                if (s.kind().equals("restore")) chat.pinBackup(operations.requestedBackup(s.operation()));
                if (operations.invalidProtectionReceipt(s)) chat.invalidProtection();
                else chat.observe(s, ref -> link.backupName(chat.binding, chat.target, ref));
            }
        }
    }

    private CompletionStage<Ack> gameStep(
            InteropClient.Binding b, InteropSnapshot snap, long deadline, BooleanSupplier live) {
        var answer = new CompletableFuture<Ack>();
        var step = snap.step();
        if (snap.kind().equals("checkout") && step.kind().equals("saveAndExit")
                && operations.activeSnapshot().filter(op -> op.requestId().equals(snap.operation())
                        && op.type() == com.leafuke.minebackup.api.v2.OperationType.BRANCH_CHECKOUT).isEmpty()) {
            return CompletableFuture.completedFuture(Ack.of("abandoned"));
        }
        if (step.kind().equals("open")) {
            Exit pending = exit;
            if (pending == null
                    || !pending.operation.equals(snap.operation())
                    || !pending.stopped
                    || server != null) {
                answer.complete(Ack.of("abandoned"));
                return answer;
            }
            pending.opening = true;
            pending.startBefore = deadline;
            ClientHooks.requestRejoin(
                    pending.info,
                    new RestoreUiMessages(
                            restoreText(pending, MessageSlot.RESTORE_REJOIN, "minebackup.message.restore.rejoining"),
                            "committed".equals(snap.disk())
                                    ? restoreText(pending, MessageSlot.RESTORE_SUCCEEDED, "minebackup.message.restore.success_overlay")
                                    : Component.translatable("minebackup.interop.original_opened"),
                            reason -> pending.chat == null ? reason : feedback.resolve(pending.chat.presentation,
                                    MessageSlot.RESTORE_FAILED, reason, pending.chat.world, pending.chat.backup(), reason)),
                    () -> live.getAsBoolean() && exit == pending,
                    (ok, reason) -> {
                        boolean correct =
                                ok
                                        && server != null
                                        && server.getWorldPath(LevelResource.ROOT)
                                                .toAbsolutePath()
                                                .normalize()
                                                .equals(pending.root);
                        answer.complete(Ack.of(correct ? "opened" : "failed"));
                    });
            return answer;
        }
        MinecraftServer current = server;
        if (current == null || !operationsAvailable) {
            answer.complete(Ack.of("abandoned"));
            return answer;
        }
        Runnable perform =
                () -> {
                    try {
                        if (current != server
                                || !operationsAvailable
                                || !live.getAsBoolean()
                                || System.nanoTime() >= deadline) {
                            answer.complete(Ack.of("abandoned"));
                            return;
                        }
                        switch (step.kind()) {
                            case "saveAndFreeze" -> {
                                var chat = chatFor(snap.operation(), b, snap.target(), snap.kind().equals("backupAll"));
                                hotSave.begin(current, step.id(), deadline,
                                        () -> current == server && operationsAvailable && live.getAsBoolean(), answer,
                                        normal -> {
                                            if (chat != null) chat.released(normal);
                                        });
                                answer.thenAccept(ack -> {
                                    if (chat != null && ack.outcome().equals("frozen"))
                                        chat.progress(Component.translatable("minebackup.broadcast.hot_backup.complete", chat.world));
                                });
                            }
                            case "thaw" -> answer.complete(hotSave.thaw(current, step.releases()));
                            case "saveAndExit" -> {
                                if (exit != null
                                        || hotSave.isActive(current)
                                        || !LocalSaveCoordinator.save(current)) {
                                    answer.complete(Ack.of("failed"));
                                    return;
                                }
                                var lan = captureLanState(current);
                                Path root =
                                        current.getWorldPath(LevelResource.ROOT)
                                                .toAbsolutePath()
                                                .normalize();
                                Exit pending =
                                        new Exit(
                                                current,
                                                snap.operation(),
                                                root,
                                                new RestoreSession.RejoinInfo(
                                                        root.getFileName().toString(),
                                                        lan.reopen(),
                                                        lan.port()));
                                pending.checkout = snap.kind().equals("checkout");
                                pending.chat = chatFor(snap.operation(), b, snap.target(), false);
                                if (!dedicatedServer) {
                                    // Persist the local close fence before any player is
                                    // disconnected or release is acknowledged.
                                    sidecarWorker.execute(
                                            () -> {
                                                try {
                                                    link.rememberExit(root, b, snap.operation());
                                                } catch (Exception failure) {
                                                    answer.complete(Ack.of("failed"));
                                                    return;
                                                }
                                                current.executeIfPossible(
                                                        () -> {
                                                            if (server != current
                                                                    || !live.getAsBoolean()) {
                                                                answer.complete(
                                                                        Ack.of("abandoned"));
                                                                return;
                                                            }
                                                            beginV3Release(
                                                                    current, pending, root, answer,
                                                                    live);
                                                        });
                                            });
                                } else {
                                    prepareV3Sidecar(current, b, snap, pending, answer, ()->live.getAsBoolean() && System.nanoTime()<deadline);
                                }
                            }
                            default -> answer.complete(Ack.of("abandoned"));
                        }
                    } catch (RuntimeException error) {
                        answer.completeExceptionally(error);
                    }
                };
        try {
            current.executeIfPossible(perform);
        } catch (RejectedExecutionException stopping) {
            answer.complete(Ack.of("abandoned"));
        }
        return answer;
    }

    private Component restoreText(Exit pending, MessageSlot slot, String key) {
        if (pending.checkout) key = switch (slot) {
            case RESTORE_REJOIN -> "minebackup.checkout.rejoining";
            case RESTORE_SUCCEEDED -> "minebackup.checkout.switched";
            case RESTORE_KICK -> "minebackup.checkout.kick";
            default -> key;
        };
        Component original = Component.translatable(key);
        Component resolved = pending.chat == null ? original : pending.chat.resolve(slot, original);
        // The LAN client recognizes this wrapper even when an addon supplies the visible text.
        if (slot == MessageSlot.RESTORE_KICK && (pending.checkout || resolved != original))
            return Component.translatableWithFallback("minebackup.message.restore.kick_custom", "%s", resolved);
        return resolved;
    }

    private void beginV3Release(
            MinecraftServer current,
            Exit pending,
            Path root,
            CompletableFuture<Ack> answer,
            BooleanSupplier live) {
        exit = pending;
        disconnectPlayers(current, restoreText(pending, MessageSlot.RESTORE_KICK, "minebackup.message.restore.kick"));
        sidecarWorker.execute(
                () -> {
                    int stable = 0;
                    long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                    try {
                        while (System.nanoTime() < end && live.getAsBoolean() && exit == pending) {
                            stable =
                                    pending.stopped && WorldReleaseProbe.isReleased(root)
                                            ? stable + 1
                                            : 0;
                            if (stable >= 3) {
                                answer.complete(Ack.of("released"));
                                return;
                            }
                            Thread.sleep(100);
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    answer.complete(Ack.of("failed"));
                });
    }

    public ExitPermission openingPermission(Path root) {
        var b = link.binding();
        var pending = exit;
        if (pending == null
                || !pending.opening
                || b == null
                || !pending.root.equals(root.toAbsolutePath().normalize())) return null;
        return new ExitPermission(pending.operation, b.endpoint().domain(), pending.startBefore, b.endpoint().location());
    }

    public record ExitPermission(UUID operation, UUID domain, long startBefore, com.leafuke.minebackup.interop.InteropFiles.Location location) {}

    private void prepareV3Sidecar(
            MinecraftServer current,
            InteropClient.Binding binding,
            InteropSnapshot snap,
            Exit pending,
            CompletableFuture<Ack> answer,
            BooleanSupplier live) {
        var config = Config.get().dedicatedRestore();
        Path cwd = Path.of("").toAbsolutePath();
        var available = dedicatedRestore.availability(config, cwd);
        if (!available.available()) {
            answer.complete(Ack.of("failed"));
            return;
        }
        sidecarWorker.execute(
                () -> {
                    try {
                        var handoff =
                                dedicatedRestore.startInterop(
                                        config,
                                        cwd,
                                        pending.root,
                                        available.resolution().command(),
                                        binding,
                                        snap,
                                        () ->
                                                server == current
                                                        && live.getAsBoolean()
                                                        && operationsAvailable);
                        if(server!=current || !live.getAsBoolean() || !operationsAvailable || !handoff.commit()){
                            handoff.abandon();answer.complete(Ack.of("abandoned"));return;
                        }
                        current.executeIfPossible(
                                () -> {
                                    if (server != current
                                            || !live.getAsBoolean()
                                            || !operationsAvailable
                                            || !handoff.child().isAlive()) {
                                        handoff.abandon();
                                        answer.complete(Ack.of("abandoned"));
                                        return;
                                    }
                                    exit = pending;
                                    disconnectPlayers(
                                            current,
                                            restoreText(pending, MessageSlot.RESTORE_KICK, "minebackup.message.restore.kick"));
                                    if (operations
                                            .activeSnapshot()
                                            .filter(s -> s.requestId().equals(snap.operation()))
                                            .isPresent()) operations.completeDedicatedHandoff();
                                    operationsAvailable = false;
                                    current.halt(false);
                                    // released is owned by the committed child after parent JVM
                                    // exit.
                                });
                    } catch (Exception failure) {
                        answer.complete(Ack.of("failed"));
                    }
                });
    }

    private static LanState captureLanState(MinecraftServer server) {
        Config.HostReopen config = Config.get().hostReopen();
        if (!config.enabled() || !server.isPublished() || server.getPort() <= 0) {
            return new LanState(false, -1);
        }
        return new LanState(true, server.getPort());
    }

    private static void disconnectPlayers(MinecraftServer server, Component message) {
        ServerPlayer[] players = server.getPlayerList().getPlayers().toArray(ServerPlayer[]::new);
        for (ServerPlayer player : players) {
            if (!isSingleplayerHost(server, player)) {
                disconnectPlayer(player, message);
            }
        }
        for (ServerPlayer player : players) {
            if (isSingleplayerHost(server, player)) {
                disconnectPlayer(player, message);
            }
        }
    }

    private static void disconnectPlayer(ServerPlayer player, Component message) {
        try {
            RestoreDisconnect.send(player.connection, message);
        } catch (RuntimeException exception) {
            MineBackup.LOGGER.warn(
                    "Failed to disconnect player '{}' for restore",
                    player.getGameProfile().getName(),
                    exception);
        }
    }

    private static boolean isSingleplayerHost(MinecraftServer server, ServerPlayer player) {
        GameProfile owner = server.getSingleplayerProfile();
        return owner != null && owner.getId().equals(player.getGameProfile().getId());
    }

    @Override
    public void close() {
        ClientHooks.clear();
        operationsAvailable = false;
        MinecraftServer current = server;
        if (current != null) {
            if (current.isSameThread()) {
                hotSave.stop(current);
            } else {
                try {
                    current.executeIfPossible(() -> hotSave.stop(current));
                } catch (RejectedExecutionException stopping) {
                    // SERVER_STOPPING owns cleanup if the server has stopped accepting tasks.
                }
            }
        }
        automaticBackups.close();
        cloud.close();
        operations.close();
        link.close();

        sidecarWorker.shutdownNow();
        coordinator.shutdownNow();
    }

    @Override
    public CompletionStage<com.leafuke.minebackup.api.v2.LinkedOperationStatus> observeOperation(
            UUID domain, UUID id) {
        return link.observe(domain, id)
                .handle(
                        (s, err) -> {
                            if (err != null)
                                return new com.leafuke.minebackup.api.v2.LinkedOperationStatus(
                                        domain,
                                        id,
                                        Optional.empty(),
                                        Optional.of(KnotLinkCommunicationException.failure(err)));
                            Optional<com.leafuke.minebackup.api.v2.CloudOperationResult> cloudResult = Optional.empty();
                            if (s.result() != null && Set.of("cloudUpload", "cloudHistoryPull").contains(s.kind())) {
                                try { cloudResult = Optional.of(CloudOperations.result(s, null)); }
                                catch (java.io.IOException | IllegalArgumentException invalid) {
                                    return new com.leafuke.minebackup.api.v2.LinkedOperationStatus(domain, id, Optional.empty(),
                                            Optional.of(new OperationFailure(OperationFailure.Code.PROTOCOL_ERROR, "invalid_message")));
                                }
                            }
                            return new com.leafuke.minebackup.api.v2.LinkedOperationStatus(
                                    domain,
                                    id,
                                    Optional.of(
                                            new com.leafuke.minebackup.api.v2.LinkedOperationStatus
                                                    .Snapshot(
                                                    s.kind(),
                                                    s.target(),
                                                    s.rev(),
                                                    s.state(),
                                                    s.result() == null
                                                            ? Optional.empty()
                                                            : Optional.of(
                                                                    s.result()
                                                                            .get("outcome")
                                                                            .getAsString()),
                                                    Optional.ofNullable(s.disk()),
                                                    s.recoveryPending(),
                                                    Optional.ofNullable(s.reopen()),
                                                    Optional.ofNullable(s.followUp()),
                                                    s.branchId() == null ? Optional.empty() : Optional.of(new com.leafuke.minebackup.api.v2.BranchTip(
                                                            new com.leafuke.minebackup.api.v2.BranchRef(domain, s.target(), s.branchId()), s.branchUpdateId())),
                                                    s.handoffConfirmed(), cloudResult,
                                                    "restore".equals(s.kind()) && s.result() != null
                                                            && "succeeded".equals(s.result().get("outcome").getAsString())
                                                            ? Optional.of(BackupId.of(s.result().get("backupRef").getAsString()))
                                                            : Optional.empty())),
                                    Optional.empty());
                        });
    }

    @Override
    public Optional<UUID> linkedDomainId(){return Optional.ofNullable(link.binding()).map(b->b.endpoint().domain());}

    @Override
    public Optional<String> linkedTargetRef() {
        return Optional.ofNullable(link.binding()).filter(b -> b.id() != null)
                .map(b -> b.choice().target());
    }

    @Override
    public int apiVersion() {
        return MineBackupApi.API_VERSION;
    }

    @Override
    public OperationHandle<BackupResult> backupCurrent(BackupRequest request) {
        return backupSelected(request, null);
    }

    public OperationHandle<BackupResult> backupSelected(BackupRequest request, InteropClient.Binding expected) {
        OperationHandle<BackupResult> handle = operations.startBackup(request, false, expected);
        rememberLocal(handle);
        automaticBackups.observeExternalBackup(handle);
        return handle;
    }

    @Override
    public com.leafuke.minebackup.api.v2.OperationHandle<com.leafuke.minebackup.api.v2.ProtectedBackupResult> backupProtectedCurrent(BackupRequest request) {
        var handle = operations.startBackup(request, true);
        rememberLocal(handle);
        automaticBackups.observeExternalBackup(handle);
        return handle.protectedView();
    }

    @Override
    public com.leafuke.minebackup.api.v2.OperationHandle<com.leafuke.minebackup.api.v2.BackupProtectionResult> setBackupProtection(
            com.leafuke.minebackup.api.v2.BackupProtectionRequest request) { return operations.protection(request, true); }

    @Override
    public java.util.concurrent.CompletionStage<com.leafuke.minebackup.api.v2.BackupProtectionResult> queryBackupProtection(
            com.leafuke.minebackup.api.v2.BackupProtectionRequest request) { return operations.protection(request, false).completion(); }

    @Override
    public CompletionStage<BackupView> listBackupView(String callerId, Optional<BranchRef> branch) {
        com.leafuke.minebackup.api.v2.CallerId.normalize(callerId);
        return BackupViews.read(knotLink, java.util.Objects.requireNonNull(branch));
    }

    @Override
    public CloudOperationHandle uploadBackup(String callerId, BackupReference backup) {
        return cloud.start(callerId, java.util.Objects.requireNonNull(backup), link.binding());
    }

    @Override
    public CloudOperationHandle pullCloudHistory(String callerId) {
        return cloud.start(callerId, null, link.binding());
    }

    public CloudOperationHandle cloudSelected(String callerId, BackupReference backup, InteropClient.Binding expected) {
        return cloud.start(callerId, backup, expected);
    }

    @Override
    public CompletionStage<BranchCatalogResult> listCurrentBranches(BranchCatalogRequest request) {
        return BranchCatalog.read(knotLink, java.util.Objects.requireNonNull(request)).thenApply(result -> {
            if (!dedicatedServer || request.tip().isEmpty() || result.entries().stream().noneMatch(entry ->
                    entry.selection().isPresent() && entry.state() != com.leafuke.minebackup.api.v2.BranchEntry.State.ALREADY_CURRENT)) return result;
            var restart = dedicatedRestore.availability(Config.get().dedicatedRestore(), Path.of("").toAbsolutePath());
            return restart.available() ? result : BranchCatalogResult.failed(
                    new OperationFailure(OperationFailure.Code.RESTART_UNAVAILABLE, restart.reason()));
        });
    }

    @Override
    public OperationHandle<BranchCheckoutResult> checkoutCurrentBranch(BranchCheckoutRequest request) {
        java.util.Objects.requireNonNull(request);
        var handle = operations.checkout(request);
        rememberLocal(handle);
        return handle;
    }

    @Override
    public OperationHandle<RestoreResult> restoreCurrent(RestoreRequest request) {
        return restoreSelected(request, null);
    }

    @Override
    public Optional<PreparedRestore> prepareRestore(BackupReference source, RestoreRequest request) {
        var binding = link.binding();
        if (binding == null || binding.id() == null || binding.world() != link.world()
                || !source.domainId().equals(binding.endpoint().domain())
                || !source.targetRef().equals(binding.choice().target())
                || !request.backupId().filter(source.backupId()::equals).isPresent()) return Optional.empty();
        UUID id = UUID.randomUUID();
        return Optional.of(new PreparedRestore(id, () -> restoreSelected(request, binding, id)));
    }

    public OperationHandle<RestoreResult> restoreSelected(RestoreRequest request, InteropClient.Binding expected) {
        return restoreSelected(request, expected, UUID.randomUUID());
    }

    private OperationHandle<RestoreResult> restoreSelected(RestoreRequest request,
            InteropClient.Binding expected, UUID id) {
        if (dedicatedServer && operationsAvailable) {
            DedicatedRestoreManager.Availability availability = dedicatedRestore.availability(
                    Config.get().dedicatedRestore(),
                    Path.of("").toAbsolutePath());
            if (!availability.available()) {
                return operations.rejectedRestore(id, request,
                        OperationFailure.Code.RESTART_UNAVAILABLE,
                        availability.reason());
            }
        }
        var handle = operations.restoreCurrent(request, expected, id);
        rememberLocal(handle);
        return handle;
    }

    public Optional<InternalRestoreHandle> pendingRestore() {
        return operations.pendingRestore();
    }

    public RestoreControlResult confirmPendingRestore() {
        return operations.pendingRestore()
                .map(InternalRestoreHandle::confirm)
                .orElse(RestoreControlResult.NOT_PENDING);
    }

    public RestoreControlResult cancelPendingRestore() {
        return operations.pendingRestore()
                .map(InternalRestoreHandle::cancel)
                .orElse(RestoreControlResult.NOT_PENDING);
    }

    public WorldAutomationEdit editAutomation(ServerPlayer player, WorldAutomationEdit base, Settings target) {
        MinecraftServer current = server;
        if (current == null || !current.isSameThread() || dedicatedServer || !operationsAvailable
                || player == null || current.getPlayerList().getPlayer(player.getUUID()) != player) {
            return WorldAutomationEdit.failed(WorldAutomationEdit.Status.CONTEXT_CHANGED);
        }
        if (!CommandPermissions.canUse(player.createCommandSourceStack(), CommandCapability.AUTOMATION)) {
            return WorldAutomationEdit.failed(WorldAutomationEdit.Status.FORBIDDEN);
        }
        synchronized (operations) {
            if (exit != null || !observedRestores.isEmpty()
                    || operations.activeSnapshot().filter(op -> op.type() == OperationType.RESTORE).isPresent()) {
                return WorldAutomationEdit.failed(WorldAutomationEdit.Status.CONTEXT_CHANGED);
            }
            return automaticBackups.edit(base, target, operations.restoreGeneration() + observedRestoreGeneration);
        }
    }

    public AutoBackupUpdateResult startAutomaticBackup(Duration interval) {
        return legacyResult(automaticBackups.start(interval, CurrentWorldAutomationMode.BACKUP));
    }

    public AutoBackupUpdateResult stopAutomaticBackup() {
        return legacyResult(automaticBackups.stop());
    }

    public AutomationUpdateResult startCurrentWorldAutomation(
            Duration interval,
            CurrentWorldAutomationMode mode) {
        return automaticBackups.start(interval, mode);
    }

    public AutomationUpdateResult stopCurrentWorldAutomation() {
        return automaticBackups.stop();
    }

    public AutoBackupState automaticBackupState() {
        return automaticBackups.state();
    }

    @Override
    public CurrentWorldAutomationState currentWorldAutomation() {
        return automaticBackups.automationState();
    }

    @Override
    public CompletionStage<BackupCatalogResult> listCurrentBackups(BackupCatalogRequest request) {
        return operations.listCurrentBackups(request);
    }

    @Override
    public CompletionStage<BackupCatalogDetailsResult> listCurrentBackupDetails(BackupCatalogRequest request) {
        return operations.listCurrentBackupDetails(request);
    }

    private final BackendQueries sharedBackendQueries =
            new BackendQueries(
                    knotLink::query,
                    () -> this,
                    () ->
                            link.signalConnected()
                                    ? com.leafuke.minebackup.api.v2.BackendStatusResult.ChannelState
                                            .CONNECTED
                                    : com.leafuke.minebackup.api.v2.BackendStatusResult.ChannelState
                                            .UNKNOWN);

    @Override
    public CompletionStage<com.leafuke.minebackup.api.v2.BackendCapabilitiesResult> backendCapabilities(
            com.leafuke.minebackup.api.v2.BackendCapabilitiesRequest request) {
        java.util.Objects.requireNonNull(request, "request");
        return knotLink.capabilities(request.refresh());
    }

    @Override
    public CompletionStage<com.leafuke.minebackup.api.v2.BackendStatusResult> backendStatus(
            com.leafuke.minebackup.api.v2.BackendStatusRequest request) {
        java.util.Objects.requireNonNull(request, "request");
        return sharedBackendQueries.status();
    }

    @Override
    public com.leafuke.minebackup.api.v2.RestoreCancelResult cancelRestore(
            com.leafuke.minebackup.api.v2.RestoreCancelRequest request) {
        var result = operations.cancelRestore(request);
        MineBackup.LOGGER.debug("Restore cancellation by {} for {}: {}",
                request.callerId(), request.requestId(), result);
        return result;
    }

    @Override
    public RuntimeStatus runtimeStatus() {
        RuntimeEnvironment environment = server == null
                ? RuntimeEnvironment.NONE
                : dedicatedServer ? RuntimeEnvironment.DEDICATED : RuntimeEnvironment.INTEGRATED;
        DedicatedRestoreManager.Availability availability = dedicatedServer
                ? dedicatedRestore.availability(
                        Config.get().dedicatedRestore(),
                        Path.of("").toAbsolutePath())
                : new DedicatedRestoreManager.Availability(
                        false,
                        "Not running on a dedicated server",
                        new com.leafuke.minebackup.dedicated.RestartScriptResolver.Resolution(
                                false, null, java.util.List.of(), "Not dedicated"));
        return new RuntimeStatus(
                environment,
                operationsAvailable,
                dedicatedServer && availability.available(),
                dedicatedServer && availability.available()
                        ? Optional.empty()
                        : Optional.of(availability.reason()),
                operations.activeSnapshot(),
                automaticBackups.state(),
                dedicatedRestore.lastStatus());
    }

    private CurrentWorldOperationCoordinator.CountdownListener countdownListener() {
        return new CurrentWorldOperationCoordinator.CountdownListener() {
            @Override
            public void onStarted(InternalRestoreHandle handle, int seconds) {
                if (handle instanceof RestoreOperationHandle restore) restore.announcedCountdown = true;
                var presentation = operations.activePresentation();
                feedback.optional(
                        presentation,
                        MessageSlot.RESTORE_COUNTDOWN_STARTED,
                        Component.translatable("minebackup.message.restore.countdown.started", seconds),
                        seconds);
                if (presentation.feedbackPolicy() != com.leafuke.minebackup.api.v2.FeedbackPolicy.CALLER_MANAGED
                        && presentation.template(MessageSlot.RESTORE_COUNTDOWN_STARTED).isEmpty()) {
                    announceRestoreBackup(handle);
                }
            }

            @Override
            public void onTick(InternalRestoreHandle handle, int seconds) {
                MinecraftServer owner = server;
                var presentation = operations.activePresentation();
                if (owner == null || presentation.feedbackPolicy() == com.leafuke.minebackup.api.v2.FeedbackPolicy.CALLER_MANAGED) return;
                var message = feedback.resolve(presentation, MessageSlot.RESTORE_COUNTDOWN_TICK,
                        Component.translatable("minebackup.message.restore.countdown.tick", seconds), seconds);
                var confirm = feedback.resolve(presentation, MessageSlot.RESTORE_CONFIRM,
                        Component.translatable("minebackup.message.restore.countdown.confirm"));
                var cancel = feedback.resolve(presentation, MessageSlot.RESTORE_CANCEL,
                        Component.translatable("minebackup.message.restore.countdown.cancel"));
                owner.executeIfPossible(() -> {
                    if (owner != server || handle.phase() != com.leafuke.minebackup.api.v2.OperationPhase.COUNTING_DOWN) return;
                    var controls = message.copy().append(" ").append(actionLink(confirm, "/mb confirm"))
                            .append(" ").append(actionLink(cancel, "/mb stop"));
                    owner.sendSystemMessage(message);
                    for (var player : owner.getPlayerList().getPlayers()) {
                        player.sendSystemMessage(CommandPermissions.canUse(player.createCommandSourceStack(),
                                CommandCapability.RESTORE) ? controls : message);
                    }
                });
            }

            @Override
            public void onConfirmed(InternalRestoreHandle handle) {
                // onSubmitted emits the single player-facing transition message.
            }

            @Override
            public void onCancelled(InternalRestoreHandle handle) {
                feedback.optional(
                        handle instanceof RestoreOperationHandle restore ? restore.request().presentation()
                                : com.leafuke.minebackup.api.v2.OperationPresentation.defaults(),
                        MessageSlot.RESTORE_CANCEL,
                        Component.translatable("minebackup.message.restore.countdown.cancelled"));
            }

            @Override
            public void onSubmitted(InternalRestoreHandle handle) {
                if (handle instanceof RestoreOperationHandle restore && restore.announcedCountdown
                        && restore.request().presentation().feedbackPolicy() != com.leafuke.minebackup.api.v2.FeedbackPolicy.CALLER_MANAGED)
                    feedback.broadcast(Component.translatable("minebackup.message.restore.countdown.submitting"));
            }
        };
    }

    private void announceRestoreBackup(InternalRestoreHandle handle) {
        MinecraftServer owner = server;
        var binding = link.binding();
        String reference = operations.requestedBackup(handle.id());
        if (owner == null || binding == null || reference.isBlank()) {
            return;
        }
        link.backupName(binding, binding.choice().target(), reference).thenAccept(name ->
                owner.executeIfPossible(() -> {
                    if (owner != server || link.binding() != binding
                            || handle.phase() != com.leafuke.minebackup.api.v2.OperationPhase.COUNTING_DOWN
                            || operations.activeRestore().orElse(null) != handle) {
                        return;
                    }
                    Component message = Component.translatableWithFallback(
                            "minebackup.message.restore.countdown.backup", "Backup selected for restore: %s",
                            Component.literal(name.isBlank() ? reference : name));
                    owner.sendSystemMessage(message);
                    for (var player : owner.getPlayerList().getPlayers()) {
                        if (CommandPermissions.canUse(player.createCommandSourceStack(), CommandCapability.RESTORE)) {
                            player.sendSystemMessage(message);
                        }
                    }
                }));
    }

    private static MutableComponent actionLink(String translationKey, String command) {
        return actionLink(Component.translatable(translationKey), command);
    }

    private static MutableComponent actionLink(Component label, String command) {
        return label.copy().withStyle(style -> style
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        label))
                .withUnderlined(true));
    }

    private void rememberLocal(OperationHandle<?> handle) {
        var b = link.binding();
        if (b != null && !handle.phase().isTerminal())
            chatFor(handle.id(), b, b.choice().target(), false);
    }

    private OperationHandle<BackupResult> submitAutomatic(BackupRequest request) {
        MinecraftServer owner = server;
        String world = currentWorldName;
        var handle = operations.backupCurrent(request);
        rememberLocal(handle);
        if (owner != null) handle.completion().thenAccept(result -> result.failure().ifPresent(failure -> {
            if (failure.code() == OperationFailure.Code.BUSY) return;
            owner.executeIfPossible(() -> {
                if (owner == server && operationsAvailable && !presented(handle.id())) {
                    var detail = com.leafuke.minebackup.command.FailureMessages.detail(failure, handle.id().toString().substring(0, 8));
                    feedback.broadcastOnServer(owner, Component.translatable("minebackup.broadcast.backup.notice", world, detail));
                }
            });
        }));
        return handle;
    }

    private void broadcastAutomationReminder() {
        MinecraftServer current = server;
        if (current == null) {
            return;
        }
        current.executeIfPossible(() -> {
            if (server != current) {
                return;
            }
            var players = current.getPlayerList().getPlayers();
            if (players.isEmpty()) {
                MineBackup.LOGGER.info(
                        "Current-world backup reminder became due with no players online.");
                return;
            }
            for (ServerPlayer player : players) {
                MutableComponent message = Component.translatable(
                        "minebackup.message.auto.reminder");
                if (CommandPermissions.canUse(
                        player.createCommandSourceStack(),
                        CommandCapability.BACKUP)) {
                    message.append(Component.literal(" "));
                    message.append(actionLink(
                            "minebackup.message.auto.reminder.backup",
                            "/mb backup"));
                }
                player.sendSystemMessage(message);
            }
        });
    }

    private static AutoBackupUpdateResult legacyResult(AutomationUpdateResult result) {
        CurrentWorldAutomationState state = result.state();
        AutoBackupState legacy = state.mode() == CurrentWorldAutomationMode.BACKUP
                ? new AutoBackupState(true, state.interval(), state.nextRun())
                : AutoBackupState.disabled();
        return new AutoBackupUpdateResult(result.success(), legacy, result.failure());
    }

    private void broadcast(Component message) {
        feedback.broadcast(message);
    }

    private static ThreadFactory daemonThreadFactory() {
        return task -> {
            Thread thread = new Thread(task, "minebackup-restore-coordinator");
            thread.setDaemon(true);
            return thread;
        };
    }

    private record LanState(boolean reopen, int port) {
    }

}
