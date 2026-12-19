package com.leafuke.minebackup.config;

import java.nio.file.Path;
import net.minecraftforge.fml.loading.FMLPaths;

public final class PlatformPaths {
    private PlatformPaths() {}
    static Path config() { return FMLPaths.CONFIGDIR.get(); }
    public static Path game() { return FMLPaths.GAMEDIR.get(); }
}
