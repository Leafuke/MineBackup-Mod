package com.leafuke.minebackup.client.gui;

import com.leafuke.minebackup.config.Config;
import com.leafuke.minebackup.config.ConfigDraft;
import com.leafuke.minebackup.config.ConfigField;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Iterator;
import java.util.Locale;

public final class MineBackupConfigScreen extends EditorScreen {
    private final ConfigDraft draft = new ConfigDraft(Config.get());
    private ConfigField.Group group = ConfigField.Group.GENERAL;
    private boolean needsRead = !Config.readable();
    private MultiLineTextWidget timingWarning;

    public MineBackupConfigScreen(Screen parent) { super(parent, "title"); }

    @Override void addFields() {
        timingWarning = null;
        label(tr(hostContext() ? "local" : "remote"));
        action(tr("category", tr("group." + group.name().toLowerCase(Locale.ROOT))), () -> {
            var groups = ConfigField.Group.values();
            group = groups[(group.ordinal() + 1) % groups.length];
            rebuildWidgets();
        });
        Button world = action(tr("automation"), () -> minecraft.setScreen(new AutomationScreen(this)));
        world.active = !busy() && server != null && minecraft.player != null;
        if (!world.active) world.setTooltip(Tooltip.create(tr("world_required")));
        if (needsRead || !Config.readable()) label(tr("read_failed"));
        action(tr("refresh"), this::refresh);
        for (ConfigField field : ConfigField.values()) {
            if (field.group == group) addField(field);
        }
        if (group == ConfigField.Group.ADVANCED) {
            timingWarning = body.addChild(new MultiLineTextWidget(warning(), font).setMaxWidth(contentWidth));
        }
    }

    private boolean hostContext() {
        return server != null || (minecraft.player == null && minecraft.getConnection() == null);
    }

    private boolean editable(ConfigField field) {
        if (field.hostOnly && !hostContext()) return false;
        return switch (field) {
            case FALLBACK, ATTEMPTS, HOST_WAIT -> Boolean.parseBoolean(draft.value(ConfigField.HOST));
            case DELAY, RETRY, LIMIT -> Boolean.parseBoolean(draft.value(ConfigField.CLIENT));
            default -> true;
        };
    }

    private static Component name(ConfigField field) { return tr("option." + field.key); }

    private static Component display(ConfigField field, String raw) {
        return field.choices.isEmpty() ? Component.literal(raw) : tr("value." + raw);
    }

    private void addField(ConfigField field) {
        Component hint = tr("hint." + field.key);
        if (!field.choices.isEmpty()) {
            Button button = action(tr("pair", name(field), display(field, draft.value(field))), () -> {
                int index = field.choices.indexOf(draft.value(field));
                draft.set(field, field.choices.get((index + 1) % field.choices.size()));
                if (field == ConfigField.HOST || field == ConfigField.CLIENT) {
                    // A disabled child keeps its last saved preference.
                    for (ConfigField child : draft.changed()) {
                        if (!editable(child)) draft.set(child, draft.baseValue(child));
                    }
                }
                rebuildWidgets();
            });
            button.active = !busy() && editable(field);
            button.setTooltip(Tooltip.create(hint));
            return;
        }
        Component title = tr("range", name(field), field.min, field.max);
        label(title);
        EditBox box = body.addChild(new EditBox(font, contentWidth, 20, title));
        box.setValue(draft.value(field));
        box.active = !busy() && editable(field);
        box.setTextColor(field.normalize(box.getValue()) == null ? 0xffff7777 : 0xffeeeeee);
        box.setTooltip(Tooltip.create(hint));
        box.setResponder(raw -> {
            draft.set(field, raw);
            box.setTextColor(field.normalize(raw) == null ? 0xffff7777 : 0xffeeeeee);
            if (timingWarning != null) {
                timingWarning.setMessage(warning());
                scroll.arrangeElements();
            }
            updateSave();
        });
    }

    private Component warning() {
        String delay = ConfigField.DELAY.normalize(draft.value(ConfigField.DELAY));
        String limit = ConfigField.LIMIT.normalize(draft.value(ConfigField.LIMIT));
        if (Boolean.parseBoolean(draft.value(ConfigField.CLIENT)) && delay != null && limit != null
                && !Config.ClientReconnect.allowsFirstAttempt(Integer.parseInt(delay), Integer.parseInt(limit))) {
            return tr("timing_warning");
        }
        return Component.empty();
    }

    @Override boolean dirty() { return !draft.changed().isEmpty(); }

    @Override boolean canSave() {
        return !needsRead && Config.readable() && draft.changed().stream()
                .allMatch(f -> editable(f) && f.normalize(draft.value(f)) != null);
    }

    @Override void defaults() {
        for (ConfigField field : ConfigField.values()) {
            if (field.group == group && editable(field)) draft.reset(field);
        }
        rebuildWidgets();
    }

    @Override void save() {
        if (!current() || busy() || !canSave()) return;
        if (server != null && draft.changed().stream().anyMatch(field -> field.hostOnly)) {
            onServer(player -> {
                var owner = server.getSingleplayerProfile();
                boolean isOwner = owner != null && owner.id().equals(player.getUUID());
                return Config.commit(draft, isOwner);
            }, this::saved);
        } else {
            saved(Config.commit(draft, hostContext()));
        }
    }

    private void saved(Config.EditResult result) {
        if (result.status() == Config.EditStatus.SAVED || result.status() == Config.EditStatus.NO_CHANGES) {
            minecraft.setScreen(parent);
            return;
        }
        notice = tr(result.status().name().toLowerCase(Locale.ROOT));
        if (result.field() != null) notice = tr("pair", name(result.field()), notice);
        rebuildWidgets();
    }

    private void refresh() {
        if (!current() || busy()) return;
        if (!Config.recoverForEditing()) {
            needsRead = true;
            notice = tr("read_failed");
            rebuildWidgets();
            return;
        }
        Config.Snapshot latest = Config.get();
        review(latest, new ConfigDraft(latest), draft.changed().iterator());
    }

    private void review(Config.Snapshot latest, ConfigDraft disk, Iterator<ConfigField> fields) {
        while (fields.hasNext()) {
            ConfigField field = fields.next();
            String currentValue = disk.value(field);
            if (currentValue.equals(draft.baseValue(field)) || currentValue.equals(field.normalize(draft.value(field)))) continue;
            minecraft.setScreen(new ConfirmScreen(keep -> {
                if (!current()) { minecraft.setScreen(null); return; }
                if (!keep) draft.set(field, currentValue);
                review(latest, disk, fields);
            }, name(field), tr("compare", display(field, currentValue), display(field, draft.value(field))),
                    tr("keep_mine"), tr("use_current")));
            return;
        }
        draft.rebase(latest);
        needsRead = false;
        notice = tr("refreshed");
        if (minecraft.screen != this) minecraft.setScreen(this);
        else rebuildWidgets();
    }
}
