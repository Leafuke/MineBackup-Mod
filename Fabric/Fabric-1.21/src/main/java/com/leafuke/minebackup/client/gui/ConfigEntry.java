package com.leafuke.minebackup.client.gui;

import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.util.InputUtil;

public final class ConfigEntry {
    private static ClientPlayNetworkHandler requestedConnection;

    private ConfigEntry() {}

    public static void register() {
        KeyBinding open = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "minebackup.config.key", InputUtil.UNKNOWN_KEY.getCode(), KeyBinding.MISC_CATEGORY));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) ->
                dispatcher.register(ClientCommandManager.literal("mbconfig").executes(context -> {
                    MinecraftClient client = context.getSource().getClient();
                    // Chat closes after dispatch. Open only after that screen has gone away.
                    requestedConnection = client.getNetworkHandler();
                    return 1;
                })));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            var connection = requestedConnection;
            requestedConnection = null;
            if (connection != null && connection == client.getNetworkHandler()) openInWorld(client);
            while (open.wasPressed()) openInWorld(client);
        });
    }

    private static void openInWorld(MinecraftClient client) {
        if (client.player != null && client.world != null && client.currentScreen == null) {
            client.setScreen(new MineBackupConfigScreen(null));
        }
    }
}
