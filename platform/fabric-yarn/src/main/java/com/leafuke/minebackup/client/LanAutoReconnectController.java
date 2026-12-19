package com.leafuke.minebackup.client;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.config.Config;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.screen.NoticeScreen;
import net.minecraft.client.gui.screen.DisconnectedScreen;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;

public final class LanAutoReconnectController {

    private static ServerInfo lastLanServer;
    private static String lastLanAddress;
    private static Session session;

    static final class Session {
        final Config.ClientReconnect settings;
        int waitTicks;
        int elapsedTicks;
        int attempts;

        Session(Config.ClientReconnect settings) {
            this.settings = settings;
            waitTicks = settings.initialDelayTicks();
        }

        boolean timedOutOnTick() {
            return ++elapsedTicks >= settings.maxDurationTicks();
        }

        boolean readyOnDisconnectedScreen() {
            if (waitTicks == 0) return true;
            waitTicks--;
            return false;
        }

        void attempted() {
            attempts++;
            waitTicks = settings.retryIntervalTicks();
        }
    }

    private LanAutoReconnectController() {
    }

    public static void onClientTick(MinecraftClient client) {
        if (client.world != null) {
            trackCurrentServer(client);
            return;
        }

        Config.ClientReconnect config = Config.get().clientReconnect();
        if (!config.enabled()) {
            clearAll();
            return;
        }
        if (client.getServer() != null) {
            clearAll();
            return;
        }
        if (session != null) {
            tickReconnect(client, session);
            return;
        }
        if (client.currentScreen instanceof ConnectScreen) {
            return;
        }
        if (!(client.currentScreen instanceof DisconnectedScreen disconnectedScreen)) {
            clearAll();
            return;
        }
        if (lastLanServer == null || lastLanAddress == null) {
            return;
        }
        if (!hasRestoreKick(disconnectedScreen.getNarratedTitle())) {
            clearAll();
            return;
        }

        session = new Session(config);
        MineBackup.LOGGER.info("Detected MineBackup LAN restore disconnect; auto reconnect started.");
    }

    private static void trackCurrentServer(MinecraftClient client) {
        ServerInfo current = client.getCurrentServerEntry();
        if (current == null || !current.isLocal() || current.address == null || current.address.isBlank()) {
            clearAll();
            return;
        }
        lastLanServer = current;
        lastLanAddress = current.address;
        session = null;
    }

    private static void tickReconnect(MinecraftClient client, Session active) {
        if (active.timedOutOnTick()) {
            int timedOutAfter = active.elapsedTicks;
            clearAll();
            MineBackup.LOGGER.warn("LAN auto reconnect timed out after {} ticks.", timedOutAfter);
            reconnectNotice(client, "minebackup.message.lan.reconnect.timeout");
            return;
        }
        if (client.currentScreen instanceof ConnectScreen) {
            return;
        }
        if (!(client.currentScreen instanceof DisconnectedScreen)) {
            clearAll();
            return;
        }
        if (!active.readyOnDisconnectedScreen()) return;
        if (!attemptReconnect(client, active.attempts + 1)) {
            clearAll();
            reconnectNotice(client, "minebackup.message.lan.reconnect.failed");
            return;
        }
        active.attempted();
    }

    private static boolean attemptReconnect(MinecraftClient client, int attempt) {
        if (lastLanServer == null || lastLanAddress == null || !ServerAddress.isValid(lastLanAddress)) {
            MineBackup.LOGGER.warn("LAN reconnect target is invalid.");
            return false;
        }
        try {
            ServerAddress address = ServerAddress.parse(lastLanAddress);
            ServerInfo target = new ServerInfo(lastLanServer.name, lastLanAddress, ServerInfo.ServerType.LAN);
            target.copyFrom(lastLanServer);
            MineBackup.LOGGER.info("LAN reconnect attempt {} to {}", attempt, lastLanAddress);
            ConnectScreen.connect(client.currentScreen, client, address, target, false, null);
            return true;
        } catch (RuntimeException exception) {
            MineBackup.LOGGER.warn("Failed to start LAN reconnect", exception);
            return false;
        }
    }

    private static void reconnectNotice(MinecraftClient client, String key) {
        if (client.currentScreen instanceof DisconnectedScreen previous)
            client.setScreen(new NoticeScreen(() -> client.setScreen(previous),
                    Text.translatable("minebackup.message.lan.reconnect.title"), Text.translatable(key)));
    }

    private static boolean hasRestoreKick(Text component) {
        if (component == null) {
            return false;
        }
        if (component.getContent() instanceof TranslatableTextContent translatable
                && ("minebackup.message.restore.kick".equals(translatable.getKey()) || "minebackup.message.restore.kick_custom".equals(translatable.getKey()))) {
            return true;
        }
        for (Text sibling : component.getSiblings()) {
            if (hasRestoreKick(sibling)) {
                return true;
            }
        }
        return false;
    }

    private static void clearAll() {
        lastLanServer = null;
        lastLanAddress = null;
        session = null;
    }
}
