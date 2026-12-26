package weapon.armor;

import com.google.common.collect.HashMultimap;
import com.google.common.collect.Multimap;
import com.mojang.logging.LogUtils;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.slf4j.Logger;
import weapon.armor.SoulArmorMaterial;
import weapon.IronSpellsCompat;
import weapon.armor.SoulArmorStats;

public class SoulArmorItem
extends ArmorItem {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String UNBREAKABLE = "Unbreakable";
    private final ArmorItem.Type armorType;
    private final SoulArmorStats.Stats stats;
    private static final String[] SET2_LINES = new String[]{"set2_a", "set2_b", "set2_c", "set2_d", "set2_e"};
    private static final String[] SET4_LINES = new String[]{"set4_a", "set4_b", "set4_c", "set4_d", "set4_e", "set4_f", "set4_g"};

    public SoulArmorItem(ArmorItem.Type type) {
        super((ArmorMaterial)SoulArmorMaterial.INSTANCE, type, new Item.Properties().fireResistant().rarity(Rarity.EPIC).stacksTo(1));
        this.armorType = type;
        this.stats = SoulArmorStats.of(type);
    }

    public ArmorItem.Type armorType() {
        return this.armorType;
    }

    public Component getName(ItemStack stack) {
        String text = Component.translatable((String)this.getDescriptionId(stack)).getString();
        long tick = System.currentTimeMillis() / 100L;
        MutableComponent result = Component.literal((String)"");
        int n = Math.max(text.length(), 1);
        for (int i = 0; i < text.length(); ++i) {
            float t = (float)((tick + (long)(i * (20 / n))) % 20L) / 20.0f;
            int color = SoulArmorItem.lerp3Color(458746, 267004, 7559659, t);
            result.append((Component)Component.literal((String)String.valueOf(text.charAt(i))).withStyle(Style.EMPTY.withColor(TextColor.fromRgb((int)color))));
        }
        return result;
    }

    private static int lerp3Color(int c1, int c2, int c3, float t) {
        if (t < 0.33333334f) {
            return SoulArmorItem.lerpColor(c1, c2, t * 3.0f);
        }
        if (t < 0.6666667f) {
            return SoulArmorItem.lerpColor(c2, c3, (t - 0.33333334f) * 3.0f);
        }
        return SoulArmorItem.lerpColor(c3, c1, (t - 0.6666667f) * 3.0f);
    }

    private static int lerpColor(int from, int to, float t) {
        int fr = from >> 16 & 0xFF;
        int fg = from >> 8 & 0xFF;
        int fb = from & 0xFF;
        int tr = to >> 16 & 0xFF;
        int tg = to >> 8 & 0xFF;
        int tb = to & 0xFF;
        int r = (int)((float)fr + (float)(tr - fr) * t);
        int g = (int)((float)fg + (float)(tg - fg) * t);
        int b = (int)((float)fb + (float)(tb - fb) * t);
        return r << 16 | g << 8 | b;
    }

    public SoulArmorStats.Stats stats() {
        return this.stats;
    }

    public int getEnchantmentValue() {
        return 66;
    }

    public boolean isEnchantable(ItemStack stack) {
        return stack.getMaxStackSize() == 1;
    }

    public boolean isDamageable(ItemStack stack) {
        return false;
    }

    public boolean canBeDepleted() {
        return false;
    }

    public Multimap<Attribute, AttributeModifier> getDefaultAttributeModifiers(EquipmentSlot slot) {
        Multimap<Attribute, AttributeModifier> base = super.getDefaultAttributeModifiers(slot);
        if (slot != this.getEquipmentSlot()) {
            return base;
        }
        HashMultimap<Attribute, AttributeModifier> modifiers = HashMultimap.create();
        base.forEach((attribute, modifier) -> {
            if (Math.abs(modifier.getAmount()) > 1.0E-9) {
                modifiers.put(attribute, modifier);
            }
        });
        modifiers.put(Attributes.ARMOR_TOUGHNESS, new AttributeModifier(this.uuid("toughness"), "soul_armor_toughness", this.stats.toughness(), AttributeModifier.Operation.ADDITION));
        modifiers.put(Attributes.KNOCKBACK_RESISTANCE, new AttributeModifier(this.uuid("knockback"), "soul_armor_knockback", this.stats.knockbackResistance(), AttributeModifier.Operation.ADDITION));
        // 每件 +1 最大生命值：四件齐套共 +4（20 → 24）。
        // 纯加法修正，随穿脱自动增减，不写入永久属性。
        modifiers.put(Attributes.MAX_HEALTH, new AttributeModifier(
                this.uuid("max_health"), "soul_armor_max_health", 1.0D, AttributeModifier.Operation.ADDITION));
        return modifiers;
    }

    private UUID uuid(String suffix) {
        return UUID.nameUUIDFromBytes(("malice_enhanced:soul_armor/" + this.armorType.getName() + "/" + suffix).getBytes(StandardCharsets.UTF_8));
    }

    public void onCraftedBy(ItemStack stack, Level level, Player player) {
        stack.getOrCreateTag().putBoolean(UNBREAKABLE, true);
    }

    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slotId, boolean isSelected) {
        super.inventoryTick(stack, level, entity, slotId, isSelected);
        if (level.isClientSide) {
            return;
        }
        stack.getOrCreateTag().putBoolean(UNBREAKABLE, true);
        if (EnchantmentHelper.hasVanishingCurse((ItemStack)stack) && entity instanceof Player) {
            Player player = (Player)entity;
            this.vanishFrom(player, stack, level);
        }
    }

    private void vanishFrom(Player player, ItemStack stack, Level level) {
        int i;
        boolean removed = false;
        Inventory inventory = player.getInventory();
        for (i = 0; i < inventory.armor.size(); ++i) {
            if (inventory.armor.get(i) != stack) continue;
            inventory.armor.set(i, ItemStack.EMPTY);
            removed = true;
        }
        for (i = 0; i < inventory.items.size(); ++i) {
            if (inventory.items.get(i) != stack) continue;
            inventory.items.set(i, ItemStack.EMPTY);
            removed = true;
        }
        for (i = 0; i < inventory.offhand.size(); ++i) {
            if (inventory.offhand.get(i) != stack) continue;
            inventory.offhand.set(i, ItemStack.EMPTY);
            removed = true;
        }
        if (!removed) {
            return;
        }
        if (level instanceof ServerLevel) {
            ServerLevel serverLevel = (ServerLevel)level;
            serverLevel.sendParticles((ParticleOptions)ParticleTypes.SOUL, player.getX(), player.getY() + 1.0, player.getZ(), 42, 0.35, 0.7, 0.35, 0.02);
        }
        level.playSound(null, player.blockPosition(), SoundEvents.SOUL_ESCAPE, SoundSource.PLAYERS, 1.0f, 0.7f);
        LOGGER.debug("[SoulArmor] {} \u4e0a\u7684 {} \u56e0\u6d88\u5931\u8bc5\u5492\u6e6e\u706d", player.getScoreboardName(), this.armorType.getName());
    }

    public boolean onEntityItemUpdate(ItemStack stack, ItemEntity entity) {
        if (!entity.isInvulnerable()) {
            entity.setInvulnerable(true);
        }
        return false;
    }

    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, level, tooltip, flag);
        tooltip.add((Component)Component.translatable((String)"tooltip.malice_enhanced.soul_armor.subtitle").withStyle(ChatFormatting.BLUE));
        tooltip.add((Component)Component.translatable((String)"tooltip.malice_enhanced.soul_armor.alt_hint", (Object[])new Object[]{Component.literal((String)"Alt").withStyle(ChatFormatting.GOLD)}).withStyle(ChatFormatting.LIGHT_PURPLE));
        tooltip.add((Component)Component.translatable((String)"tooltip.malice_enhanced.soul_armor.shift_hint", (Object[])new Object[]{Component.literal((String)"Shift").withStyle(ChatFormatting.GOLD)}).withStyle(ChatFormatting.LIGHT_PURPLE));
        boolean shift = SoulArmorItem.shiftDown();
        boolean alt = SoulArmorItem.altDown();
        if (!shift && !alt) {
            SoulArmorItem.line(tooltip, "soul_discount", ChatFormatting.GREEN, SoulArmorItem.pct(this.stats.soulDiscount()));
            return;
        }
        if (shift) {
            tooltip.add((Component)Component.empty());
            tooltip.add((Component)Component.translatable((String)"tooltip.malice_enhanced.soul_armor.goety_section").withStyle(ChatFormatting.WHITE));
            SoulArmorItem.line(tooltip, "soul_discount", ChatFormatting.BLUE, SoulArmorItem.pct(this.stats.soulDiscount()));
            SoulArmorItem.line(tooltip, "protection", ChatFormatting.BLUE, SoulArmorItem.fmt(this.stats.protectionLevels()));
            SoulArmorItem.line(tooltip, "magic_res", ChatFormatting.BLUE, SoulArmorItem.pct(this.stats.magicResistance()));
            SoulArmorItem.line(tooltip, "fire_res", ChatFormatting.BLUE, SoulArmorItem.pct(this.stats.fireResistance()));
            SoulArmorItem.line(tooltip, "explosion_res", ChatFormatting.BLUE, SoulArmorItem.pct(this.stats.explosionResistance()));
            SoulArmorItem.line(tooltip, "projectile_res", ChatFormatting.BLUE, SoulArmorItem.pct(this.stats.projectileResistance()));
            SoulArmorItem.line(tooltip, "soul_res", ChatFormatting.BLUE, SoulArmorItem.pct(this.stats.soulResistance()));
            SoulArmorItem.line(tooltip, "witch_power", ChatFormatting.BLUE, SoulArmorItem.fmt(this.stats.witchPower()));
            SoulArmorItem.line(tooltip, "focus_cd", ChatFormatting.BLUE, SoulArmorItem.pct(this.stats.focusCooldownReduction()));
            SoulArmorItem.line(tooltip, "soulflow", ChatFormatting.BLUE, SoulArmorItem.fmt(this.stats.soulFlow()));
            if (this.stats.moveSpeed() > 0.0) {
                SoulArmorItem.line(tooltip, "move_speed", ChatFormatting.BLUE, SoulArmorItem.pct(this.stats.moveSpeed()));
            }
            tooltip.add((Component)Component.empty());
            SoulArmorItem.line(tooltip, "soul_spell_power", ChatFormatting.LIGHT_PURPLE, SoulArmorItem.pct(this.stats.soulSpellPower()));
            if (IronSpellsCompat.isLoaded()) {
                tooltip.add(Component.translatable("tooltip.malice_enhanced.soul_armor.isb_section").withStyle(ChatFormatting.WHITE));
                SoulArmorItem.line(tooltip, "spell_power", ChatFormatting.LIGHT_PURPLE, SoulArmorItem.pct(this.stats.spellPower()));
                SoulArmorItem.line(tooltip, "max_mana", ChatFormatting.LIGHT_PURPLE, SoulArmorItem.fmt(this.stats.maxMana()));
                SoulArmorItem.line(tooltip, "cooldown", ChatFormatting.LIGHT_PURPLE, SoulArmorItem.pct(this.stats.cooldownReduction()));
                SoulArmorItem.line(tooltip, "mana_regen", ChatFormatting.LIGHT_PURPLE, SoulArmorItem.pct(this.stats.manaRegen()));
                if (this.stats.castMoveSpeed() > 0.0) {
                    SoulArmorItem.line(tooltip, "cast_speed", ChatFormatting.LIGHT_PURPLE, SoulArmorItem.pct(this.stats.castMoveSpeed()));
                }
            }
        }
        if (alt) {
            tooltip.add((Component)Component.empty());
            tooltip.add((Component)Component.translatable((String)"tooltip.malice_enhanced.soul_armor.set_header").withStyle(ChatFormatting.GOLD));
            tooltip.add((Component)Component.translatable((String)"tooltip.malice_enhanced.soul_armor.set2_header").withStyle(ChatFormatting.GREEN));
            for (String key : SET2_LINES) {
                SoulArmorItem.line(tooltip, key, ChatFormatting.DARK_GREEN, new String[0]);
            }
            tooltip.add((Component)Component.translatable((String)"tooltip.malice_enhanced.soul_armor.set4_header").withStyle(ChatFormatting.GREEN));
            for (String key : SET4_LINES) {
                SoulArmorItem.line(tooltip, key, ChatFormatting.DARK_GREEN, new String[0]);
            }
        }
    }

    private static void line(List<Component> tooltip, String key, ChatFormatting color, String ... args) {
        tooltip.add((Component)Component.translatable((String)("tooltip.malice_enhanced.soul_armor." + key), (Object[])args).withStyle(color));
    }

    private static boolean shiftDown() {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            return Screen.hasShiftDown();
        }
        return false;
    }

    private static boolean altDown() {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            return Screen.hasAltDown();
        }
        return false;
    }

    private static String fmt(double value) {
        return value == Math.floor(value) ? String.valueOf((long)value) : String.valueOf(value);
    }

    private static String pct(double value) {
        return SoulArmorItem.fmt((double)Math.round(value * 1000.0) / 10.0);
    }

    @Nullable
    public static SoulArmorItem worn(Player player, EquipmentSlot slot) {
        SoulArmorItem item;
        if (player == null) {
            return null;
        }
        ItemStack stack = player.getItemBySlot(slot);
        Item item2 = stack.getItem();
        if (item2 instanceof SoulArmorItem && (item = (SoulArmorItem)item2).getEquipmentSlot() == slot) {
            return item;
        }
        return null;
    }

    private static boolean isWearing(LivingEntity entity, EquipmentSlot slot) {
        return entity.getItemBySlot(slot).getItem() instanceof SoulArmorItem;
    }
}

