package com.leafuke.minebackup.client.gui;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.config.Config;
import com.leafuke.minebackup.config.WorldAutomationConfigStore.Mode;
import com.leafuke.minebackup.config.WorldAutomationConfigStore.Settings;
import com.leafuke.minebackup.runtime.WorldAutomationEdit;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Locale;

final class AutomationScreen extends EditorScreen {
    private final AutomationDraft draft = new AutomationDraft();
    private boolean initialRead = true;

    AutomationScreen(Screen parent) { super(parent, "automation"); }

    @Override public void tick() {
        super.tick();
        if (initialRead && minecraft.gui.screen() == this) {
            initialRead = false;
            read();
        }
    }

    private void read() {
        onServer(player -> MineBackup.editAutomation(player, null, null), state -> {
            if (!draft.accept(state)) {
                notice = tr(state.status().name().toLowerCase(Locale.ROOT));
            }
            rebuildWidgets();
        });
    }

    @Override void refresh() {
        if (!dirty()) { read(); return; }
        minecraft.gui.setScreen(new ConfirmScreen(discard -> {
            minecraft.gui.setScreen(current() ? this : null);
            if (current() && discard) read();
        }, tr("refresh"), tr("discard.detail"), tr("discard"), tr("keep_editing")));
    }

    @Override void addFields() {
        if (draft.base == null) return;
        label(tr("world", draft.base.world().displayName()));
        Component next = draft.nextRun().<Component>map(Component::literal)
                .orElseGet(() -> tr("none"));
        label(tr("next", next));
        Button modeButton = Button.builder(tr("value." + draft.mode.name()), b -> {
            draft.cycle();
            rebuildWidgets();
        }).width(valueWidth()).createNarration(text -> tr("pair", tr("mode"), text.get()).copy()).build();
        modeButton.active = !busy() && !draft.stale;
        option(tr("mode"), modeButton);
        if (draft.mode == Mode.REMIND) label(tr("remind_only"));
        Component title = tr("range", tr("minutes"), 1, Config.MAX_AUTO_BACKUP_INTERVAL_MINUTES);
        EditBox interval = new EditBox(font, valueWidth(), 20, title);
        interval.setValue(draft.minutes);
        interval.active = !busy() && !draft.stale && draft.mode != Mode.OFF;
        interval.setEditable(interval.active);
        option(title, interval);
        interval.setTextColor(draft.target() == null ? 0xffff7777 : 0xffeeeeee);
        interval.setResponder(raw -> {
            draft.minutes = raw;
            interval.setTextColor(draft.target() == null ? 0xffff7777 : 0xffeeeeee);
            updateSave();
        });
    }

    @Override boolean dirty() { return draft.dirty(); }
    @Override boolean canSave() { return draft.canSave(); }
    @Override boolean defaultsAvailable() { return draft.base != null && !draft.stale; }
    @Override void defaults() {
        draft.reset();
        rebuildWidgets();
    }

    @Override void save() {
        if (!canSave() || busy() || !current()) return;
        Settings desired = draft.target();
        onServer(player -> MineBackup.editAutomation(player, draft.base, desired), state -> {
            if (state.status() == WorldAutomationEdit.Status.OK) minecraft.gui.setScreen(parent);
            else {
                draft.stale = state.status() != WorldAutomationEdit.Status.IO_FAILED;
                notice = tr(state.status().name().toLowerCase(Locale.ROOT));
                rebuildWidgets();
            }
        });
    }
}
