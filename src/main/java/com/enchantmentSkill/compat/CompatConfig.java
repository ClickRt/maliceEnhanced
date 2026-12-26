package com.enchantmentSkill.compat;

import net.minecraftforge.common.ForgeConfigSpec;

public final class CompatConfig {
    public static final String FILE_NAME = "malice_enhanced-compat.toml";
    public static final ForgeConfigSpec SPEC;
    private static final ForgeConfigSpec.BooleanValue GENERIC_GUARDS;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        GENERIC_GUARDS = builder.comment(
                "Enable the coordinate, entity section and client removal consistency checks.",
                "Use the same setting on client and server.")
                .define("generic_guards", true);
        SPEC = builder.build();
    }

    private CompatConfig() {}

    public static boolean genericGuardsEnabled() {
        return !SPEC.isLoaded() || GENERIC_GUARDS.get();
    }
}
