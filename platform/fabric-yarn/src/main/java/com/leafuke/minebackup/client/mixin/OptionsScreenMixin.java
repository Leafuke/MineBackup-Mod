package com.leafuke.minebackup.client.mixin;

import com.leafuke.minebackup.client.gui.MineBackupConfigScreen;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.Widget;
import net.minecraft.client.gui.widget.DirectionalLayoutWidget;
import net.minecraft.client.gui.screen.option.OptionsScreen;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(OptionsScreen.class)
abstract class OptionsScreenMixin {
    @ModifyArg(method = "init", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/widget/ThreePartsLayoutWidget;addFooter(Lnet/minecraft/client/gui/widget/Widget;)Lnet/minecraft/client/gui/widget/Widget;"), index = 0)
    private Widget minebackup$settingsEntry(Widget original) {
        if (FabricLoader.getInstance().isModLoaded("modmenu") || !(original instanceof ButtonWidget done)) return original;
        OptionsScreen parent = (OptionsScreen) (Object) this;
        int width = Math.min(150, (parent.width - 24) / 2);
        DirectionalLayoutWidget row = DirectionalLayoutWidget.horizontal().spacing(4);
        row.add(ButtonWidget.builder(Text.translatable("minebackup.config.title"),
                button -> MinecraftClient.getInstance().setScreen(new MineBackupConfigScreen(parent))).width(width).build());
        done.setWidth(width);
        row.add(done);
        return row;
    }
}
