package com.leafuke.minebackup.client;

import net.minecraft.network.chat.Component;

import java.util.Objects;

public record RestoreUiMessages(Component rejoining, Component succeeded,
        java.util.function.UnaryOperator<Component> failureMessage) {
    public RestoreUiMessages {
        Objects.requireNonNull(failureMessage, "failureMessage");
        Objects.requireNonNull(rejoining, "rejoining");
        Objects.requireNonNull(succeeded, "succeeded");
    }
}
