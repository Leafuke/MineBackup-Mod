package com.leafuke.minebackup.command;

import com.leafuke.minebackup.api.v2.OperationFailure;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FailureMessagesTest {
    @Test
    void presentsTheInstallLinkOnlyForTheRelayDiagnosis() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();

        var relay = FailureMessages.message(
                new java.net.ConnectException());
        assertTrue(relay.getString().contains("Minecraft starter preset"));
        assertTrue(relay.getSiblings().stream().anyMatch(part ->
                part.getStyle().getClickEvent() instanceof ClickEvent.OpenUrl url
                        && url.uri().equals(FailureMessages.KNOTLINK_DOWNLOAD)));

        var backend = FailureMessages.detail(new OperationFailure(OperationFailure.Code.BACKEND_OFFLINE, "backend_offline"));
        assertTrue(backend.getString().contains("Start MineBackup or FolderRewind"));
        assertFalse(backend.getString().contains("preset"));
    }
}
