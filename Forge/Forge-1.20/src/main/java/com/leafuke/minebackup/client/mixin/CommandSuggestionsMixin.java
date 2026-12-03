package com.leafuke.minebackup.client.mixin;

import com.leafuke.minebackup.client.RestoreSuggestionText;
import com.leafuke.minebackup.command.RestoreSuggestionDisplay;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(CommandSuggestions.class)
abstract class CommandSuggestionsMixin {
    @Shadow @Final private Font font;
    @Shadow @Final private EditBox input;

    @Redirect(method = "showSuggestions", at = @At(value = "INVOKE",
            target = "Lcom/mojang/brigadier/suggestion/Suggestion;getText()Ljava/lang/String;", remap = false))
    private String minebackup$measureSuggestion(Suggestion suggestion) {
        return RestoreSuggestionText.forDisplay(suggestion, font, input.getInnerWidth() - 1);
    }

    @Inject(method = "sortSuggestions", at = @At("HEAD"), cancellable = true)
    private void minebackup$sortRestoreSuggestions(
            Suggestions suggestions, CallbackInfoReturnable<List<Suggestion>> callback) {
        var ordered = RestoreSuggestionDisplay.orderSuggestions(suggestions.getList());
        if (ordered != null) {
            callback.setReturnValue(ordered);
        }
    }
}
