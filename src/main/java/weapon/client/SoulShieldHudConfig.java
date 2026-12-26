package weapon.client;

import java.util.Locale;
import net.minecraftforge.common.ForgeConfigSpec;

public final class SoulShieldHudConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.IntValue SCALE;
    public static final ForgeConfigSpec.ConfigValue<String> ALIGN_X;
    public static final ForgeConfigSpec.IntValue OFFSET_X;
    public static final ForgeConfigSpec.IntValue OFFSET_Y;

    public static int scale() {
        try {
            return Math.max(1, Math.min(4, (Integer)SCALE.get()));
        }
        catch (Throwable t) {
            return 1;
        }
    }

    public static int offsetX() {
        try {
            return (Integer)OFFSET_X.get();
        }
        catch (Throwable t) {
            return 0;
        }
    }

    public static int offsetY() {
        try {
            return (Integer)OFFSET_Y.get();
        }
        catch (Throwable t) {
            return 0;
        }
    }

    public static Align alignX() {
        try {
            String raw = (String)ALIGN_X.get();
            if (raw != null) {
                String s = raw.trim().toLowerCase(Locale.ROOT);
                if (s.startsWith("c")) {
                    return Align.CENTER;
                }
                if (s.startsWith("r")) {
                    return Align.RIGHT;
                }
            }
        }
        catch (Throwable throwable) {
            // empty catch block
        }
        return Align.LEFT;
    }

    private SoulShieldHudConfig() {
    }

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        builder.comment("\u7075\u9b42\u62a4\u76fe HUD\uff08\u9752\u8272\u76fe\u6761\uff09\u7684\u5927\u5c0f\u4e0e\u4f4d\u7f6e\u5fae\u8c03 / Soul shield HUD size & position tuning").push("soul_shield_hud");
        SCALE = builder.comment("\u76fe\u6761\u6574\u4f53\u653e\u5927\u500d\u6570\uff0c\u6574\u6570\u50cf\u7d20\u500d\u7387\uff0c1=\u539f\u59cb\u5927\u5c0f\uff0c4=\u56db\u500d\u3002Default: 1").defineInRange("hud_scale", 1, 1, 4);
        ALIGN_X = builder.comment("\u6c34\u5e73\u951a\u70b9\uff1a\"left\"=\u8d34\u5728\u5c4f\u5e55\u5de6\u4e0b\u89d2\uff08\u9ed8\u8ba4\uff09\uff0c\"center\"=\u5c4f\u5e55\u6c34\u5e73\u5c45\u4e2d\uff0c\"right\"=\u8d34\u53f3\u3002Default: left").define("hud_align_x", "left");
        OFFSET_X = builder.comment("\u5728\u951a\u70b9\u57fa\u7840\u4e0a\u989d\u5916\u53f3\u79fb\u7684\u50cf\u7d20\uff08GUI \u5750\u6807\uff0c\u8d1f\u503c\u5de6\u79fb\uff09\u3002Default: 0").defineInRange("hud_offset_x", 0, -100000, 100000);
        OFFSET_Y = builder.comment("\u5728\u951a\u70b9\u57fa\u7840\u4e0a\u989d\u5916\u4e0b\u79fb\u7684\u50cf\u7d20\uff08GUI \u5750\u6807\uff0c\u8d1f\u503c\u4e0a\u79fb\uff09\u3002Default: 0").defineInRange("hud_offset_y", 0, -100000, 100000);
        builder.pop();
        SPEC = builder.build();
    }

    public static enum Align {
        LEFT,
        CENTER,
        RIGHT;

    }
}

