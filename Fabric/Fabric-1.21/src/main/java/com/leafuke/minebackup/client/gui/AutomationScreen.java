package com.leafuke.minebackup.client.gui;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.config.Config;
import com.leafuke.minebackup.config.WorldAutomationConfigStore.Mode;
import com.leafuke.minebackup.config.WorldAutomationConfigStore.Settings;
import com.leafuke.minebackup.runtime.WorldAutomationEdit;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Locale;

final class AutomationScreen extends EditorScreen {
    private WorldAutomationEdit base;
    private Mode mode = Mode.OFF;
    private String minutes = "30";
    private boolean initialRead = true;
    private boolean stale;

    AutomationScreen(Screen parent) { super(parent, "automation"); }

    @Override public void tick() {
        super.tick();
        if (initialRead && client.currentScreen == this) {
            initialRead = false;
            read();
        }
    }

    private void read() {
        onServer(player -> MineBackup.editAutomation(player, null, null), state -> {
            if (state.status() == WorldAutomationEdit.Status.OK) {
                base = state;
                stale = false;
                mode = state.settings().mode();
                minutes = mode == Mode.OFF ? "30" : Integer.toString(state.settings().intervalMinutes());
            } else {
                stale = true;
                notice = tr(state.status().name().toLowerCase(Locale.ROOT));
            }
            clearAndInit();
        });
    }

    @Override void refresh() {
        if (!dirty()) { read(); return; }
        client.setScreen(new ConfirmScreen(discard -> {
            client.setScreen(current() ? this : null);
            if (current() && discard) read();
        }, tr("refresh"), tr("discard.detail"), tr("discard"), tr("keep_editing")));
    }

    @Override void addFields() {
        if (base == null) return;
        label(tr("world", base.world().displayName()));
        Text next = base.nextRun().<Text>map(time -> Text.literal(
                DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
                        .withZone(ZoneId.systemDefault()).format(time)))
                .orElseGet(() -> tr("none"));
        label(tr("next", next));
        ButtonWidget modeButton = ButtonWidget.builder(tr("value." + mode.name()), b -> {
            Mode[] modes = Mode.values();
            mode = modes[(mode.ordinal() + 1) % modes.length];
            clearAndInit();
        }).width(valueWidth()).narrationSupplier(text -> tr("pair", tr("mode"), text.get()).copy()).build();
        modeButton.active = !busy() && !stale;
        option(tr("mode"), modeButton);
        if (mode == Mode.REMIND) label(tr("remind_only"));
        Text title = tr("range", tr("minutes"), 1, Config.MAX_AUTO_BACKUP_INTERVAL_MINUTES);
        TextFieldWidget interval = new TextFieldWidget(textRenderer, valueWidth(), 20, title);
        interval.setText(minutes);
        interval.active = !busy() && !stale && mode != Mode.OFF;
        interval.setEditable(interval.active);
        option(title, interval);
        interval.setEditableColor(target() == null ? 0xffff7777 : 0xffeeeeee);
        interval.setChangedListener(raw -> {
            minutes = raw;
            interval.setEditableColor(target() == null ? 0xffff7777 : 0xffeeeeee);
            updateSave();
        });
    }

    private Settings target() {
        if (mode == Mode.OFF) return Settings.off();
        try {
            int n = Integer.parseInt(minutes.strip());
            return n >= 1 && n <= Config.MAX_AUTO_BACKUP_INTERVAL_MINUTES ? new Settings(mode, n) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override boolean dirty() { return base != null && !base.settings().equals(target()); }
    @Override boolean canSave() { return base != null && !stale && target() != null; }
    @Override boolean defaultsAvailable() { return base != null && !stale; }
    @Override void defaults() {
        mode = Mode.OFF;
        minutes = "30";
        clearAndInit();
    }

    @Override void save() {
        if (!canSave() || busy() || !current()) return;
        Settings desired = target();
        onServer(player -> MineBackup.editAutomation(player, base, desired), state -> {
            if (state.status() == WorldAutomationEdit.Status.OK) client.setScreen(parent);
            else {
                stale = state.status() != WorldAutomationEdit.Status.IO_FAILED;
                notice = tr(state.status().name().toLowerCase(Locale.ROOT));
                clearAndInit();
            }
        });
    }
}
