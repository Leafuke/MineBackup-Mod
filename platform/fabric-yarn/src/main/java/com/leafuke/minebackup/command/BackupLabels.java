package com.leafuke.minebackup.command;

import net.minecraft.text.Text;
import net.minecraft.text.MutableText;

final class BackupLabels {
    private BackupLabels() {}

    static MutableText time(CurrentBackupListModel.Row row) {
        return row.text().timestamp().map(Text::literal).orElseGet(() ->
                Text.translatableWithFallback("minebackup.message.list_current_backups.unknown_time", "Unknown time"));
    }

    static Text title(CurrentBackupListModel.Row row) {
        var title = time(row);
        if (!row.text().comment().isEmpty()) {
            title.append(" ").append(Text.literal(row.text().comment()));
        }
        return title;
    }
}
