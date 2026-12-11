package com.leafuke.minebackup.command;

import net.minecraft.SharedConstants;
import net.minecraft.commands.Commands;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class CommandRegistrationTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void buildsMinecraftParseAndSuggestionTrees() {
        assertDoesNotThrow(() -> new Commands(Command::register));
    }
}
