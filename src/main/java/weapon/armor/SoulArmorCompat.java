package weapon.armor;

import com.mojang.logging.LogUtils;
import java.util.Locale;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraftforge.registries.ForgeRegistries;
import org.slf4j.Logger;

public final class SoulArmorCompat {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static boolean scanned;
    private static Attribute goetySoulDiscount;
    private static Attribute goetyWitchPower;
    private static Attribute goetyFocusCooldown;
    private static Attribute goetySoulFlow;

    private SoulArmorCompat() {
    }

    private static synchronized void scan() {
        if (scanned) {
            return;
        }
        scanned = true;
        try {
            for (Attribute attribute : ForgeRegistries.ATTRIBUTES.getValues()) {
                ResourceLocation key = ForgeRegistries.ATTRIBUTES.getKey(attribute);
                if (key == null) continue;
                String namespace = key.getNamespace();
                String path = key.getPath().toLowerCase(Locale.ROOT);
                if (!"goety".equals(namespace)) continue;
                if (goetySoulDiscount == null && path.contains("discount")) {
                    goetySoulDiscount = attribute;
                    continue;
                }
                if (goetyWitchPower == null && path.contains("witch")) {
                    goetyWitchPower = attribute;
                    continue;
                }
                if (goetyFocusCooldown == null && path.contains("focus") && path.contains("cooldown")) {
                    goetyFocusCooldown = attribute;
                    continue;
                }
                if (goetySoulFlow != null || !path.contains("soul") || !path.contains("flow") && !path.contains("reflux") && !path.contains("return")) continue;
                goetySoulFlow = attribute;
            }
        }
        catch (Throwable throwable) {
            LOGGER.warn("[SoulArmor] \u5c5e\u6027\u6865\u626b\u63cf\u5931\u8d25\uff1a{}", throwable.toString());
        }
    }

    public static Attribute goetySoulDiscount() {
        SoulArmorCompat.scan();
        return goetySoulDiscount;
    }

    public static Attribute goetyWitchPower() {
        SoulArmorCompat.scan();
        return goetyWitchPower;
    }

    public static Attribute goetyFocusCooldown() {
        SoulArmorCompat.scan();
        return goetyFocusCooldown;
    }

    public static Attribute goetySoulFlow() {
        SoulArmorCompat.scan();
        return goetySoulFlow;
    }
}

