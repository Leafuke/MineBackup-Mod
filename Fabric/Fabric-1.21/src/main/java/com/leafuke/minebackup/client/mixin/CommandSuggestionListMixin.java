package com.leafuke.minebackup.client.mixin;

import com.leafuke.minebackup.client.RestoreSuggestionText;
import com.leafuke.minebackup.command.RestoreSuggestionDisplay;
import com.mojang.brigadier.suggestion.Suggestion;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.util.math.Rect2i;
import net.minecraft.text.Text;
import net.minecraft.text.Texts;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(targets = "net.minecraft.client.gui.screen.ChatInputSuggestor$SuggestionWindow")
abstract class CommandSuggestionListMixin {
    @Shadow @Final private Rect2i area;
    @Shadow @Final private List<Suggestion> suggestions;
    @Shadow private int selection;
    @Shadow private int lastNarrationIndex;

    @Redirect(method = "render", at = @At(value = "INVOKE",
            target = "Lcom/mojang/brigadier/suggestion/Suggestion;getText()Ljava/lang/String;"))
    private String minebackup$drawSuggestion(Suggestion suggestion) {
        return RestoreSuggestionText.forDisplay(suggestion, MinecraftClient.getInstance().textRenderer, area.getWidth() - 1);
    }

    @Inject(method = "getNarration", at = @At("HEAD"), cancellable = true)
    private void minebackup$narrateRestoreSuggestion(CallbackInfoReturnable<Text> callback) {
        if (selection < 0 || selection >= suggestions.size()) return;
        Suggestion suggestion = suggestions.get(selection);
        var display = RestoreSuggestionDisplay.read(suggestion);
        if (display != null) {
            lastNarrationIndex = selection;
            callback.setReturnValue(Text.translatable("narration.suggestion.tooltip", selection + 1,
                    suggestions.size(), display.title().copy().append(display.suffix()),
                    Texts.toText(suggestion.getTooltip())));
        }
    }
}
