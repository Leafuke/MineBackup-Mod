package com.leafuke.minebackup.client;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.config.Config;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

public final class LanAutoReconnectController {

    private static ServerData lastLanServer;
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

    public static void onClientTick(Minecraft client) {
        if (client.level != null) {
            trackCurrentServer(client);
            return;
        }

        Config.ClientReconnect config = Config.get().clientReconnect();
        if (!config.enabled()) {
            clearAll();
            return;
        }
        if (client.getSingleplayerServer() != null) {
            clearAll();
            return;
        }
        if (session != null) {
            tickReconnect(client, session);
            return;
        }
        if (client.screen instanceof ConnectScreen) {
            return;
        }
        if (!(client.screen instanceof DisconnectedScreen disconnectedScreen)) {
            clearAll();
            return;
        }
        if (lastLanServer == null || lastLanAddress == null) {
            return;
        }
        if (!hasRestoreKick(disconnectedScreen.getNarrationMessage())) {
            clearAll();
            return;
        }

        session = new Session(config);
        MineBackup.LOGGER.info("Detected MineBackup LAN restore disconnect; auto reconnect started.");
    }

    private static void trackCurrentServer(Minecraft client) {
        ServerData current = client.getCurrentServer();
        if (current == null || !current.isLan() || current.ip == null || current.ip.isBlank()) {
            clearAll();
            return;
        }
        lastLanServer = current;
        lastLanAddress = current.ip;
        session = null;
    }

    private static void tickReconnect(Minecraft client, Session active) {
        if (active.timedOutOnTick()) {
            int timedOutAfter = active.elapsedTicks;
            clearAll();
            MineBackup.LOGGER.warn("LAN auto reconnect timed out after {} ticks.", timedOutAfter);
            reconnectNotice(client, "minebackup.message.lan.reconnect.timeout");
            return;
        }
        if (client.screen instanceof ConnectScreen) {
            return;
        }
        if (!(client.screen instanceof DisconnectedScreen)) {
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

    private static ServerData newLanServer(String name, String address) throws ReflectiveOperationException {
        try {
            return ServerData.class.getConstructor(String.class, String.class, boolean.class)
                    .newInstance(name, address, true);
        } catch (NoSuchMethodException legacyConstructorRemoved) {
            Class<?> type = Class.forName(ServerData.class.getName() + "$Type");
            for (Object value : type.getEnumConstants()) {
                if (((Enum<?>) value).name().equals("LAN")) {
                    return ServerData.class.getConstructor(String.class, String.class, type)
                            .newInstance(name, address, value);
                }
            }
            throw legacyConstructorRemoved;
        }
    }

    private static boolean attemptReconnect(Minecraft client, int attempt) {
        if (lastLanServer == null || lastLanAddress == null || !ServerAddress.isValidAddress(lastLanAddress)) {
            MineBackup.LOGGER.warn("LAN reconnect target is invalid.");
            return false;
        }
        try {
            ServerAddress address = ServerAddress.parseString(lastLanAddress);
            ServerData target = newLanServer(lastLanServer.name, lastLanAddress);
            target.copyFrom(lastLanServer);
            MineBackup.LOGGER.info("LAN reconnect attempt {} to {}", attempt, lastLanAddress);
            ConnectScreen.startConnecting(client.screen, client, address, target, false);
            return true;
        } catch (ReflectiveOperationException | RuntimeException exception) {
            MineBackup.LOGGER.warn("Failed to start LAN reconnect", exception);
            return false;
        }
    }

    private static void reconnectNotice(Minecraft client, String key) {
        if (client.screen instanceof DisconnectedScreen previous)
            client.setScreen(new AlertScreen(() -> client.setScreen(previous),
                    Component.translatable("minebackup.message.lan.reconnect.title"), Component.translatable(key)));
    }

    private static boolean hasRestoreKick(Component component) {
        if (component == null) {
            return false;
        }
        if (component.getContents() instanceof TranslatableContents translatable
                && ("minebackup.message.restore.kick".equals(translatable.getKey()) || "minebackup.message.restore.kick_custom".equals(translatable.getKey()))) {
            return true;
        }
        for (Component sibling : component.getSiblings()) {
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
