package com.leafuke.minebackup.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;

public final class ConfigEntry {
    private static KeyMapping open;
    private ConfigEntry() {}

    public static void register(IEventBus modBus, ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class,
                (ignored, previous) -> new MineBackupConfigScreen(previous));
        modBus.addListener((RegisterKeyMappingsEvent event) -> {
            open = new KeyMapping("minebackup.config.key", InputConstants.UNKNOWN.getValue(), KeyMapping.Category.MISC);
            event.register(open);
        });
        NeoForge.EVENT_BUS.addListener((RegisterClientCommandsEvent event) ->
                event.getDispatcher().register(Commands.literal("mbconfig").executes(context -> {
                    Minecraft client = Minecraft.getInstance();
                    var connection = client.getConnection();
                    client.schedule(() -> {
                        if (connection == client.getConnection()) openInWorld(client);
                    });
                    return 1;
                })));
    }

    public static void tick(Minecraft client) {
        while (open != null && open.consumeClick()) openInWorld(client);
    }

    private static void openInWorld(Minecraft client) {
        if (client.player != null && client.level != null && client.screen == null)
            client.setScreen(new MineBackupConfigScreen(null));
    }
}
