package weapon;

import com.google.common.collect.HashMultimap;
import com.google.common.collect.Multimap;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.Tier;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.ForgeMod;
import wither_title.WitherTitleHelper;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 灵魂像素镐（{@code soul_pixel_pickaxe}）。
 *
 * <p>无限耐久、瞬间破坏的挖矿工具：{@code getDestroyProgress} 由
 * {@code SoulPixelUnbreakableMineMixin} 钉死为 0.74，掉落由
 * {@code SoulPixelUnbreakableDropMixin} 兜底，时运固定 X 由
 * {@code SoulPixelFortuneMixin} 提供。
 *
 * <p>潜行 + 右键在「精准采集 / 时运」之间切换。
 * 近战伤害走 {@link SoulSwordEventHandler#applyWeaponSoulDamage}，数值夸张但按灵魂伤害结算。
 */
public class SoulPixelPickaxeItem extends PickaxeItem {

    public static final float SOUL_MELEE_DAMAGE = 2.7182818E14F;
    /** 与 {@code SoulPixelUnbreakableMineMixin} 里的硬编码值保持一致。 */
    public static final float UNBREAKABLE_PROGRESS_PER_TICK = 0.74F;

    private static final String TAG_SILK_MODE = "soul_pixel_silk";
    private static final UUID BLOCK_REACH_UUID = UUID.fromString("7c1e04b6-2d95-4a38-b17f-6a8d4c90e322");
    private static final UUID ENTITY_REACH_UUID = UUID.fromString("5f3a9d21-8c1b-4e6f-9a2d-37b0e1f4c605");

    private static final Tier SOUL_PIXEL_TIER = new Tier() {
        @Override
        public int getUses() {
            return -1;
        }

        @Override
        public float getSpeed() {
            return 666.0F;
        }

        @Override
        public float getAttackDamageBonus() {
            return SOUL_MELEE_DAMAGE;
        }

        @Override
        public int getLevel() {
            return 999;
        }

        @Override
        public int getEnchantmentValue() {
            return 100;
        }

        @Override
        public Ingredient getRepairIngredient() {
            return Ingredient.of(Items.NETHER_STAR);
        }
    };

    public SoulPixelPickaxeItem() {
        super(SOUL_PIXEL_TIER, 3, -2.6F, new Item.Properties().fireResistant().durability(-1));
    }

    /** 精准采集模式判定：附魔表里带 SILK_TOUCH 即为精准。 */
    public static boolean isSilkMode(ItemStack stack) {
        return !stack.isEmpty()
                && stack.is(WeaponItems.SOUL_PIXEL_PICKAXE.get())
                && EnchantmentHelper.getEnchantments(stack).containsKey(Enchantments.SILK_TOUCH);
    }

    @Override
    public Multimap<Attribute, AttributeModifier> getDefaultAttributeModifiers(EquipmentSlot slot) {
        Multimap<Attribute, AttributeModifier> modifiers = HashMultimap.create(super.getDefaultAttributeModifiers(slot));
        if (slot == EquipmentSlot.MAINHAND) {
            modifiers.put(ForgeMod.BLOCK_REACH.get(),
                    new AttributeModifier(BLOCK_REACH_UUID, "SoulPixel block reach bonus",
                            2.0, AttributeModifier.Operation.ADDITION));
            modifiers.put(ForgeMod.ENTITY_REACH.get(),
                    new AttributeModifier(ENTITY_REACH_UUID, "SoulPixel entity reach bonus",
                            2.0, AttributeModifier.Operation.ADDITION));
        }
        return modifiers;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!player.isShiftKeyDown()) return InteractionResultHolder.pass(stack);
        if (!stack.is(WeaponItems.SOUL_PIXEL_PICKAXE.get())) return InteractionResultHolder.pass(stack);

        if (!level.isClientSide) {
            Map<Enchantment, Integer> enchantments = new HashMap<>(EnchantmentHelper.getEnchantments(stack));
            boolean silk = !isSilkMode(stack);
            if (silk) {
                enchantments.put(Enchantments.SILK_TOUCH, 1);
            } else {
                enchantments.remove(Enchantments.SILK_TOUCH);
            }
            EnchantmentHelper.setEnchantments(enchantments, stack);
            if (stack.hasTag()) {
                stack.getTag().remove(TAG_SILK_MODE);
            }
            MutableComponent msg = Component.translatable(
                    "item.malice_enhanced.soul_pixel_pickaxe.mode." + (silk ? "silk" : "fortune"));
            player.displayClientMessage(msg, true);
            level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME,
                    SoundSource.PLAYERS, 0.8F, silk ? 0.8F : 1.4F);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    @Override
    public boolean isDamageable(ItemStack stack) {
        return false;
    }

    @Override
    public boolean canBeDepleted() {
        return false;
    }

    @Override
    public boolean onLeftClickEntity(ItemStack stack, Player player, Entity entity) {
        if (player.level().isClientSide) return false;
        if (!(entity instanceof LivingEntity target)) return false;
        if (target.isRemoved() || target.isInvulnerable()) return false;

        boolean applied = SoulSwordEventHandler.applyWeaponSoulDamage(
                target, player, SOUL_MELEE_DAMAGE, true);
        if (applied) {
            player.swing(InteractionHand.MAIN_HAND);
            player.level().playSound(null, player.blockPosition(),
                    SoundEvents.PLAYER_ATTACK_STRONG, SoundSource.PLAYERS, 1.0F, 1.0F);
        }
        return applied;
    }

    @Override
    public Component getName(ItemStack stack) {
        if (stack.hasCustomHoverName()) return super.getName(stack);
        String text = Language.getInstance().getOrDefault(this.getDescriptionId());
        return WitherTitleHelper.gradientTextAnimated(text, 458746, 5084927, 267004, 7559659, Style.EMPTY);
    }
}
