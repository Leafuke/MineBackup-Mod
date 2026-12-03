package com.leafuke.minebackup.client.mixin;

import com.leafuke.minebackup.client.RestoreSuggestionText;
import com.leafuke.minebackup.command.RestoreSuggestionDisplay;
import com.mojang.brigadier.suggestion.Suggestion;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(CommandSuggestions.SuggestionsList.class)
abstract class CommandSuggestionListMixin {
    @Shadow @Final private Rect2i rect;
    @Shadow @Final private List<Suggestion> suggestionList;
    @Shadow private int current;
    @Shadow private int lastNarratedEntry;

    @Redirect(method = "render", at = @At(value = "INVOKE",
            target = "Lcom/mojang/brigadier/suggestion/Suggestion;getText()Ljava/lang/String;", remap = false))
    private String minebackup$drawSuggestion(Suggestion suggestion) {
        return RestoreSuggestionText.forDisplay(suggestion, Minecraft.getInstance().font, rect.getWidth() - 1);
    }

    @Inject(method = "getNarrationMessage", at = @At("HEAD"), cancellable = true)
    private void minebackup$narrateRestoreSuggestion(CallbackInfoReturnable<Component> callback) {
        Suggestion suggestion = suggestionList.get(current);
        var display = RestoreSuggestionDisplay.read(suggestion);
        if (display != null) {
            lastNarratedEntry = current;
            callback.setReturnValue(Component.translatable("narration.suggestion.tooltip", current + 1,
                    suggestionList.size(), display.title().copy().append(display.suffix()),
                    ComponentUtils.fromMessage(suggestion.getTooltip())));
        }
    }
}
