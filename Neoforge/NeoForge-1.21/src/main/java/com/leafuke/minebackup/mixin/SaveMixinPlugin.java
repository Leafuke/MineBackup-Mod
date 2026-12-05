package com.leafuke.minebackup.mixin;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.IClassBytecodeProvider;
import org.spongepowered.asm.service.MixinService;

import java.io.IOException;
import java.util.List;
import java.util.Set;

public final class SaveMixinPlugin implements IMixinConfigPlugin {
    private static final String FUTURE = "Ljava/util/concurrent/CompletableFuture;";

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (!mixinClassName.endsWith(".SavedDataStorageAccessor")) return true;
        return shouldApplySavedDataAccessor(MixinService.getService().getBytecodeProvider(), targetClassName);
    }

    static boolean shouldApplySavedDataAccessor(IClassBytecodeProvider bytecode, String targetClassName) {
        try {
            // ModLauncher exposes the transformed class that the accessor will actually target.
            ClassNode target = bytecode.getClassNode(targetClassName);
            if (target.fields.stream().anyMatch(field ->
                    field.name.equals("pendingWriteFuture") && field.desc.equals(FUTURE))) {
                return true;
            }
            // Saved data is synchronous on 1.21 and 1.21.1.
            if (target.methods.stream().anyMatch(method ->
                    method.name.equals("scheduleSave") && method.desc.endsWith(FUTURE))) {
                throw new IllegalStateException("Cannot identify Minecraft's pending saved-data writes");
            }
            return false;
        } catch (ClassNotFoundException | IOException exception) {
            throw new IllegalStateException("Cannot inspect Minecraft saved-data storage", exception);
        }
    }

    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return List.of(); }
    @Override public void preApply(String targetClassName, ClassNode target, String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode target, String mixinClassName, IMixinInfo mixinInfo) {}
}
