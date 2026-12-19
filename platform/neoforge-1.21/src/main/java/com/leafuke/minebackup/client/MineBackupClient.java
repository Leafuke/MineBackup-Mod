package com.leafuke.minebackup.client;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.compat.TextEvents;
import com.leafuke.minebackup.config.Config;
import com.leafuke.minebackup.client.gui.ConfigEntry;
import com.leafuke.minebackup.restore.RestoreSession;
import com.leafuke.minebackup.update.UpdateChecker;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;

import com.leafuke.minebackup.client.gui.MineBackupConfigScreen;

import java.util.concurrent.atomic.AtomicReference;

@EventBusSubscriber(modid = MineBackup.MOD_ID, value = Dist.CLIENT)
public final class MineBackupClient {
    private static final AtomicReference<UpdateChecker.Result> updateResult = new AtomicReference<>();
    private static boolean updatePromptShown;

    public static void initialize(IEventBus modEventBus, ModContainer container) {
        NeoForge.EVENT_BUS.addListener((ServerStartingEvent event) ->
                WorldOpenGate.opened(event.getServer().getWorldPath(LevelResource.ROOT)));
        LinkStatusScreen.registerNetwork();
        ConfigEntry.register(modEventBus);
        container.registerExtensionPoint(IConfigScreenFactory.class, (ignored, parent) ->
                new MineBackupConfigScreen(parent));
        Config.Snapshot config = Config.load();
        ClientHooks.register(new ClientHooks.Handler() {
            @Override
            public void requestRejoin(RestoreSession.RejoinInfo info, RestoreUiMessages messages,
                    java.util.function.BooleanSupplier current, java.util.function.BiConsumer<Boolean, String> completion) {
                ClientRejoinController.requestRejoin(Minecraft.getInstance(), info, messages, current, completion);
            }

            @Override
            public void showRestoreNotice(Component message, java.util.function.BooleanSupplier current) {
                Minecraft client = Minecraft.getInstance();
                client.execute(() -> {
                    if (current.getAsBoolean()) ClientRejoinController.showNotice(client, message);
                });
            }
        });

        if (config.updateCheckEnabled()) {
            new UpdateChecker().check().thenAccept(result -> result
                    .filter(UpdateChecker.Result::updateAvailable)
                    .ifPresent(updateResult::set));
        } else {
            MineBackup.LOGGER.info("MineBackup update check is disabled.");
        }

    }

    @SubscribeEvent
    public static void onGameShuttingDown(GameShuttingDownEvent event) {
        MineBackup.shutdownClient();
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft client = Minecraft.getInstance();
        ConfigEntry.tick(client);
        showUpdateMessage(client);
        LanAutoReconnectController.onClientTick(client);
        ClientRejoinController.onClientTick(client);
    }

    private static void showUpdateMessage(Minecraft client) {
        if (updatePromptShown || client.player == null || client.level == null) {
            return;
        }
        UpdateChecker.Result result = updateResult.get();
        if (result == null) {
            return;
        }

        MutableComponent message = Component.translatable(
                        "minebackup.message.update.available",
                        result.latestVersion())
                .withStyle(style -> style
                        .withClickEvent(TextEvents.openUrl(result.releaseUri()))
                        .withHoverEvent(TextEvents.showText(
                                Component.translatable("minebackup.message.update.hover"))));
        client.gui.getChat().addMessage(message);
        updatePromptShown = true;
    }
}
