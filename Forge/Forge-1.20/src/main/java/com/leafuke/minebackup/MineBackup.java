package com.leafuke.minebackup;

import com.leafuke.minebackup.client.MineBackupClient;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLLoader;
import com.leafuke.minebackup.api.v2.CurrentWorldAutomationMode;
import com.leafuke.minebackup.api.v2.MineBackupApi;
import com.leafuke.minebackup.api.v2.BackupRequest;
import com.leafuke.minebackup.api.v2.BackupResult;
import com.leafuke.minebackup.api.v2.OperationHandle;
import com.leafuke.minebackup.interop.InteropClient;
import com.leafuke.minebackup.command.ProjectSettingsNetwork;
import com.leafuke.minebackup.command.Command;
import com.leafuke.minebackup.runtime.AutoBackupUpdateResult;
import com.leafuke.minebackup.runtime.AutomationUpdateResult;
import com.leafuke.minebackup.runtime.InteropRequests;
import com.leafuke.minebackup.runtime.MineBackupRuntime;
import com.leafuke.minebackup.runtime.WorldAutomationEdit;
import com.leafuke.minebackup.config.WorldAutomationConfigStore.Settings;
import net.minecraft.server.level.ServerPlayer;
import com.leafuke.minebackup.runtime.RestoreControlResult;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;

@Mod(MineBackup.MOD_ID)
public final class MineBackup {
    public static final String MOD_ID = "minebackup";
    public static final String PLUGIN_GUIDE_URL = "https://modrinth.com/plugin/minebackupplugin";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final MineBackupRuntime RUNTIME = new MineBackupRuntime();

    public MineBackup() {
        MinecraftForge.EVENT_BUS.register(this);
        Command.registerTicketCleanup();
        ProjectSettingsNetwork.register();
        RUNTIME.registerEvents();
        if (FMLLoader.getDist().isClient()) {
            MineBackupClient.initialize();
        }
        LOGGER.info("MineBackup {} initialized with Minecraft interop v3.", ModInfo.version());
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        Command.register(event.getDispatcher());
    }

    public static boolean beforeSave(MinecraftServer server, boolean force) {
        return RUNTIME.beforeSave(server, force);
    }

    public static MineBackupRuntime.ExitPermission openingPermission(java.nio.file.Path root) {
        return RUNTIME.openingPermission(root);
    }

    public static InteropRequests knotLink() {
        return RUNTIME.knotLink();
    }

    public static void trackTarget(java.util.UUID id, net.minecraft.commands.CommandSourceStack source, String target, String backup) {
        RUNTIME.trackTarget(id, source, target, backup);
    }

    public static boolean presented(java.util.UUID operation){return RUNTIME.presented(operation);}

    public static WorldAutomationEdit editAutomation(ServerPlayer player, WorldAutomationEdit base, Settings target) {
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

    public static boolean defersRegionWrites(ServerLevel level) {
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

    public static MutableComponent pluginLinkMessage() {
        return Component.translatable("minebackup.message.plugin_link_prefix")
                .append(Component.literal(PLUGIN_GUIDE_URL).withStyle(style -> style
                        .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL,
                                PLUGIN_GUIDE_URL))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Component.translatable("minebackup.message.plugin_link_hover")))
                        .withUnderlined(true)));
    }
}
