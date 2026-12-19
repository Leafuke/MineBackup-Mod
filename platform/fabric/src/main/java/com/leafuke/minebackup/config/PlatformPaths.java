package com.leafuke.minebackup.config;

import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

public final class PlatformPaths {
    private PlatformPaths() {}
    static Path config() { return FabricLoader.getInstance().getConfigDir(); }
    public static Path game() { return FabricLoader.getInstance().getGameDir(); }
}
