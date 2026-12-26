package wither_title;

import net.minecraftforge.common.ForgeConfigSpec;

/**
 * 未定义凋灵 COMMON 配置，生成 config/malice_enhanced-common.toml。
 */
public final class WitherTitleConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.DoubleValue HEALTH;
    public static final ForgeConfigSpec.DoubleValue HURT_LIMIT;
    public static final ForgeConfigSpec.DoubleValue SOUL_HURT_LIMIT;
    public static final ForgeConfigSpec.IntValue HURT_DEFEND_TICKS;
    public static final ForgeConfigSpec.IntValue SERVANT_LIFETIME_TICKS;
    public static final ForgeConfigSpec.BooleanValue NO_FLIGHT_ENABLED;
    public static final ForgeConfigSpec.DoubleValue NO_FLIGHT_RADIUS;
    public static final ForgeConfigSpec.IntValue DEATH_XP;
    public static final ForgeConfigSpec.DoubleValue PHASE_NOVA_DAMAGE_MULTIPLIER;
    public static final ForgeConfigSpec.BooleanValue FOOD_DRAIN_ENABLED;
    public static final ForgeConfigSpec.BooleanValue TELEPORT_COUNTER_DIVE_ENABLED;
    public static final ForgeConfigSpec.BooleanValue FORCE_CHUNK_LOAD_ENABLED;
    public static final ForgeConfigSpec.BooleanValue ANTI_CHEAT_MODE;
    public static final ForgeConfigSpec.BooleanValue MAIDEN_ENABLED;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        HEALTH = builder
                .comment("Sets the undefined wither's max health, Default: 1453")
                .defineInRange("undefined_wither_health", (double) WitherTitleHelper.UNDEFINED_MAX_HEALTH, 1.0D, 1_000_000.0D);
        HURT_LIMIT = builder
                .comment("Limit the amount of damage the undefined wither takes each tick. Default: 20.0")
                .defineInRange("undefined_wither_hurt_limit", (double) WitherTitleHelper.UNDEFINED_DAMAGE_CAP, 0.0D, 1_000_000.0D);
        SOUL_HURT_LIMIT = builder
                .comment("Limit soul damage the undefined wither takes per hit. Default: 200.0")
                .defineInRange("undefined_wither_soul_hurt_limit", 200.0D, 0.0D, 1_000_000.0D);
        HURT_DEFEND_TICKS = builder
                .comment("Hurt-defend i-frames after a hit, in ticks. Default: 30")
                .defineInRange("undefined_wither_hurt_defend_ticks", WitherTitleHelper.HURT_DEFEND_TICKS, 0, 20_000);
        SERVANT_LIFETIME_TICKS = builder
                .comment("Lifetime in ticks of undefined wither's summoned wither-skeleton servants before they vanish (Goety-style limited life). Default: 1200 (60s). 0 = permanent.")
                .defineInRange("undefined_wither_servant_lifetime_ticks", WitherTitleHelper.SERVANT_LIFETIME_TICKS, 0, 1_000_000);
        NO_FLIGHT_ENABLED = builder
                .comment("Enable the undefined wither's no-flight zone for non-creative players. Default: true")
                .define("undefined_wither_no_flight_enabled", true);
        NO_FLIGHT_RADIUS = builder
                .comment("Radius (in blocks) of the undefined wither's no-flight zone. Default: 128.0")
                .defineInRange("undefined_wither_no_flight_radius", 128.0D, 0.0D, 512.0D);
        DEATH_XP = builder
                .comment("Total experience dropped when the undefined wither is truly killed. Default: 600000")
                .defineInRange("undefined_wither_death_xp", 600000, 0, 100_000_000);
        PHASE_NOVA_DAMAGE_MULTIPLIER = builder
                .comment("Damage multiplier for the undefined wither's half-health Soul Nova shockwave. Default: 1.0")
                .defineInRange("undefined_wither_phase_nova_damage_multiplier", 1.0D, 0.0D, 100.0D);
        FOOD_DRAIN_ENABLED = builder
                .comment("Allow the undefined wither (at <=30% health) to drain target food level for bonus damage. Default: true")
                .define("undefined_wither_food_drain_enabled", true);
        TELEPORT_COUNTER_DIVE_ENABLED = builder
                .comment("Allow the undefined wither to trigger a single counter-dive charge when its target teleports/dashes. Default: true")
                .define("undefined_wither_teleport_counter_dive_enabled", true);
        FORCE_CHUNK_LOAD_ENABLED = builder
                .comment("Force-load the chunk containing a live undefined wither. Default: true")
                .define("undefined_wither_force_chunk_load_enabled", true);
        ANTI_CHEAT_MODE = builder
                .comment("Block unapproved direct health writes and untrusted hurt scopes instead of slowly applying damage adaptation. Default: true")
                .define("undefined_wither_anti_cheat_mode", true);
        MAIDEN_ENABLED = builder
                .comment("Render the undefined wither with the maiden GeckoLib model. Default: true. Set false to keep the original wither appearance.")
                .define("undefined_wither_maiden_enabled", true);
        SPEC = builder.build();
    }

    public static float maxHealth() {
        try {
            return HEALTH.get().floatValue();
        } catch (Throwable t) {
            return WitherTitleHelper.UNDEFINED_MAX_HEALTH;
        }
    }

    public static float hurtLimit() {
        try {
            return HURT_LIMIT.get().floatValue();
        } catch (Throwable t) {
            return WitherTitleHelper.UNDEFINED_DAMAGE_CAP;
        }
    }

    public static float soulHurtLimit() {
        try {
            return SOUL_HURT_LIMIT.get().floatValue();
        } catch (Throwable t) {
            return 200.0F;
        }
    }

    public static int hurtDefendTicks() {
        try {
            return HURT_DEFEND_TICKS.get();
        } catch (Throwable t) {
            return WitherTitleHelper.HURT_DEFEND_TICKS;
        }
    }

    public static int servantLifetimeTicks() {
        try {
            return SERVANT_LIFETIME_TICKS.get();
        } catch (Throwable t) {
            return WitherTitleHelper.SERVANT_LIFETIME_TICKS;
        }
    }

    public static boolean noFlightEnabled() {
        try {
            return NO_FLIGHT_ENABLED.get();
        } catch (Throwable t) {
            return true;
        }
    }

    public static double noFlightRadius() {
        try {
            return NO_FLIGHT_RADIUS.get();
        } catch (Throwable t) {
            return 128.0D;
        }
    }

    public static int deathXp() {
        try {
            return DEATH_XP.get();
        } catch (Throwable t) {
            return 600000;
        }
    }

    public static float phaseNovaDamageMultiplier() {
        try {
            return PHASE_NOVA_DAMAGE_MULTIPLIER.get().floatValue();
        } catch (Throwable t) {
            return 1.0F;
        }
    }

    public static boolean foodDrainEnabled() {
        try {
            return FOOD_DRAIN_ENABLED.get();
        } catch (Throwable t) {
            return true;
        }
    }

    public static boolean antiCheatMode() {
        try {
            return ANTI_CHEAT_MODE.get();
        } catch (Throwable t) {
            return true;
        }
    }

    public static boolean teleportCounterDiveEnabled() {
        try {
            return TELEPORT_COUNTER_DIVE_ENABLED.get();
        } catch (Throwable t) {
            return true;
        }
    }

    public static boolean forceChunkLoadEnabled() {
        try {
            return FORCE_CHUNK_LOAD_ENABLED.get();
        } catch (Throwable t) {
            return true;
        }
    }

    public static boolean maidenEnabled() {
        try {
            return MAIDEN_ENABLED.get();
        } catch (Throwable t) {
            return true;
        }
    }

    private WitherTitleConfig() {
    }
}