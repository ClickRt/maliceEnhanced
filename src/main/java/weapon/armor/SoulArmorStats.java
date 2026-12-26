package weapon.armor;

import net.minecraft.world.item.ArmorItem;

public final class SoulArmorStats {
    private static final Stats HELMET = new Stats("helmet", 8, 3.0, 2.0, 0.15, 2, 0.2, 0.3, 0.3, 0.2, 0.05, 0.2, 0.1, 0.06, 0.0, 0.5, 0.2, 200, 0.1, 0.2, 0.0);
    private static final Stats CHESTPLATE = new Stats("chestplate", 12, 4.0, 3.0, 0.15, 2, 0.3, 0.35, 0.25, 0.4, 0.1, 0.2, 0.1, 0.06, 0.0, 0.5, 0.2, 200, 0.1, 0.25, 0.0);
    private static final Stats LEGGINGS = new Stats("leggings", 10, 3.0, 4.0, 0.15, 2, 0.2, 0.3, 0.3, 0.2, 0.1, 0.2, 0.1, 0.06, 0.0, 0.5, 0.2, 200, 0.1, 0.25, 0.0);
    // 靴子移动速度加成：0.02 → 0.20（+2% → +20%）
    private static final Stats BOOTS = new Stats("boots", 6, 2.0, 3.0, 0.15, 2, 0.3, 0.25, 0.3, 0.2, 0.05, 0.2, 0.1, 0.06, 0.20, 0.5, 0.2, 200, 0.1, 0.2, 0.5);

    private SoulArmorStats() {
    }

    public static Stats of(ArmorItem.Type type) {
        return switch (type) {
            case HELMET -> HELMET;
            case CHESTPLATE -> CHESTPLATE;
            case LEGGINGS -> LEGGINGS;
            case BOOTS -> BOOTS;
            default -> throw new IncompatibleClassChangeError();
        };
    }

    public record Stats(String id, int armor, double toughness, double knockbackResistance, double soulDiscount, int protectionLevels, double magicResistance, double fireResistance, double explosionResistance, double projectileResistance, double soulResistance, double witchPower, double focusCooldownReduction, double soulFlow, double moveSpeed, double spellPower, double soulSpellPower, int maxMana, double cooldownReduction, double manaRegen, double castMoveSpeed) {
    }
}

