package com.leafuke.minebackup.client;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.config.Config;
import com.leafuke.minebackup.restore.RestoreSession;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.MessageScreen;
import net.minecraft.client.gui.screen.NoticeScreen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.world.SelectWorldScreen;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.text.Text;
import net.minecraft.world.GameMode;

public final class ClientRejoinController {
    private static final int REJOIN_DELAY_TICKS = 1;
    private static final int REJOIN_DEADLINE_TICKS = 500;
    private static final int LAN_REOPEN_INITIAL_DELAY_TICKS = 20;

    private static State state = State.IDLE;
    private static RestoreSession.RejoinInfo rejoinInfo;
    private static RestoreUiMessages uiMessages;
    private static int delayTicks;
    private static int elapsedTicks;
    private static java.util.function.BooleanSupplier currentSession = () -> true;
    private static java.util.function.BiConsumer<Boolean, String> completion = null;
    private static long clientGeneration;

    private static Config.HostReopen lanReopenSettings;
    private static int lanReopenWaitTicks;
    private static int lanReopenAttempts;
    private static int lanReopenPort = -1;
    private static boolean randomFallbackTried;

    private ClientRejoinController() {
    }

    public static void requestRejoin(MinecraftClient client, RestoreSession.RejoinInfo info, RestoreUiMessages messages,
            java.util.function.BooleanSupplier current, java.util.function.BiConsumer<Boolean, String> finished) {
        client.execute(
                () -> {
                    if (!current.getAsBoolean()) return;
                    if (state != State.IDLE) {
                        MineBackup.LOGGER.warn("Rejected duplicate client rejoin request.");
                        return;
                    }
                    state = State.DELAYING;
                    currentSession = current;
                    completion = finished;
                    clientGeneration++;
                    uiMessages = messages;
                    String levelId = sanitizeLevelId(info.levelId());
                    if (levelId == null) {
                        finishFailure(client, "invalid_level_id");
                        return;
                    }

                    rejoinInfo =
                            new RestoreSession.RejoinInfo(
                                    levelId, info.reopenLan(), info.lanPort());
                    delayTicks = REJOIN_DELAY_TICKS;
                    elapsedTicks = 0;

                    if (client.world != null) {
                        resetRejoinState();
                        finished.accept(false, "world_changed");
                        return;
                    }
                });
    }

    static void showNotice(MinecraftClient client, Text message) {
        if (client.player != null) {
            sendClientMessage(client, message);
            return;
        }
        client.setScreen(new NoticeScreen(() -> client.setScreen(new LinkStatusScreen(
                new SelectWorldScreen(new TitleScreen()), null)), Text.translatable("minebackup.interop.title"),
                message, Text.translatable("minebackup.interop.view_status"), true));
    }

    public static void onClientTick(MinecraftClient client) {
        tickLanReopen(client);
        if (state == State.IDLE) {
            return;
        }

        if (!currentSession.getAsBoolean()) {
            var abandoned = completion;
            resetRejoinState();
            resetLanReopenState();
            abandoned.accept(false, "world_changed");
            return;
        }
        elapsedTicks++;
        if (elapsedTicks >= REJOIN_DEADLINE_TICKS) {
            finishFailure(client, "timeout");
            return;
        }

        if (state == State.OPENING) {
            if (client.world != null && client.player != null) {
                var joined=client.getServer();
                if(joined==null || rejoinInfo==null || !joined.getSavePath(net.minecraft.util.WorldSavePath.ROOT)
                        .toAbsolutePath().normalize().equals(client.getLevelStorage().getSavesDirectory().resolve(rejoinInfo.levelId()).toAbsolutePath().normalize())){
                    var finish=completion;
                    resetRejoinState();resetLanReopenState();
                    finish.accept(false,"world_changed");
                }else finishSuccess(client);
            }
            return;
        }

        if (client.getServer() != null) {
            return;
        }
        if (delayTicks > 0) {
            delayTicks--;
            return;
        }
        attemptOpenWorld(client);
    }

    private static void attemptOpenWorld(MinecraftClient client) {
        RestoreSession.RejoinInfo info = rejoinInfo;
        if (info == null) {
            finishFailure(client, "missing_session");
            return;
        }

        String levelId = sanitizeLevelId(info.levelId());
        if (levelId == null) {
            finishFailure(client, "invalid_level_id");
            return;
        }
        state = State.OPENING;
        client.setScreen(new MessageScreen(uiMessages.rejoining()));
        try {
            long generation = clientGeneration;
            WorldOpenGate.automatic(
                    () ->
                            client.createIntegratedServerLoader()
                                    .start(
                                            levelId,
                                            () ->
                                                    client.execute(
                                                            () -> {
                                                                if (clientGeneration == generation
                                                                        && currentSession
                                                                                .getAsBoolean())
                                                                    finishFailure(
                                                                            client, "cancelled");
                                                            })));
        } catch (RuntimeException exception) {
            MineBackup.LOGGER.warn("Opening the restored world failed", exception);

            finishFailure(client, "open_failed");
        }
    }

    private static void finishSuccess(MinecraftClient client) {
        if (!currentSession.getAsBoolean()) {
            var abandoned = completion;
            resetRejoinState();
            resetLanReopenState();
            abandoned.accept(false, "world_changed");
            return;
        }
        if (state != State.OPENING) {
            return;
        }
        RestoreSession.RejoinInfo completedInfo = rejoinInfo;
        Text successMessage = uiMessages == null
                ? Text.translatable("minebackup.message.restore.success_overlay")
                : uiMessages.succeeded();
        var finished = completion;
        resetRejoinState();
        if (completedInfo != null) {
            scheduleLanReopen(completedInfo);
        }
        finished.accept(true, null);
        sendClientMessage(client, successMessage);
    }

    private static void finishFailure(MinecraftClient client, String reason) {
        if (!currentSession.getAsBoolean()) {
            var abandoned = completion;
            resetRejoinState();
            resetLanReopenState();
            abandoned.accept(false, "world_changed");
            return;
        }
        if (state == State.IDLE) {
            return;
        }
        var finished = completion;
        var messages = uiMessages;
        resetRejoinState();
        resetLanReopenState();
        finished.accept(false, reason);

        // Show user-friendly error message
        Text errorMessage = Text.translatable(
                "minebackup.message.restore.rejoin_error." + reason);
        showNotice(client, messages == null ? errorMessage : messages.failureMessage().apply(errorMessage));
    }

    private static void resetRejoinState() {
        clientGeneration++;
        currentSession = () -> true;
        completion = null;
        state = State.IDLE;
        rejoinInfo = null;
        uiMessages = null;
        delayTicks = 0;
        elapsedTicks = 0;
    }

    private static void scheduleLanReopen(RestoreSession.RejoinInfo info) {
        Config.HostReopen config = Config.get().hostReopen();
        if (!config.enabled() || !info.reopenLan()) {
            resetLanReopenState();
            return;
        }
        lanReopenSettings = config;
        lanReopenPort = info.lanPort();
        lanReopenWaitTicks = LAN_REOPEN_INITIAL_DELAY_TICKS;
        lanReopenAttempts = 0;
        randomFallbackTried = false;
    }

    private static void tickLanReopen(MinecraftClient client) {
        if (lanReopenSettings == null || client.world == null) {
            return;
        }
        IntegratedServer server = client.getServer();
        if (server == null) {
            return;
        }
        if (server.isRemote()) {
            resetLanReopenState();
            return;
        }
        if (lanReopenWaitTicks > 0) {
            lanReopenWaitTicks--;
            return;
        }

        int targetPort = lanReopenPort;
        if (targetPort <= 0) {
            targetPort = findAvailablePort();
            lanReopenPort = targetPort;
        }
        if (targetPort <= 0) {
            finishLanReopenFailure(client);
            return;
        }

        if (publishLan(server, targetPort)) {
            resetLanReopenState();
            sendClientMessage(client, Text.translatable(
                    "minebackup.message.lan.reopen.success",
                    targetPort));
            return;
        }

        Config.HostReopen config = lanReopenSettings;
        lanReopenAttempts++;
        if (lanReopenAttempts < config.retryCount()) {
            lanReopenWaitTicks = config.retryIntervalTicks();
            return;
        }
        if (!randomFallbackTried && config.allowRandomPortFallback()) {
            int fallbackPort = findAvailablePort();
            if (fallbackPort > 0 && fallbackPort != lanReopenPort) {
                lanReopenPort = fallbackPort;
                lanReopenAttempts = 0;
                randomFallbackTried = true;
                lanReopenWaitTicks = config.retryIntervalTicks();
                sendClientMessage(client, Text.translatable(
                        "minebackup.message.lan.reopen.fallback",
                        fallbackPort));
                return;
            }
        }
        finishLanReopenFailure(client);
    }

    private static boolean publishLan(IntegratedServer server, int port) {
        try {
            GameMode gameType = server.getDefaultGameMode();
            boolean allowCommands = server.getPlayerManager().areCheatsAllowed();
            return server.openToLan(gameType, allowCommands, port);
        } catch (RuntimeException exception) {
            MineBackup.LOGGER.warn("Failed to reopen LAN after restore", exception);
            return false;
        }
    }

    private static void finishLanReopenFailure(MinecraftClient client) {
        resetLanReopenState();
        sendClientMessage(client, Text.translatable("minebackup.message.lan.reopen.failed"));
    }

    private static void sendClientMessage(MinecraftClient client, Text message) {
        if (client.player != null) {
            try {
                client.player.sendMessage(message, false);
            } catch (RuntimeException | LinkageError exception) {
                MineBackup.LOGGER.warn("Failed to display client restore message", exception);
            }
        }
    }

    private static void resetLanReopenState() {
        lanReopenSettings = null;
        lanReopenWaitTicks = 0;
        lanReopenAttempts = 0;
        lanReopenPort = -1;
        randomFallbackTried = false;
    }

    private static String sanitizeLevelId(String rawLevelId) {
        if (rawLevelId == null) {
            return null;
        }
        String normalized = rawLevelId.trim();
        if (normalized.isEmpty()
                || ".".equals(normalized)
                || "..".equals(normalized)
                || normalized.contains("/")
                || normalized.contains("\\")) {
            return null;
        }
        return normalized;
    }

    private enum State {
        IDLE,
        DELAYING,
        OPENING
    }

    private static int findAvailablePort() {
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (java.io.IOException e) {
            return -1;
        }
    }
}
