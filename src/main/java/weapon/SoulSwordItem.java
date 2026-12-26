package weapon;

import com.enchantmentSkill.health.ShadowHealthChannel;
import com.google.common.collect.HashMultimap;
import com.google.common.collect.Multimap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.common.ForgeMod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import weapon.client.SoulSwordClientExtensions;

import java.util.function.Consumer;

import static weapon.WeaponRegistries.RESISTANCE_BLOCKADE;
import java.util.UUID;

public class SoulSwordItem extends SwordItem {

    private static final Logger LOGGER = LoggerFactory.getLogger("SoulSword");

    private static final Tier SOUL_TIER = new Tier() {
        @Override
        public int getUses() {
            return -1;
        }

        @Override
        public float getSpeed() {
            return 10.0f;
        }

        @Override
        public float getAttackDamageBonus() {
            return 2.718281828e33f;
        }

        @Override
        public int getLevel() {
            return 4;
        }

        @Override
        public int getEnchantmentValue() {
            return 15;
        }

        @Override
        public Ingredient getRepairIngredient() {
            return Ingredient.of(Items.NETHER_STAR);
        }
    };

    public SoulSwordItem() {
        super(SOUL_TIER, 0, -2.2f, new Properties().fireResistant().durability(-1));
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
    public boolean isEnchantable(ItemStack stack) {
        return true;
    }

    @Override
    public int getEnchantmentValue() {
        return 15;
    }

    @Override
    public void onCraftedBy(ItemStack stack, Level level, Player player) {
        stack.getOrCreateTag().putBoolean("Unbreakable", true);
        IronSpellsCompat.prepareSword(stack);
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slotId, boolean isSelected) {
        super.inventoryTick(stack, level, entity, slotId, isSelected);
        if (!level.isClientSide) {
            stack.getOrCreateTag().putBoolean("Unbreakable", true);
            IronSpellsCompat.prepareSword(stack);
        }
    }

    @Override
    public boolean onEntityItemUpdate(ItemStack stack, ItemEntity entity) {
        if (!entity.isInvulnerable()) {
            entity.setInvulnerable(true);
        }
        return false;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.CUSTOM;
    }

    @Override
    public void initializeClient(Consumer<IClientItemExtensions> consumer) {
        consumer.accept(SoulSwordClientExtensions.INSTANCE);
    }

    @Override
    public int getUseDuration(ItemStack stack) {
        return 72000;
    }

    private static final int CLICK_THRESHOLD_TICKS = 5;

    /**
     * 无垠长魂之剑每刀的灵魂直写数值（= 它的虚空面板）。
     *
     * <p>它是这条线的终点武器，砍 Boss 就是一刀的量；启魂之剑是胚剑，
     * 在 {@link SoulSwordNidusItem#perHitDirectWrite} 里把这一刀改成 6 点。
     */
    public static final float SOUL_PANEL_DAMAGE = 2.718281828e24F;

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack itemstack = player.getItemInHand(hand);
        player.startUsingItem(hand);
        return InteractionResultHolder.sidedSuccess(itemstack, level.isClientSide());
    }

    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int timeLeft) {
        if (!(entity instanceof Player player)) return;
        if (level.isClientSide()) return;

        int ticksUsed = getUseDuration(stack) - timeLeft;
        if (ticksUsed < CLICK_THRESHOLD_TICKS) {
            if (player.getCooldowns().isOnCooldown(this)) return;
            fireAOE(level, player);
            player.getCooldowns().addCooldown(this, 5);
        }
    }

    /** AOE 半径（格）。倪都斯之剑沿用同一套 AOE，但不改数值。 */
    protected double aoeRadius() {
        return 100.0D;
    }

    /** AOE 单次伤害。 */
    protected float aoeDamage() {
        return 100.0f;
    }

    /**
     * 是否走「Boss 直写通道」：影子血清零、血量上限削减、
     * 治疗压制全部开启。倪都斯之剑把它关掉，退化成一件普通的高数值武器。
     */
    protected boolean soulWriteBossChannel() {
        return true;
    }

    /** 每刀附加的灵魂伤害（绕过常规护甲的直写）；与这把剑的虚空面板同量级。 */
    protected float perHitDirectWrite(LivingEntity target) {
        return SOUL_PANEL_DAMAGE;
    }

    protected void fireAOE(Level level, Player player) {
        DamageSource voidSource = new DamageSource(
                level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                        .getHolderOrThrow(SOUL_SWORD_DAMAGE), player);
        AABB box = player.getBoundingBox().inflate(this.aoeRadius());
        for (Entity e : level.getEntities(player, box)) {
            if (!(e instanceof LivingEntity target)) continue;
            if (e instanceof Player) continue;
            if (isPlayerServant(e)) continue;
            if (e instanceof TamableAnimal tamed && tamed.isTame()) continue;
            // 抗性压制：右键AOE命中即施加 8 秒（160 tick），清除已有抗性提升
            // 倪都斯之剑不做压制（它没有 Boss 级特权）
            if (!(this instanceof SoulSwordNidusItem)) {
                target.removeEffect(MobEffects.DAMAGE_RESISTANCE);
                target.addEffect(new MobEffectInstance(RESISTANCE_BLOCKADE.get(), 160, 0));
            }

            float before = target.getHealth();
            float amount = this.aoeDamage();
            boolean applied = SoulSwordEventHandler.tryDirectWriteDamage(target, player, amount);
            if (!applied) target.hurt(voidSource, amount);
            if (this.soulWriteBossChannel()) {
                applied |= BehaviorUpgradeChain.pursueIfClamped(target, player, amount, before);
            }
            if (!applied) continue;
            SoulSwordEventHandler.markSoulSwordHealSuppression(target);
        }
        level.playSound(null, player.blockPosition(),
                WeaponSounds.SWING_SWORD.get(), SoundSource.PLAYERS, 1.0f, 1.0f);
    }

    /** 玩家仆从排除（Goety Owned 属豁免项：友伤排除，不是点名对抗）。 */
    public static boolean isPlayerServant(Entity entity) {
        try {
            Class<?> ownedClass = Class.forName("com.Polarice3.Goety.common.entities.neutral.Owned");
            if (!ownedClass.isInstance(entity)) return false;
            Object owner = ownedClass.getMethod("getTrueOwner").invoke(entity);
            return owner instanceof Player;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public boolean canPerformAction(ItemStack stack, net.minecraftforge.common.ToolAction toolAction) {
        return net.minecraftforge.common.ToolActions.DEFAULT_SWORD_ACTIONS.contains(toolAction);
    }

    private static final ResourceKey<DamageType> SOUL_SWORD_DAMAGE =
            ResourceKey.create(Registries.DAMAGE_TYPE,
                    ResourceLocation.fromNamespaceAndPath("malice_enhanced", "soul_sword"));

    @Override
    public boolean onLeftClickEntity(ItemStack stack, Player player, Entity entity) {
        if (player.level().isClientSide()) return false;

        String typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
        LOGGER.info("[SoulSword] onLeftClickEntity target=" + typeKey);

        LivingEntity target = resolveVictim(entity);
        if (target == null) return false;

        // 抗性压制：左键平A命中即施加 8 秒（160 tick），清除已有抗性提升
        // 放在此处而非 onSoulSwordAttack，是因为 外部 Mod 等高优先级实体走
        // tryDirectWriteDamage 后 return true 吞掉原版 hurt()，LivingDamageEvent 不触发
        if (!(this instanceof SoulSwordNidusItem)) {
            target.removeEffect(MobEffects.DAMAGE_RESISTANCE);
            target.addEffect(new MobEffectInstance(RESISTANCE_BLOCKADE.get(), 160, 0));
        }

        // 影子血目标（真血不在 DATA_HEALTH，或被内部窗口接管）：常规直写会被
        // 自己的存储覆盖回去，"掉一点后锁血"。先按实测定位真正驱动 getHealth
        // 的存储并清零，再补一次正常 hurt() 让目标走自己的死亡序列。
        // capability 血不走「清零 + 补 hurt」的一次性击杀：真血在那张数据里，
        // 清零 DATA_HEALTH 只会留下一个 0 血不死的镜像。交给 tryDirectWriteDamage 的
        // 通用 capability 通道按量扣除，让目标自己的死亡序列接手。
        if (this.soulWriteBossChannel() && !com.enchantmentSkill.health.CapabilityHealthStore.hasStore(target)
                && ShadowHealthChannel.requiresShadowWrite(target) && ShadowHealthChannel.zero(target)) {
            finishShadowKill(target, player);
            playAttack(player);
            return true;
        }

        // 灵魂直写：数值由武器自己定（无垠长魂之剑 = 最大生命 2% + 20，启魂之剑 = 6）。
        // 只写这么多 —— 它不是「必杀」，也不替原版面板伤害补刀。
        float healthBefore = target.getHealth();
        float soulDamage = perHitDirectWrite(target);
        boolean soulApplied = SoulSwordEventHandler.tryDirectWriteDamage(target, player,
                soulDamage, this.soulWriteBossChannel());
        if (this.soulWriteBossChannel()) {
            soulApplied |= BehaviorUpgradeChain.pursueIfClamped(target, player, soulDamage, healthBefore);
        }
        if (!(this instanceof SoulSwordNidusItem) && soulApplied) {
            SoulSwordEventHandler.markSoulSwordHealSuppression(target);
        }

        if (soulApplied) {
            playAttack(player);
            // 特殊 EntityData 的目标会吞掉原版伤害（其 actuallyHurt 覆盖版），必须在此拦下；
            // 其余目标返回 false，让原版 {@code Player.attack} 照常用面板伤害打这一刀。
            // 面板伤害走正常 hurt()，该吃护甲/无敌帧/上限就吃 —— 那是目标自己的防御。
            return SoulSwordEventHandler.isSpecialHealthEntity(target);
        }

        return false;
    }

    private void directDie(LivingEntity victim, Player player, DamageSource source) {
        if (victim.isRemoved() || !victim.isDeadOrDying()) {
            return;
        }
        victim.dead = true;
        victim.getCombatTracker().recheckStatus();
        if (victim.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            if (player != null) {
                player.killedEntity(serverLevel, victim);
            }
            victim.gameEvent(net.minecraft.world.level.gameevent.GameEvent.ENTITY_DIE);
            victim.dropAllDeathLoot(source);
            victim.level().broadcastEntityEvent(victim, (byte) 3);
        }
        victim.setPose(net.minecraft.world.entity.Pose.DYING);
    }

    /**
     * 完成影子血目标的击杀：存储已被清零，这里补齐击杀归属并驱动其死亡序列。
     *
     * <p>不直接改死亡标志，而是走 {@link LivingEntity#die} 让目标自己的收尾逻辑
     * （掉落、成就、演出）正常运行；只有它明确拒绝时才强制移除。
     */
    private void finishShadowKill(LivingEntity victim, Player player) {
        if (victim.level().isClientSide() || victim.isRemoved()) {
            return;
        }
        LOGGER.info("[SoulSword] shadow-health one-shot kill");

        DamageSource source = player.damageSources().playerAttack(player);
        victim.setNoActionTime(0);
        victim.walkAnimation.setSpeed(1.5F);
        victim.lastHurt = Float.MAX_VALUE;
        victim.lastHurtByPlayerTime = 100;
        victim.lastDamageSource = source;
        victim.lastDamageStamp = victim.level().getGameTime();
        victim.setLastHurtByPlayer(player);
        victim.getCombatTracker().recordDamage(source, Float.MAX_VALUE);
        victim.invulnerableTime = 0;
        victim.hurtTime = 0;

        if (!victim.isDeadOrDying()) {
            victim.setHealth(0.0F);
        }
        victim.die(source);

        // 死亡事件若被其他 mod 取消，强制走直接死亡
        if (!victim.isRemoved() && !victim.dead && victim.isDeadOrDying()) {
            directDie(victim, player, source);
        }

        // 收尾演出兜底：部分 Boss 的 die() 要求死亡计时已启动才放行，而
        // 一次性击杀是从"计时为 0"直接跳到 0 血，命中该门槛后整段 die 被吞，
        // 表现为"0 血但停在原地"。这里把计时与 dead 标回正常起点，让
        // tickDeath 接手后续演出（尾杀、死亡动画、掉落）。
        SoulSwordEventHandler.ensureDeathSequenceStarts(victim, player);
    }

    private LivingEntity resolveVictim(Entity entity) {
        return SoulHit.resolveTarget(entity) instanceof LivingEntity living ? living : null;
    }

    private static void playAttack(Player player) {
        player.swing(InteractionHand.MAIN_HAND);
        player.level().playSound(null, player.blockPosition(),
                net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_STRONG,
                SoundSource.PLAYERS, 1.0f, 1.0f);
    }

    @Override
    public Component getName(ItemStack stack) {
        String text = Component.translatable(this.getDescriptionId(stack)).getString();
        int[] colors = this.gradientColors();
        long tick = this.animatedName() ? System.currentTimeMillis() / 100 : 0L;
        return makeGradient(text, colors[0], colors[1], colors[2], tick);
    }

    /** 名字渐变的三个色标；倪都斯之剑换成金色系。 */
    protected int[] gradientColors() {
        return new int[]{0x06FFFA, 0x0412FC, 0x7359EB};
    }

    /** 名字渐变是否随时间流动。倪都斯之剑为静态渐变。 */
    protected boolean animatedName() {
        return true;
    }

    /** 实体触及加成（格）。倪都斯之剑为 1.0。 */
    protected double reachBonus() {
        return 3.0D;
    }

    private static Component makeGradient(String text, int c1, int c2, int c3, long tick) {
        MutableComponent result = Component.literal("");
        int n = Math.max(text.length(), 1);
        for (int i = 0; i < text.length(); i++) {
            float t = ((tick + i * (20 / n)) % 20) / 20.0f;
            int color = lerp3Color(c1, c2, c3, t);
            result.append(Component.literal(String.valueOf(text.charAt(i)))
                    .withStyle(Style.EMPTY.withColor(TextColor.fromRgb(color))));
        }
        return result;
    }

    private static int lerp3Color(int c1, int c2, int c3, float t) {
        if (t < 1.0f / 3.0f) {
            return lerpColor(c1, c2, t * 3.0f);
        } else if (t < 2.0f / 3.0f) {
            return lerpColor(c2, c3, (t - 1.0f / 3.0f) * 3.0f);
        } else {
            return lerpColor(c3, c1, (t - 2.0f / 3.0f) * 3.0f);
        }
    }

    private static int lerpColor(int from, int to, float t) {
        int fr = (from >> 16) & 0xFF, fg = (from >> 8) & 0xFF, fb = from & 0xFF;
        int tr = (to >> 16) & 0xFF, tg = (to >> 8) & 0xFF, tb = to & 0xFF;
        int r = (int) (fr + (tr - fr) * t);
        int g = (int) (fg + (tg - fg) * t);
        int b = (int) (fb + (tb - fb) * t);
        return (r << 16) | (g << 8) | b;
    }

    @Override
    public Multimap<Attribute, AttributeModifier> getDefaultAttributeModifiers(EquipmentSlot slot) {
        Multimap<Attribute, AttributeModifier> modifiers = HashMultimap.create(super.getDefaultAttributeModifiers(slot));
        if (slot == EquipmentSlot.MAINHAND) {
            modifiers.put(ForgeMod.ENTITY_REACH.get(),
                    new AttributeModifier(UUID.fromString("a1b2c3d4-e5f6-7890-abcd-ef1234567890"),
                            "SoulSword reach bonus", this.reachBonus(), AttributeModifier.Operation.ADDITION));
            IronSpellsCompat.addSwordAttributes(modifiers, this instanceof SoulSwordNidusItem);
        }
        return modifiers;
    }
}