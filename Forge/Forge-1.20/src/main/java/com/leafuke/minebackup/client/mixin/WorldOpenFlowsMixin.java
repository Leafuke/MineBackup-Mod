package com.leafuke.minebackup.client.mixin;

import com.leafuke.minebackup.client.WorldOpenGate;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;

import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WorldOpenFlows.class)
abstract class WorldOpenFlowsMixin {
    @Group(name = "worldAdmission", min = 1, max = 1)
    @Inject(method = "loadLevel(Lnet/minecraft/client/gui/screens/Screen;Ljava/lang/String;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void minebackup$admitLegacy(Screen parent, String levelId, CallbackInfo ci) {
        if (WorldOpenGate.intercept((WorldOpenFlows) (Object) this, parent, levelId)) ci.cancel();
    }

    @Dynamic("Minecraft 1.20.3 and 1.20.4 world-opening entry")
    @Group(name = "worldAdmission", min = 1, max = 1)
    @Inject(method = {"checkForBackupAndLoad(Ljava/lang/String;Ljava/lang/Runnable;)V",
            "m_306404_(Ljava/lang/String;Ljava/lang/Runnable;)V"},
            at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void minebackup$admitModern(String levelId, Runnable cancel, CallbackInfo ci) {
        if (WorldOpenGate.intercept((WorldOpenFlows) (Object) this, levelId, cancel)) ci.cancel();
    }
}
