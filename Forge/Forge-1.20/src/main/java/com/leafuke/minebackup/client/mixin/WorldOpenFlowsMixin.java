package com.leafuke.minebackup.client.mixin;

import com.leafuke.minebackup.client.WorldOpenGate;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WorldOpenFlows.class)
abstract class WorldOpenFlowsMixin {
    @Inject(method = "loadLevel(Lnet/minecraft/client/gui/screens/Screen;Ljava/lang/String;)V",
            at = @At("HEAD"), cancellable = true, require = 1)
    private void minebackup$admit(Screen parent, String levelId, CallbackInfo ci) {
        if (WorldOpenGate.intercept((WorldOpenFlows) (Object) this, parent, levelId)) ci.cancel();
    }
}
