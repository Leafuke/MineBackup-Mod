package com.leafuke.minebackup.client.gui;

import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.platform.InputConstants;

public final class ConfigEntry {
    private ConfigEntry() {}

    public static void register() {
        KeyMapping open = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "minebackup.config.key", InputConstants.UNKNOWN.getValue(), KeyMapping.Category.MISC));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) ->
                dispatcher.register(ClientCommandManager.literal("mbconfig").executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    var connection = client.getConnection();
                    // Chat closes after dispatch. Open only after that screen has gone away.
                    client.schedule(() -> {
                        if (connection == client.getConnection()) openInWorld(client);
                    });
                    return 1;
                })));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (open.consumeClick()) openInWorld(client);
        });
    }

    private static void openInWorld(Minecraft client) {
        if (client.player != null && client.level != null && client.screen == null) {
            client.setScreen(new MineBackupConfigScreen(null));
        }
    }
}
