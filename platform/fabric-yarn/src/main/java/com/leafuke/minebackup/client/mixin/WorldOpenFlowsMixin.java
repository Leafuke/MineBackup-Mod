package com.leafuke.minebackup.client.mixin;

import com.leafuke.minebackup.client.WorldOpenGate;

import net.minecraft.server.integrated.IntegratedServerLoader;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(IntegratedServerLoader.class)
abstract class WorldOpenFlowsMixin {
    @Inject(method = "start(Ljava/lang/String;Ljava/lang/Runnable;)V", at = @At("HEAD"), cancellable = true)
    private void minebackup$admit(String levelId, Runnable cancel, CallbackInfo ci) {
        if (WorldOpenGate.intercept((IntegratedServerLoader) (Object) this, levelId, cancel)) ci.cancel();
    }
}
