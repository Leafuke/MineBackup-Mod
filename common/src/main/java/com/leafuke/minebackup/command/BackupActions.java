package com.leafuke.minebackup.command;

import com.leafuke.minebackup.api.v2.BackupView;
import com.leafuke.minebackup.api.v2.RestoreRequest;
import com.leafuke.minebackup.interop.InteropClient;

/** Common command decisions. Platform callbacks must still revalidate the ticket and permission. */
final class BackupActions {
    private BackupActions() {}

    static boolean selectable(BackupView.Entry entry, CommandCapability action) {
        return entry.ready() || action == CommandCapability.RESTORE && entry.cloudRestorable();
    }

    static RestoreRequest restore(String caller, String file, InteropClient.Binding binding) {
        if (file == null || file.isBlank()) return RestoreRequest.latest(caller);
        var request = RestoreRequest.file(caller, file);
        return binding != null && binding.canDownloadRestore()
                ? request.withParameter("allow_cloud_download", "true")
                : request;
    }
}
