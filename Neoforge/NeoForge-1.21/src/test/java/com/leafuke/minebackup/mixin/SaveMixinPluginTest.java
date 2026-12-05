package com.leafuke.minebackup.mixin;

import com.leafuke.minebackup.runtime.PendingSavedDataWrites;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.service.IClassBytecodeProvider;

import static org.junit.jupiter.api.Assertions.*;

class SaveMixinPluginTest {
    private static final String STORAGE = "net.minecraft.world.level.storage.DimensionDataStorage";
    private static final String FUTURE = "Ljava/util/concurrent/CompletableFuture;";
    private final ClassNode storage = new ClassNode();
    private final IClassBytecodeProvider bytecode = new IClassBytecodeProvider() {
        @Override
        public ClassNode getClassNode(String name) {
            return getClassNode(name, true);
        }

        @Override
        public ClassNode getClassNode(String name, boolean runTransformers) {
            assertTrue(runTransformers, "ModLauncher requires transformed bytecode");
            assertEquals(STORAGE, name);
            return storage;
        }
    };

    @Test
    void skipsAccessorForSynchronousStorage() {
        assertFalse(SaveMixinPlugin.shouldApplySavedDataAccessor(bytecode, STORAGE));
    }

    @Test
    void appliesAccessorForPendingWrites() {
        storage.fields.add(new FieldNode(0, "pendingWriteFuture", FUTURE, null, null));
        assertTrue(SaveMixinPlugin.shouldApplySavedDataAccessor(bytecode, STORAGE));
        assertTrue(PendingSavedDataWrites.class.isAssignableFrom(SavedDataStorageAccessor.class));
    }

    @Test
    void rejectsAsyncStorageWithAnUnrecognizedWriteFuture() {
        storage.methods.add(new MethodNode(0, "scheduleSave", "()" + FUTURE, null, null));
        assertThrows(IllegalStateException.class, () -> SaveMixinPlugin.shouldApplySavedDataAccessor(bytecode, STORAGE));
    }
}
