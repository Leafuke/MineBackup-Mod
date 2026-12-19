package com.leafuke.minebackup;

import com.leafuke.minebackup.api.v2.CurrentWorldAutomationMode;
import com.leafuke.minebackup.api.v2.MineBackupApi;
import com.leafuke.minebackup.api.v2.BackupRequest;
import com.leafuke.minebackup.api.v2.BackupResult;
import com.leafuke.minebackup.api.v2.OperationHandle;
import com.leafuke.minebackup.interop.InteropClient;
import com.leafuke.minebackup.command.ProjectSettingsNetwork;
import com.leafuke.minebackup.command.Command;
import com.leafuke.minebackup.compat.TextEvents;
import com.leafuke.minebackup.runtime.AutoBackupUpdateResult;
import com.leafuke.minebackup.runtime.AutomationUpdateResult;
import com.leafuke.minebackup.runtime.InteropRequests;
import com.leafuke.minebackup.runtime.MineBackupRuntime;
import com.leafuke.minebackup.runtime.WorldAutomationEdit;
import com.leafuke.minebackup.config.WorldAutomationConfigStore.Settings;
import net.minecraft.server.network.ServerPlayerEntity;
import com.leafuke.minebackup.runtime.RestoreControlResult;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.text.Text;
import net.minecraft.text.MutableText;
import net.minecraft.server.world.ServerWorld;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.time.Duration;

public final class MineBackup implements ModInitializer {
    public static final String MOD_ID = "minebackup";
    public static final String PLUGIN_GUIDE_URL = "https://modrinth.com/plugin/minebackupplugin";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final MineBackupRuntime RUNTIME = new MineBackupRuntime();

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess, environment) -> Command.register(dispatcher));
        Command.registerTicketCleanup();
        ProjectSettingsNetwork.register();
        RUNTIME.registerEvents();
        LOGGER.info("MineBackup {} initialized with Minecraft interop v3.", ModInfo.version());
    }

    public static MineBackupRuntime.ExitPermission openingPermission(java.nio.file.Path root) {
        return RUNTIME.openingPermission(root);
    }

    public static InteropRequests knotLink() {
        return RUNTIME.knotLink();
    }

    public static void trackTarget(java.util.UUID id, net.minecraft.server.command.ServerCommandSource source, String target, String backup) {
        RUNTIME.trackTarget(id, source, target, backup);
    }

    public static boolean presented(java.util.UUID operation){return RUNTIME.presented(operation);}

    public static WorldAutomationEdit editAutomation(ServerPlayerEntity player, WorldAutomationEdit base, Settings target) {
        return RUNTIME.editAutomation(player, base, target);
    }

    public static OperationHandle<BackupResult> backupSelected(BackupRequest request, InteropClient.Binding binding) {
        return RUNTIME.backupSelected(request, binding);
    }

    public static com.leafuke.minebackup.api.v2.CloudOperationHandle cloudSelected(String callerId,
            com.leafuke.minebackup.api.v2.BackupReference backup, InteropClient.Binding binding) {
        return RUNTIME.cloudSelected(callerId, backup, binding);
    }

    public static OperationHandle<com.leafuke.minebackup.api.v2.RestoreResult> restoreSelected(
            com.leafuke.minebackup.api.v2.RestoreRequest request, InteropClient.Binding binding) {
        return RUNTIME.restoreSelected(request, binding);
    }

    public static MineBackupApi api() {
        return RUNTIME;
    }

    public static boolean defersRegionWrites(ServerWorld level) {
        return RUNTIME.defersRegionWrites(level);
    }

    public static RestoreControlResult confirmPendingRestore() {
        return RUNTIME.confirmPendingRestore();
    }

    public static RestoreControlResult cancelPendingRestore() {
        return RUNTIME.cancelPendingRestore();
    }

    public static AutoBackupUpdateResult startAutomaticBackup(Duration interval) {
        return RUNTIME.startAutomaticBackup(interval);
    }

    public static AutoBackupUpdateResult stopAutomaticBackup() {
        return RUNTIME.stopAutomaticBackup();
    }

    public static AutomationUpdateResult startCurrentWorldAutomation(
            Duration interval,
            CurrentWorldAutomationMode mode) {
        return RUNTIME.startCurrentWorldAutomation(interval, mode);
    }

    public static AutomationUpdateResult stopCurrentWorldAutomation() {
        return RUNTIME.stopCurrentWorldAutomation();
    }

    public static void shutdownClient() {
        RUNTIME.close();
    }

    public static MutableText pluginLinkMessage() {
        return Text.translatable("minebackup.message.plugin_link_prefix")
                .append(Text.literal(PLUGIN_GUIDE_URL).styled(style -> style
                        .withClickEvent(TextEvents.openUrl(URI.create(PLUGIN_GUIDE_URL)))
                        .withHoverEvent(TextEvents.showText(
                                Text.translatable("minebackup.message.plugin_link_hover")))
                        .withUnderline(true)));
    }
}
