package com.leafuke.minebackup.client.mixin;

import com.leafuke.minebackup.client.gui.MineBackupConfigScreen;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(OptionsScreen.class)
abstract class OptionsScreenMixin {
    @ModifyArg(method = "init", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/layouts/HeaderAndFooterLayout;addToFooter(Lnet/minecraft/client/gui/layouts/LayoutElement;)Lnet/minecraft/client/gui/layouts/LayoutElement;"), index = 0)
    private LayoutElement minebackup$settingsEntry(LayoutElement original) {
        if (FabricLoader.getInstance().isModLoaded("modmenu") || !(original instanceof Button done)) return original;
        OptionsScreen parent = (OptionsScreen) (Object) this;
        int width = Math.min(150, (parent.width - 24) / 2);
        LinearLayout row = LinearLayout.horizontal().spacing(4);
        row.addChild(Button.builder(Component.translatable("minebackup.config.title"),
                button -> Minecraft.getInstance().gui.setScreen(new MineBackupConfigScreen(parent))).width(width).build());
        done.setWidth(width);
        row.addChild(done);
        return row;
    }
}
