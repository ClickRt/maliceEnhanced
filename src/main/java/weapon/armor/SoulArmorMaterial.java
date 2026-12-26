package weapon.armor;

import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.ItemLike;
import weapon.armor.SoulArmorStats;

public enum SoulArmorMaterial implements ArmorMaterial
{
    INSTANCE;


    public int getDurabilityForType(ArmorItem.Type type) {
        return 0;
    }

    public int getDefenseForType(ArmorItem.Type type) {
        return SoulArmorStats.of(type).armor();
    }

    public int getEnchantmentValue() {
        return 66;
    }

    public SoundEvent getEquipSound() {
        return SoundEvents.ARMOR_EQUIP_NETHERITE;
    }

    public Ingredient getRepairIngredient() {
        return Ingredient.of((ItemLike[])new ItemLike[]{Items.NETHER_STAR});
    }

    public String getName() {
        return "soul";
    }

    public float getToughness() {
        return 0.0f;
    }

    public float getKnockbackResistance() {
        return 0.0f;
    }
}

