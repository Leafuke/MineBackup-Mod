package com.leafuke.minebackup;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class MixinCompatibilityTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "net.minecraft.client.gui.screens.options.OptionsScreen",
            "net.minecraft.client.gui.screens.worldselection.WorldOpenFlows",
            "net.minecraft.client.gui.components.CommandSuggestions",
            "net.minecraft.client.gui.components.CommandSuggestions$SuggestionsList",
            "net.minecraft.server.level.ChunkMap",
            "net.minecraft.server.level.ServerLevel",
            "net.minecraft.world.level.chunk.storage.SectionStorage",
            "net.minecraft.world.level.storage.SavedDataStorage"
    })
    void appliesRequiredMixinsWhenMinecraftLoadsTheirTargets(String target) {
        assertDoesNotThrow(() -> Class.forName(target, false, getClass().getClassLoader()));
    }
}
