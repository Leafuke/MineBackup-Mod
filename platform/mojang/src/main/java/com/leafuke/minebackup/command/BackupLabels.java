package com.leafuke.minebackup.command;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

final class BackupLabels {
    private BackupLabels() {}

    static MutableComponent time(CurrentBackupListModel.Row row) {
        return row.text().timestamp().map(Component::literal).orElseGet(() ->
                Component.translatableWithFallback("minebackup.message.list_current_backups.unknown_time", "Unknown time"));
    }

    static Component title(CurrentBackupListModel.Row row) {
        var title = time(row);
        if (!row.text().comment().isEmpty()) {
            title.append(" ").append(Component.literal(row.text().comment()));
        }
        return title;
    }
}
