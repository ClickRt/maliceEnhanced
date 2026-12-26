package weapon;

import com.google.common.collect.HashMultimap;
import com.google.common.collect.Multimap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.UUID;

/**
 * 无垠长魂之剑·倪都斯（{@code soul_sword_nidus}）。
 *
 * <p>与「无垠长魂之剑」共用同一套近战/格挡骨架，但把所有「秒杀级」特权关掉：
 * <ul>
 *   <li>{@link #soulWriteBossChannel()} 返回 {@code false}——不走 Boss 直写通道、
 *       不改写血量上限、不触发黑洞或影子血结算；</li>
 *   <li>每刀固定 {@value #SOUL_DAMAGE_PER_HIT} 点灵魂伤害（父类是按最大生命的 2% + 20）；</li>
 *   <li>不挂 {@code resistance_blockade} 效果，也不标记治疗抑制；</li>
 *   <li>护甲/韧性/移速加成改为 4 / 2 / +0.2（父类为 40 / 20 / +0.2）；</li>
 *   <li>每秒回复最大生命的 1%（父类 5%），且不回饱食度；</li>
 *   <li>格挡时投射物免伤、其余伤害减半（父类只减半）；</li>
 *   <li>持有期间所有负面效果的持续时间减半；</li>
 *   <li>有耐久（{@value #MAX_DAMAGE}），可附魔。</li>
 * </ul>
 */
public class SoulSwordNidusItem extends SoulSwordItem {

    private static final float PANEL_ATTACK_DAMAGE = 12.0F;
    private static final float PANEL_ATTACK_SPEED_MODIFIER = -2.4F;
    private static final float SOUL_DAMAGE_PER_HIT = 6.0F;
    private static final int MAX_DAMAGE = 6666;
    private static final int ENCHANT_VALUE = 25;
    @Override
    protected boolean soulWriteBossChannel() {
        return false;
    }

    @Override
    protected float perHitDirectWrite(LivingEntity target) {
        return SOUL_DAMAGE_PER_HIT;
    }

    @Override
    protected double reachBonus() {
        return 1.0;
    }

    @Override
    public Multimap<Attribute, AttributeModifier> getDefaultAttributeModifiers(EquipmentSlot slot) {
        Multimap<Attribute, AttributeModifier> modifiers = HashMultimap.create(super.getDefaultAttributeModifiers(slot));
        if (slot == EquipmentSlot.MAINHAND) {
            // 先摘掉父类那套「面板伤害 = 无穷大」的修正，再加上本武器自己的数值
            modifiers.entries().removeIf(entry -> {
                UUID id = entry.getValue().getId();
                return id.equals(Item.BASE_ATTACK_DAMAGE_UUID)
                        || id.equals(Item.BASE_ATTACK_SPEED_UUID);
            });
            modifiers.put(Attributes.ATTACK_DAMAGE,
                    new AttributeModifier(Item.BASE_ATTACK_DAMAGE_UUID, "Weapon modifier",
                            PANEL_ATTACK_DAMAGE, AttributeModifier.Operation.ADDITION));
            modifiers.put(Attributes.ATTACK_SPEED,
                    new AttributeModifier(Item.BASE_ATTACK_SPEED_UUID, "Weapon modifier",
                            PANEL_ATTACK_SPEED_MODIFIER, AttributeModifier.Operation.ADDITION));
        }
        return modifiers;
    }

    @Override
    public int getEnchantmentValue() {
        return ENCHANT_VALUE;
    }

    @Override
    public boolean isDamageable(ItemStack stack) {
        return true;
    }

    @Override
    public boolean canBeDepleted() {
        return true;
    }

    @Override
    public int getMaxDamage(ItemStack stack) {
        return MAX_DAMAGE;
    }

    @Override
    public void onCraftedBy(ItemStack stack, Level level, Player player) {
        stack.removeTagKey("Unbreakable");
        IronSpellsCompat.prepareSword(stack);
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slotId, boolean isSelected) {
        if (!level.isClientSide) {
            stack.removeTagKey("Unbreakable");
            IronSpellsCompat.prepareSword(stack);
        }
    }

    /** 父类拉弓式的 use 行为对剑没有意义——空实现。 */
    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int timeLeft) {
    }

    @Override
    protected int[] gradientColors() {
        return new int[]{16765514, 16726570, 14687153};
    }

    @Override
    protected boolean animatedName() {
        return false;
    }
}
