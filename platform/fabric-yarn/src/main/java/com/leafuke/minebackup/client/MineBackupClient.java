package com.leafuke.minebackup.client;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.compat.TextEvents;
import com.leafuke.minebackup.config.Config;
import com.leafuke.minebackup.client.gui.ConfigEntry;
import com.leafuke.minebackup.restore.RestoreSession;
import com.leafuke.minebackup.update.UpdateChecker;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.text.MutableText;

import java.util.concurrent.atomic.AtomicReference;

public final class MineBackupClient implements ClientModInitializer {
    private final AtomicReference<UpdateChecker.Result> updateResult = new AtomicReference<>();
    private boolean updatePromptShown;

    @Override
    public void onInitializeClient() {
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTING.register(
                server ->
                        WorldOpenGate.opened(
                                server.getSavePath(
                                        net.minecraft.util.WorldSavePath.ROOT)));
        LinkStatusScreen.registerNetwork();
        ConfigEntry.register();
        Config.Snapshot config = Config.load();
        ClientHooks.register(new ClientHooks.Handler() {
            @Override
            public void requestRejoin(RestoreSession.RejoinInfo info, RestoreUiMessages messages,
                    java.util.function.BooleanSupplier current, java.util.function.BiConsumer<Boolean, String> completion) {
                ClientRejoinController.requestRejoin(MinecraftClient.getInstance(), info, messages, current, completion);
            }

            @Override
            public void showRestoreNotice(Text message, java.util.function.BooleanSupplier current) {
                MinecraftClient client = MinecraftClient.getInstance();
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

        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> MineBackup.shutdownClient());
    }

    private void onClientTick(MinecraftClient client) {
        showUpdateMessage(client);
        LanAutoReconnectController.onClientTick(client);
        ClientRejoinController.onClientTick(client);
    }

    private void showUpdateMessage(MinecraftClient client) {
        if (updatePromptShown || client.player == null || client.world == null) {
            return;
        }
        UpdateChecker.Result result = updateResult.get();
        if (result == null) {
            return;
        }

        MutableText message = Text.translatable(
                        "minebackup.message.update.available",
                        result.latestVersion())
                .styled(style -> style
                        .withClickEvent(TextEvents.openUrl(result.releaseUri()))
                        .withHoverEvent(TextEvents.showText(
                                Text.translatable("minebackup.message.update.hover"))));
        client.inGameHud.getChatHud().addMessage(message);
        updatePromptShown = true;
    }
}
