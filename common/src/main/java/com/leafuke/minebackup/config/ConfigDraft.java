package com.leafuke.minebackup.config;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Properties;

public final class ConfigDraft {
    private Properties base;
    private final EnumMap<ConfigField, String> edits = new EnumMap<>(ConfigField.class);
    private static final Properties DEFAULTS = Config.toProperties(Config.defaults());

    public ConfigDraft(Config.Snapshot snapshot) {
        base = Config.toProperties(snapshot);
    }

    public String value(ConfigField field) { return edits.getOrDefault(field, baseValue(field)); }
    public String baseValue(ConfigField field) { return base.getProperty(field.key); }

    public void set(ConfigField field, String raw) {
        if (baseValue(field).equals(field.normalize(raw))) edits.remove(field);
        else edits.put(field, raw);
    }

    public void reset(ConfigField field) { set(field, DEFAULTS.getProperty(field.key)); }

    public EnumSet<ConfigField> changed() {
        return edits.isEmpty() ? EnumSet.noneOf(ConfigField.class) : EnumSet.copyOf(edits.keySet());
    }

    /** Accept the displayed disk/runtime values as the new base, retaining explicit edits. */
    public void rebase(Config.Snapshot latest) {
        base = Config.toProperties(latest);
        for (ConfigField field : changed()) set(field, edits.get(field));
    }
}
