package com.leafuke.minebackup.command;

import com.leafuke.minebackup.api.v2.OperationFailure;
import com.leafuke.minebackup.knotlink.KnotLinkCommunicationException;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;

/** Technical details stay in the API and logs; chat uses stable localized explanations. */
public final class FailureMessages {
    public static final URI KNOTLINK_DOWNLOAD = URI.create("https://github.com/KnotLink-Protocol/KnotLinkService/releases");

    private FailureMessages() {}

    public static Component status(String code, String detail) {
        return switch (code) {
            case "relay_unreachable" -> relayUnavailable().append(" ").append(knotLinkDownloadLabel()
                    .withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, KNOTLINK_DOWNLOAD.toString()))
                            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(KNOTLINK_DOWNLOAD.toString())))));
            case "offline", "backend_offline" -> Component.translatableWithFallback("minebackup.interop." + code,
                    "No backup software is connected. Start MineBackup or FolderRewind and enable the link.");
            case "signal_disconnected" -> Component.translatableWithFallback("minebackup.interop.signal_disconnected",
                    "The link was interrupted. Check that your backup software and KnotLink are running.");
            case "result_unknown", "recovery_required" -> detail.isBlank()
                    ? Component.translatable("minebackup.interop." + code + "_generic")
                    : Component.translatable("minebackup.interop." + code, detail);
            case "preferred_unavailable" -> Component.translatable("minebackup.project.unavailable", detail);
            case "release_unconfirmed" -> Component.translatable("minebackup.project.release_unconfirmed", detail);
            case "target_selection_required", "storage_conflict", "duplicate_domain", "permission_denied" -> Component.translatable("minebackup.interop." + code);
            case "online", "connected", "target_not_found", "upgrade_plugin", "plugin_active", "plugin_missing",
                    "plugin_disabled", "plugin_unavailable", "plugin_notApplicable" ->
                    Component.translatable("minebackup.interop." + code, detail.isBlank()
                            ? Component.translatable("minebackup.message.backup_software") : Component.literal(detail));
            case "busy", "stale_ref", "stale_binding", "wrong_instance", "target_ambiguous",
                    "target_unverified", "world_in_use",
                    "protocol_mismatch", "response_timeout", "unsupported_option",
                    "submission_expired", "cursor_expired", "step_expired", "request_conflict", "step_conflict",
                    "invalid_message" -> Component.translatable("minebackup.interop." + code);
            default -> Component.translatable("minebackup.interop.unverified");
        };
    }

    public static MutableComponent relayUnavailable() {
        return Component.translatableWithFallback("minebackup.interop.relay_unreachable",
                        "Cannot reach the local KnotLink service. Check that your backup software and KnotLink are running.")
                .append("\n").append(Component.translatableWithFallback("minebackup.interop.relay_install",
                        "On Windows, install it from FolderRewind Settings → Presets → Minecraft starter preset, or download it directly."));
    }

    public static MutableComponent knotLinkDownloadLabel() {
        return Component.translatableWithFallback("minebackup.interop.relay_download", "[Download KnotLink]");
    }

    public static Component observation(com.leafuke.minebackup.interop.InteropClient.Observation observation) {
        var s = observation.snapshot();
        String stage;
        if (s.recoveryPending()) stage = "recovery_required";
        else if ("unresolved".equals(s.state())) stage = "result_unknown";
        else if ("openFailed".equals(s.followUp())) stage = "rejoin_failed";
        else if ("abandoned".equals(s.followUp()) || "unconfirmed".equals(s.followUp())) stage = "return_unknown";
        else if ("rolledBack".equals(s.disk())) stage = "rolled_back";
        else if ("scriptStarted".equals(s.followUp())) stage = "script_started";
        else if ("opened".equals(s.followUp())) stage = "opened";
        else if ("waiting".equals(s.followUp()) && "committed".equals(s.disk())) stage = "return_waiting";
        else if (s.result() != null) {
            stage = switch (s.result().get("outcome").getAsString()) {
                case "succeeded" -> "completed";
                case "cancelled" -> "cancelled";
                default -> "ended";
            };
        } else stage = s.state().equals("queued") ? "pending" : "running";
        var line = Component.translatable("minebackup.interop.stage", observation.backend(),
                s.operation().toString().substring(0, 8), Component.translatable("minebackup.interop.stage." + stage));
        if (s.warnings()) line.append(Component.translatable("minebackup.interop.warning_suffix"));
        return line;
    }

    public static Component message(Throwable error) {
        return detail(KnotLinkCommunicationException.failure(error));
    }

    public static Component message(Optional<OperationFailure> failure) {
        return failure.map(FailureMessages::detail)
                .orElseGet(() -> message(OperationFailure.Code.COMMUNICATION_ERROR));
    }

    public static Component detail(OperationFailure failure) {
        return detail(failure, "");
    }

    public static Component detail(OperationFailure failure, String operation) {
        String key = failure.message();
        return switch (key) {
            case "cloud_unavailable" -> BackupBrowser.tr("unavailable");
            case "cloud_operation_failed" -> BackupBrowser.tr("operation_failed");
            case "restore_cloud_download_failed", "restore_verification_failed" ->
                    Component.translatable("minebackup.interop." + key);
            case "history_conflict" -> BackupBrowser.tr("history_conflict");
            case "stale_branch", "branch_direct_source_required", "branch_workspace_unavailable",
                    "branch_mapping_required", "branch_unavailable", "working_state_conflict", "prepare_required" ->
                    Component.translatable("minebackup.checkout.state." + key);
            case "offline", "backend_offline", "relay_unreachable", "signal_disconnected" -> status(key, "");
            case "result_unknown", "recovery_required" -> operation.isBlank()
                    ? Component.translatable("minebackup.interop." + key + "_generic")
                    : Component.translatable("minebackup.interop." + key, operation);
            case "target_selection_required", "storage_conflict", "duplicate_domain", "preferred_unavailable", "permission_denied" ->
                    Component.translatable("minebackup.interop." + key);
            case "target_not_found", "upgrade_plugin", "plugin_missing", "plugin_disabled",
                    "plugin_unavailable" -> Component.translatable("minebackup.interop." + key,
                            Component.translatable("minebackup.message.backup_software"));
            case "stale_ref", "stale_binding", "target_unverified", "target_ambiguous", "wrong_instance",
                    "response_timeout", "protocol_mismatch",
                    "unsupported_option", "busy", "world_in_use", "request_conflict", "submission_expired",
                    "cursor_expired", "step_expired", "step_conflict", "invalid_message" ->
                    Component.translatable("minebackup.interop." + key);
            default -> !operation.isBlank() && (failure.code() == OperationFailure.Code.BACKEND_REJECTED
                    || failure.code() == OperationFailure.Code.RESTORE_FAILED)
                    ? Component.translatable("minebackup.interop.task_failed", operation) : message(failure.code());
        };
    }

    public static Component message(OperationFailure.Code code) {
        if (code == OperationFailure.Code.KNOTLINK_UNREACHABLE) return status("relay_unreachable", "");
        return Component.translatable("minebackup.message.failure." + code.name().toLowerCase(Locale.ROOT));
    }
}
