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

import java.util.Locale;

final class AutomationScreen extends EditorScreen {
    private final AutomationDraft draft = new AutomationDraft();
    private boolean initialRead = true;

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
            if (!draft.accept(state)) {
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
        if (draft.base == null) return;
        label(tr("world", draft.base.world().displayName()));
        Text next = draft.nextRun().<Text>map(Text::literal)
                .orElseGet(() -> tr("none"));
        label(tr("next", next));
        ButtonWidget modeButton = ButtonWidget.builder(tr("value." + draft.mode.name()), b -> {
            draft.cycle();
            clearAndInit();
        }).width(valueWidth()).narrationSupplier(text -> tr("pair", tr("mode"), text.get()).copy()).build();
        modeButton.active = !busy() && !draft.stale;
        option(tr("mode"), modeButton);
        if (draft.mode == Mode.REMIND) label(tr("remind_only"));
        Text title = tr("range", tr("minutes"), 1, Config.MAX_AUTO_BACKUP_INTERVAL_MINUTES);
        TextFieldWidget interval = new TextFieldWidget(textRenderer, valueWidth(), 20, title);
        interval.setText(draft.minutes);
        interval.active = !busy() && !draft.stale && draft.mode != Mode.OFF;
        interval.setEditable(interval.active);
        option(title, interval);
        interval.setEditableColor(draft.target() == null ? 0xffff7777 : 0xffeeeeee);
        interval.setChangedListener(raw -> {
            draft.minutes = raw;
            interval.setEditableColor(draft.target() == null ? 0xffff7777 : 0xffeeeeee);
            updateSave();
        });
    }

    @Override boolean dirty() { return draft.dirty(); }
    @Override boolean canSave() { return draft.canSave(); }
    @Override boolean defaultsAvailable() { return draft.base != null && !draft.stale; }
    @Override void defaults() {
        draft.reset();
        clearAndInit();
    }

    @Override void save() {
        if (!canSave() || busy() || !current()) return;
        Settings desired = draft.target();
        onServer(player -> MineBackup.editAutomation(player, draft.base, desired), state -> {
            if (state.status() == WorldAutomationEdit.Status.OK) client.setScreen(parent);
            else {
                draft.stale = state.status() != WorldAutomationEdit.Status.IO_FAILED;
                notice = tr(state.status().name().toLowerCase(Locale.ROOT));
                clearAndInit();
            }
        });
    }
}
