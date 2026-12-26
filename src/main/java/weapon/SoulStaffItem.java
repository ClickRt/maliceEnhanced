package weapon;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.Multimap;
import com.Polarice3.Goety.common.items.magic.DarkWand;
import com.Polarice3.Goety.common.items.magic.NamelessStaff;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import software.bernie.geckolib.animatable.GeoItem;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.core.animation.AnimationController;
import software.bernie.geckolib.core.animation.RawAnimation;
import software.bernie.geckolib.renderer.GeoItemRenderer;
import software.bernie.geckolib.util.GeckoLibUtil;
import weapon.client.SoulStaffItemRenderer;

/**
 * 灵魂法杖：一把<b>诡厄巫法（goety）的死灵系 Lv.2 法杖</b>。
 *
 * <p>继承链与官方"无名魔杖"完全一致：
 * <pre>NamelessStaff → DarkStaff → DarkWand → Item</pre>
 * 因此自动获得
 * <ul>
 *   <li>死灵法术类型（{@code SpellType.NECROMANCY}）；</li>
 *   <li>聚晶槽、按键切换聚晶、灵魂消耗与冷却等一整套法杖行为；</li>
 * </ul>
 *
 * <p><b>渲染：</b>刻意<b>不</b>沿用 {@code DarkWand} 的客户端扩展
 * （它会挂 Goety 自己的 BEWLR 并重写第一人称手臂变换），否则
 * {@code soul_staff.json} 里调好的手持坐标会被覆盖。这里只挂 GeckoLib 渲染器。
 */
public class SoulStaffItem
extends NamelessStaff
implements GeoItem {
    /** 闲置动画名（{@code soul_staff.animation.json} 内） */
    public static final String ANIMATION_IDLE = "soul_staff.idle";

    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);

    public SoulStaffItem() {
        // 继承 NamelessStaff 的构造：法术类型固定死灵；近战面板由下方属性覆盖
        super();
    }

    // ------------------------------------------------------------------
    // 属性
    // ------------------------------------------------------------------

    /**
     * 主手 / 副手都挂法术增益，并把攻击力 / 攻速改成法杖自己的面板：
     * {@value SoulStaffStats#ATTACK_DAMAGE} 点伤害、{@value SoulStaffStats#ATTACK_SPEED} 攻速。
     *
     * <p>面板显示值已含玩家基础攻击伤害 1、基础攻速 4，所以挂到属性上的修正值要减掉基础值，
     * 提示框里才会显示成 12 / 1.65。
     */
    @Override
    public Multimap<Attribute, AttributeModifier> getAttributeModifiers(EquipmentSlot slot, ItemStack stack) {
        Multimap<Attribute, AttributeModifier> base = super.getAttributeModifiers(slot, stack);
        if (slot != EquipmentSlot.MAINHAND && slot != EquipmentSlot.OFFHAND) {
            return base;
        }
        ImmutableMultimap.Builder<Attribute, AttributeModifier> builder = ImmutableMultimap.builder();
        for (var entry : base.entries()) {
            UUID id = entry.getValue().getId();
            if (id.equals(Item.BASE_ATTACK_DAMAGE_UUID) || id.equals(Item.BASE_ATTACK_SPEED_UUID)) {
                continue;
            }
            builder.put(entry.getKey(), entry.getValue());
        }
        // 攻击力/攻速只在主手生效；副手法杖不该给玩家加近战面板
        if (slot == EquipmentSlot.MAINHAND) {
            builder.put(Attributes.ATTACK_DAMAGE, new AttributeModifier(
                    Item.BASE_ATTACK_DAMAGE_UUID, "Weapon modifier",
                    SoulStaffStats.ATTACK_DAMAGE - 1.0D, AttributeModifier.Operation.ADDITION));
            builder.put(Attributes.ATTACK_SPEED, new AttributeModifier(
                    Item.BASE_ATTACK_SPEED_UUID, "Weapon modifier",
                    SoulStaffStats.ATTACK_SPEED - 4.0D, AttributeModifier.Operation.ADDITION));
        }
        return builder.build();
    }

    /**
     * 近战命中后追加 {@value SoulStaffStats#SOUL_DAMAGE} 点灵魂伤害。
     *
     * <p>复用剑的直写通道（{@code withBossChannel=false}：不改最大生命、不触发 Boss 特权），
     * 这样灵魂伤害同样能绕过护甲与限伤。
     */
    @Override
    public boolean hurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        boolean result = super.hurtEnemy(stack, target, attacker);
        if (!target.level().isClientSide && target.isAlive()) {
            SoulSwordEventHandler.tryDirectWriteDamage(target, attacker, SoulStaffStats.SOUL_DAMAGE, false);
        }
        return result;
    }

    // ------------------------------------------------------------------
    // 提示框
    // ------------------------------------------------------------------

    /**
     * 与剑、弓同款的流动渐变名字（青 → 蓝 → 紫，逐字相位错开）。
     *
     * <p>玩家自定义过名字（铁砧重命名）时不覆盖，交回父类处理。
     */
    @Override
    public Component getName(ItemStack stack) {
        if (stack.hasCustomHoverName()) {
            return super.getName(stack);
        }
        String text = Component.translatable(this.getDescriptionId(stack)).getString();
        return AnimatedName.of(text);
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, level, tooltip, flag);
        tooltip.add(Component.translatable("tooltip.malice_enhanced.soul_staff.soul_damage",
                        String.format("%.0f", SoulStaffStats.SOUL_DAMAGE))
                .withStyle(ChatFormatting.AQUA));
    }

    // ------------------------------------------------------------------
    // 客户端渲染
    // ------------------------------------------------------------------

    /**
     * 客户端扩展：GeckoLib 渲染器 + Goety 的施法动作，但<b>只借用施法那一帧</b>。
     *
     * <p>这里要同时满足两件互相冲突的事：
     * <ol>
     *   <li><b>施法动画</b>：抬手姿势（{@code getArmPose}）和第一人称的抬杖轨迹
     *       （{@code applyForgeHandTransform}）都写在 Goety 的
     *       {@code DarkWand.DarkWandClient} 里，不挂它法杖在施法时就不会动；</li>
     *   <li><b>闲置手持</b>：那个 {@code applyForgeHandTransform} 是"整段接管"——
     *       它一旦返回 {@code true}，原版就不再执行自己的手臂变换，
     *       {@code soul_staff.json} 里按原版语义调好的 {@code firstperson_*}
     *       会被整体替换掉。</li>
     * </ol>
     *
     * <p>解决办法是<b>按 {@code isUsingItem()} 分流</b>：
     * <ul>
     *   <li>正在施法 → 委托给 Goety，拿到标准抬杖轨迹；</li>
     *   <li>闲置 / 挥击 → 返回 {@code false}，交还原版，我们调好的 JSON 生效。</li>
     * </ul>
     *
     * <p>注意<b>不能</b>直接 {@code super.initializeClient(...)}：父类挂的是同一个
     * {@code DarkWandClient}，但它的 {@code getCustomRenderer()} 会返回 Goety 自己的
     * BEWLR，模型就不是这把法杖了。
     */
    @Override
    public void initializeClient(Consumer<IClientItemExtensions> consumer) {
        consumer.accept(new IClientItemExtensions(){
            /** 借用它的施法姿势与抬杖轨迹；同时被覆盖了 getCustomRenderer。 */
            private final DarkWand.DarkWandClient goety = new DarkWand.DarkWandClient();
            private SoulStaffItemRenderer<SoulStaffItem> renderer;

            @Override
            public GeoItemRenderer<SoulStaffItem> getCustomRenderer() {
                if (this.renderer == null) {
                    this.renderer = new SoulStaffItemRenderer<>();
                }
                return this.renderer;
            }

            /**
             * 第三人称抬手：施法时 Goety 的 {@code ISpell#getPose} 返回
             * {@code SpellPoses.SPELL}，手臂会按施法姿势抬起；不施法时是 {@code EMPTY}。
             */
            @Override
            public HumanoidModel.ArmPose getArmPose(LivingEntity entity, InteractionHand hand, ItemStack stack) {
                return this.goety.getArmPose(entity, hand, stack);
            }

            /**
             * 第一人称：只在施法期间接管，其余一律交还原版。
             *
             * <p>返回 {@code false} 是关键 —— 它让原版的
             * {@code applyItemArmTransform}（以及挥击动画）继续生效，
             * 这样 {@code firstperson_righthand} 的位移与角度才不会被架空。
             */
            @Override
            public boolean applyForgeHandTransform(PoseStack poseStack, LocalPlayer player, HumanoidArm arm,
                                                   ItemStack stack, float partialTick, float equipProcess,
                                                   float swingProcess) {
                if (player == null || !player.isUsingItem()) {
                    return false;
                }
                return this.goety.applyForgeHandTransform(poseStack, player, arm, stack,
                        partialTick, equipProcess, swingProcess);
            }
        });
    }

    // ------------------------------------------------------------------
    // GeckoLib
    // ------------------------------------------------------------------

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(this, "main", 0,
                state -> state.setAndContinue(RawAnimation.begin().thenLoop(ANIMATION_IDLE))));
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return this.cache;
    }
}
