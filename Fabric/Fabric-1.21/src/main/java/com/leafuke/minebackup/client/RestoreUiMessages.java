package com.leafuke.minebackup.client;

import net.minecraft.text.Text;

import java.util.Objects;

public record RestoreUiMessages(Text rejoining, Text succeeded,
        java.util.function.UnaryOperator<Text> failureMessage) {
    public RestoreUiMessages {
        Objects.requireNonNull(failureMessage, "failureMessage");
        Objects.requireNonNull(rejoining, "rejoining");
        Objects.requireNonNull(succeeded, "succeeded");
    }
}
