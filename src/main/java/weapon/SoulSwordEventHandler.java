package weapon;

import com.enchantmentSkill.compat.HealthStorageTraits;

import com.enchantmentSkill.mixin.LivingEntityAccessor;
import com.enchantmentSkill.health.HealthDeltaBridge;
import com.enchantmentSkill.health.ShadowHealthChannel;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingHealEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraft.tags.DamageTypeTags;
import net.minecraftforge.event.entity.living.MobEffectEvent;
import net.minecraftforge.event.entity.living.ShieldBlockEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import weapon.net.NetworkHandler;
import weapon.net.S2CSoulSwordTotemPack;
import weapon.starcrystal.StarCoronaCrystalEvents;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Mod.EventBusSubscriber(bus = Mod.EventBusSubscriber.Bus.FORGE)
public class SoulSwordEventHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger("SoulSword");

    private static final ThreadLocal<Boolean> REFLECTING = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<Boolean> VOID_DAMAGING = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<Boolean> SOUL_DAMAGING = ThreadLocal.withInitial(() -> false);
    /** 音波反馈守卫：soulHitFeedback 附加的 1 点音波 hurt 不再触发无垠长魂之剑近战链 */
    private static final ThreadLocal<Boolean> SONIC_FEEDBACK = ThreadLocal.withInitial(() -> false);

    /**
     * 供其它伤害事件处理器过滤本模组自己发出的反馈/直写伤害（音波 1 点红闪、
     * 直写通道的附属 hurt）。这些事件不是一次新的攻击，不能再次进入破限等逻辑。
     */
    public static boolean isInternalDamageFeedback() {
        return Boolean.TRUE.equals(SOUL_DAMAGING.get()) || Boolean.TRUE.equals(SONIC_FEEDBACK.get());
    }
    private static final Map<UUID, int[]> ARMOR_SNAPSHOT = new HashMap<>();

    /** 已被判定为 OP 级 Boss 的实体：一旦达标永久记住，避免被无垠长魂之剑的 -10 最大生命削到阈值以下后灵魂伤害断档 */
    private static final Set<UUID> OP_BOSS_QUALIFIED = new HashSet<>();

    /** 灵魂伤害：无视所有 OP 级抗性/限伤标签的专属伤害类型 */
    private static final ResourceKey<DamageType> SOUL_DAMAGE =
            ResourceKey.create(Registries.DAMAGE_TYPE,
                    ResourceLocation.fromNamespaceAndPath("malice_enhanced", "damage_soul"));

    /** OP 级 Boss 判定阈值（最大生命 >= 300） */
    private static final float OP_BOSS_MIN_MAX_HEALTH = 300.0F;
    /** 每刀附加对方最大生命 2% 的灵魂伤害 */
    private static final float SOUL_DAMAGE_PERCENT = 0.02F;
    /** 普通攻击附带的治疗压制系数（0.5 = 治疗 -50%） */
    private static final float SOUL_HEAL_SUPPRESSION_FACTOR = 0.5F;
    /** 倪都斯之剑：负面效果持续时间减半的触发阈值（低于该值时不动） */
    private static final int MIN_DEBUFF_FOR_HALVING = 20;
    /** 倪都斯之剑：减半后的最短持续时间 */
    private static final int MIN_HALVED_DEBUFF = 10;
    /** 伤害适应：格挡期间同一伤害类型反复命中时，在 99% 减伤基础上额外减免，每次叠加 20% */
    private static final float ADAPTATION_STEP = 0.2F;
    /** 伤害适应上限：最高额外减免 80% */
    private static final float MAX_ADAPTATION = 0.8F;
    /** 伤害适应窗口：20 秒（400 tick），超过未再命中则恢复普通格挡减伤流程 */
    private static final long ADAPTATION_WINDOW_TICKS = 400L;
    /** 直写改血回滚时允许的误差 */
    private static final float RESTORE_EPSILON = 0.001F;

    /**
     * 泛用隐藏真血探针缓存：目标类名 → 其真正的血量 DataItem（独立字段型真血，
     * 如独立的战斗血量）。NOT_HIDDEN 表示该目标就用原版 DATA_HEALTH、无隐藏血存储。
     * EntityDataAccessor 是静态字段，探针结果可跨同类实例复用，故按类缓存、只探一次。
     */
    private static final Map<String, HiddenHealthRef> HIDDEN_HEALTH_CACHE = new HashMap<>();
    private static final HiddenHealthRef NOT_HIDDEN = new HiddenHealthRef(null, true);
    /** 探针缓存条目上限：仅按实体类去重，理论很小；超限整体清空当作廉价失效，防止病态增长 */
    private static final int HIDDEN_HEALTH_CACHE_CAP = 256;

    /** 探针锁定的隐藏真血存储引用（血量所在 DataItem 的 accessor + 是否 Float） */
    private static final class HiddenHealthRef {
        final EntityDataAccessor<?> accessor;
        final boolean isFloat;
        HiddenHealthRef(EntityDataAccessor<?> accessor, boolean isFloat) {
            this.accessor = accessor;
            this.isFloat = isFloat;
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingHurtSnapshot(LivingHurtEvent event) {
        if (event.getEntity() instanceof Player player
                && player.isUsingItem()
                && player.getUseItem().getItem() instanceof SoulSwordItem) {
            int[] damages = new int[4];
            var armorInv = player.getInventory().armor;
            for (int i = 0; i < 4; i++) {
                damages[i] = armorInv.get(i).getDamageValue();
            }
            ARMOR_SNAPSHOT.put(player.getUUID(), damages);
        }
    }

    @SubscribeEvent
    public static void onLivingDamage(LivingDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            // 自定义受击无敌帧（soulHurtDefend）：窗口内所有伤害事件直接归零
            if (isSoulHurtDefendActive(player)) {
                event.setAmount(0.0F);
            }
            // 只有正常伤害事件结算的伤害会被"直写回滚"视为已解释；格挡时累计
            if (isBlockingSoulSword(player)) {
                EXPLAINED_DAMAGE.merge(player.getUUID(), event.getAmount(), Float::sum);
            }
            int[] damages = ARMOR_SNAPSHOT.remove(player.getUUID());
            if (damages != null) {
                var armorInv = player.getInventory().armor;
                for (int i = 0; i < 4; i++) {
                    ItemStack armor = armorInv.get(i);
                    if (!armor.isEmpty()) {
                        armor.setDamageValue(damages[i]);
                    }
                }
            }
        }
    }

    /**
     * 伤害适应优先在攻击事件计数，伤害事件仅补记跳过攻击事件的调用。
     * 在这里按"伤害类型"独立累计命中次数（仅格挡无垠长魂之剑时生效）。
     * 首次命中计数为 1，之后每次 +1，配合 onLivingHurt 里的 20%/40%/…/80% 额外减免。
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingAttack(LivingAttackEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (player.level().isClientSide()) return;
        // 自定义受击无敌帧：窗口内直接取消攻击事件（伤害不进入结算）
        if (isSoulHurtDefendActive(player)) {
            event.setCanceled(true);
            return;
        }
        if (!isBlockingSoulSword(player)) return;
        recordAdaptationHit(player, event.getSource());
        COUNTED_AT_ATTACK.put(player.getUUID(), new AttackStamp(event.getSource(), player.level().getGameTime()));
    }

    /**
     * 部分攻击在命中后还会走负治疗直扣血量，
     * 该路径绕过所有伤害事件，格挡时直接拦截负治疗。
     */
    @SubscribeEvent
    public static void onLivingHeal(LivingHealEvent event) {
        if (event.getAmount() >= 0.0F) return;
        if (event.getEntity() instanceof Player player) {
            // 格挡期间或自定义受击无敌帧（soulHurtDefend）窗口内，禁止负治疗直扣血
            if (isBlockingSoulSword(player) || isSoulHurtDefendActive(player)) {
                event.setAmount(0.0F);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (!hasTrueSoulSword(player)) return;

        if (TOTEM_COOLDOWNS.getOrDefault(player.getUUID(), 0) > 0) return;

        event.setCanceled(true);
        player.setHealth(1.0F);
        player.removeAllEffects();
        player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 3000, 3));
        player.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 6000, 4));

        TOTEM_COOLDOWNS.put(player.getUUID(), 1200);
        SOUL_HURT_DEFEND.put(player.getUUID(), 600);
        player.invulnerableTime = 40;

        NetworkHandler.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new S2CSoulSwordTotemPack(new ItemStack(WeaponItems.SOUL_SWORD.get()), player.getId(), 600));
    }

    /**
     * 实体离开世界时的静态表清理，防止按 UUID 累加的静态 Map/Set 慢性泄漏。
     *  - 客户端：只清 CLIENT_SOUL_HURT_DEFEND（粒子特效计时）。
     *  - 服务端玩家离场（登出/换维）：清掉所有以玩家 UUID 为 key 的格挡/复活状态。
     *  - OP 级缓存是可重算的布尔值，任何离开都丢弃。
     *  - MAX_HP_REDUCTIONS 与实体身上的 permanent 属性修饰符绑定，区块卸载(UNLOADED)
     *    后实体会原样回来、需要保留累计值，故只在真正消失(KILLED/DISCARDED)时丢弃，
     *    否则重载后下一刀会把已堆叠的最大生命削减重置。无垠长魂之剑的独立表同步清理。
     */
    @SubscribeEvent
    public static void onEntityLeaveCleanup(EntityLeaveLevelEvent event) {
        Entity entity = event.getEntity();
        UUID id = entity.getUUID();
        if (event.getLevel().isClientSide()) {
            CLIENT_SOUL_HURT_DEFEND.remove(id);
            return;
        }
        BehaviorUpgradeChain.forget(id);
        if (entity instanceof Player) {
            SOUL_HURT_DEFEND.remove(id);
            TOTEM_COOLDOWNS.remove(id);
            ADAPTATION.remove(id);
            COUNTED_AT_ATTACK.remove(id);
            BLOCK_HEALTH_SNAPSHOT.remove(id);
            EXPLAINED_DAMAGE.remove(id);
            ARMOR_SNAPSHOT.remove(id);
        }
        OP_BOSS_QUALIFIED.remove(id);
        LimitBreakPursuit.forget(id);
        Entity.RemovalReason reason = entity.getRemovalReason();
        if (reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED) {
            MAX_HP_REDUCTIONS.remove(id);
            SoulBowArrow.clearMaxHpReduction(id);
        }
    }

    @SubscribeEvent
    public static void onShieldBlock(ShieldBlockEvent event) {
        if (event.getEntity() instanceof Player player
                && player.isUsingItem()
                && player.getUseItem().getItem() instanceof SoulSwordItem) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onLivingHurt(LivingHurtEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        // 自定义受击无敌帧：兜底归零（部分伤害路径不触发 LivingAttackEvent）
        if (isSoulHurtDefendActive(player)) {
            event.setAmount(0.0F);
            return;
        }
        if (!hasSoulSword(player)) return;

        // 倪都斯之剑格挡：投射物完全免伤，近战伤害减半（没有 99% 减伤与反弹）
        if (isBlockingNidusSword(player)) {
            if (event.getSource().is(DamageTypeTags.IS_PROJECTILE)) {
                event.setAmount(0.0F);
            } else {
                event.setAmount(event.getAmount() * 0.5F);
            }
            player.level().playSound(null, player.blockPosition(),
                    WeaponSounds.SWORD_PARRY.get(), SoundSource.PLAYERS, 0.8f, 1.0f);
            return;
        }

        if (isBlockingSoulSword(player)) {
            float originalDamage = event.getAmount();
            // 旧兼容选项只补记跳过 LivingAttackEvent 的伤害，所有来源使用同一规则。
            if (!player.level().isClientSide() && !wasCountedAtAttack(player, event.getSource())) {
                recordAdaptationHit(player, event.getSource());
            }
            // 伤害适应：同一伤害类型第二次命中起，在 99% 基础上再减 20%/40%/…/80%
            float adaptationReduction = getAdaptationReduction(player, event.getSource());
            event.setAmount(originalDamage * 0.01f * (1.0f - adaptationReduction));
            player.level().playSound(null, player.blockPosition(),
                    WeaponSounds.SWORD_PARRY.get(), SoundSource.PLAYERS, 0.8f, 1.0f);

            if (!REFLECTING.get()) {
                DamageSource source = event.getSource();
                Entity attacker = source.getEntity();
                // 不对无主 Boss 反弹：其伤害来源就是自身，反打会形成反馈，
                // 甚至触发"无来源虚空伤害→清除自身"的判定
                if (attacker != null && !feedsBackOnReflect(attacker)) {
                    REFLECTING.set(true);
                    try {
                        attacker.hurt(source, originalDamage * 0.5f);
                    } finally {
                        REFLECTING.set(false);
                    }
                }
            }
        } else if (hasTrueSoulSword(player)) {
            event.setAmount(event.getAmount() * 0.5f);
        }
    }

    @SubscribeEvent
    public static void onMobEffectApplicable(MobEffectEvent.Applicable event) {
        if (event.getEntity() instanceof Player player
                && event.getEffectInstance().getEffect().getCategory() == MobEffectCategory.HARMFUL
                && hasTrueSoulSword(player)) {
            event.setResult(Event.Result.DENY);
        }
        // 抗性压制：目标身上有抗性压制效果时，阻止其获得抗性提升（Resistance）
        if (event.getEffectInstance().getEffect() == MobEffects.DAMAGE_RESISTANCE
                && event.getEntity().hasEffect(WeaponRegistries.RESISTANCE_BLOCKADE.get())) {
            event.setResult(Event.Result.DENY);
        }
    }

    /**
     * 倪都斯之剑：持有者获得的所有负面效果，持续时间减半（最低 10 tick）。
     * 放在 Added 而非 Applicable，因为这里要改的是已生效实例的时长而非取消施加。
     */
    @SubscribeEvent
    public static void onEffectAdded(MobEffectEvent.Added event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (player.level().isClientSide()) return;
        if (!hasNidusSword(player)) return;

        MobEffectInstance instance = event.getEffectInstance();
        if (instance == null) return;
        if (instance.getEffect().getCategory() != MobEffectCategory.HARMFUL) return;

        int duration = instance.getDuration();
        if (duration < MIN_DEBUFF_FOR_HALVING) return;
        setEffectDuration(instance, Math.max(MIN_HALVED_DEBUFF, duration / 2));
    }

    /**
     * MobEffectInstance 没有 setDuration，只能反射。逐个 int 字段试着写，
     * 写完后用 {@code getDuration()} 验证哪一个真的生效并缓存下来。
     */
    public static void setEffectDuration(MobEffectInstance instance, int duration) {
        try {
            Field cached = EFFECT_DURATION_FIELD;
            if (cached != null) {
                cached.setInt(instance, duration);
                if (instance.getDuration() == duration) return;
                EFFECT_DURATION_FIELD = null;
            }
            for (Field field : MobEffectInstance.class.getDeclaredFields()) {
                if (field.getType() != int.class || Modifier.isStatic(field.getModifiers())) continue;
                field.setAccessible(true);
                int old = field.getInt(instance);
                field.setInt(instance, duration);
                if (instance.getDuration() == duration) {
                    EFFECT_DURATION_FIELD = field;
                    return;
                }
                field.setInt(instance, old);
            }
        } catch (Throwable t) {
            LOGGER.warn("[SoulSword] halve effect duration failed: " + t);
        }
    }

    /** 每 tick 检测：目标身上有抗性压制 且 同时有抗性提升时，立即清除抗性提升 */
    @SubscribeEvent
    public static void onLivingTick(LivingEvent.LivingTickEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide()) return;
        probeDeathProgress(entity);
        if (entity.hasEffect(WeaponRegistries.RESISTANCE_BLOCKADE.get())
                && entity.hasEffect(MobEffects.DAMAGE_RESISTANCE)) {
            entity.removeEffect(MobEffects.DAMAGE_RESISTANCE);
        }
    }

    private static final UUID ARMOR_UUID = UUID.fromString("b1c2d3e4-f5a6-7890-bcde-f12345678901");
    private static final UUID TOUGHNESS_UUID = UUID.fromString("c1d2e3f4-a5b6-7890-cdef-123456789012");
    private static final UUID SPEED_UUID = UUID.fromString("d1e2f3a4-b5c6-7890-defa-123456789013");
    private static final UUID MAX_HP_REDUCTION_UUID = UUID.fromString("e1f2a3b4-c5d6-7890-efab-123456789014");
    private static final UUID KB_RESIST_UUID = UUID.fromString("f1a2b3c4-d5e6-7890-fabc-123456789015");

    private static final ResourceKey<DamageType> SOUL_SWORD_DAMAGE =
            ResourceKey.create(Registries.DAMAGE_TYPE,
                    ResourceLocation.fromNamespaceAndPath("malice_enhanced", "soul_sword"));
    /** 测试假人保留原有排除。 */

    private static final Map<UUID, Float> MAX_HP_REDUCTIONS = new HashMap<>();
    /** 自定义受击无敌帧（soulHurtDefend）：复活后 30 秒窗口，事件层取消伤害 + 数据层拦扣血写入 */
    private static final Map<UUID, Integer> SOUL_HURT_DEFEND = new HashMap<>();
    /** 客户端侧 soulHurtDefend 剩余 tick，由 S2CSoulSwordTotemPack 同步，用于粒子特效 */
    private static final Map<UUID, Integer> CLIENT_SOUL_HURT_DEFEND = new HashMap<>();
    private static final Map<UUID, Integer> TOTEM_COOLDOWNS = new HashMap<>();
    /** 格挡时的伤害适应状态：玩家UUID → 伤害类型 → 命中次数/最后命中tick */
    /** MobEffectInstance.duration 反射缓存的 Field（倪都斯之剑用） */
    private static volatile Field EFFECT_DURATION_FIELD;
    private static final Map<UUID, Map<String, AdaptationEntry>> ADAPTATION = new HashMap<>();
    /** 格挡时每 tick 记录的血量快照，用于回滚"改底层血量"类直写伤害 */
    private static final Map<UUID, Float> BLOCK_HEALTH_SNAPSHOT = new HashMap<>();
    /** 本 tick 已通过正常伤害事件结算的伤害量（直写回滚时视为"已解释"的伤害） */
    private static final Map<UUID, Float> EXPLAINED_DAMAGE = new HashMap<>();

    /**
     * 构造无垠长魂之剑虚空伤害源。
     * soul_sword 伤害类型带 bypasses_invulnerability（无视无敌帧），且不在魔法伤害标签里，
     * 因此不受魔法类伤害抗性影响。direct 传投射物/黑洞实体、causing 传玩家，
     * 既满足“来源玩家”，又避免被当成近战攻击触发 onSoulSwordAttack。
     */
    public static DamageSource soulSwordVoidSource(Level level, Entity direct, Entity causing) {
        return new DamageSource(level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(SOUL_SWORD_DAMAGE), direct, causing);
    }

    /** 灵魂伤害源（direct/causing 都传玩家本人，避免被当作间接伤害） */
    public static DamageSource soulDamageSource(Level level, Entity direct, Entity causing) {
        return new DamageSource(level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(SOUL_DAMAGE), direct, causing);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void debugLivingAttack(LivingAttackEvent event) {
        DamageSource source = event.getSource();
        if (source == null) return;
        if (!(source.getEntity() instanceof Player p)) return;
        ItemStack main = p.getMainHandItem();
        if (!(main.getItem() instanceof SoulSwordItem)) return;
        if (event.isCanceled()) {
            LOGGER.info("[SoulSword] ATTACK CANCELLED on " + BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()) + " source=" + event.getSource());
        }
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onSoulSwordAttack(LivingDamageEvent event) {
        if (VOID_DAMAGING.get()) return;
        if (SOUL_DAMAGING.get()) return;
        if (SONIC_FEEDBACK.get()) return;
        // 破限补打只是把同一刀的差额再递一次，不是新的一刀：
        // 不能再触发虚空秒杀段、-10 上限、灵魂伤害与抗性压制。
        if (LimitBreakPursuit.isDelivering()) return;
        if (event.getEntity().level().isClientSide()) return;
        DamageSource source = event.getSource();
        // 只处理无垠长魂之剑的近战攻击：直接伤害来源必须是玩家本人。
        // 否则黑洞等法术的每 tick 伤害（间接来源是持剑的玩家）也会触发近战专属效果
        // （永久 -10 最大生命、2.7e24 虚空秒杀），导致持剑时法术伤害被错误放大。
        if (!(source.getDirectEntity() instanceof Player)) return;
        if (!(source.getEntity() instanceof Player player)) return;

        ItemStack mainHand = player.getMainHandItem();
        ItemStack offHand = player.getOffhandItem();
        if (!(mainHand.getItem() instanceof SoulSwordItem)
                && !(offHand.getItem() instanceof SoulSwordItem)) return;

        LivingEntity target = event.getEntity();

        // 倪都斯之剑没有抗性压制特权，命中即走人
        if (mainHand.getItem() instanceof SoulSwordNidusItem) return;

        // 抗性压制：无论攻击强度如何、无论目标死活，只要无垠长魂之剑命中就施加
        // 先清除目标身上已有的抗性提升（不然旧抗性持续时间内目标仍免疫伤害）
        target.removeEffect(MobEffects.DAMAGE_RESISTANCE);
        target.addEffect(new MobEffectInstance(WeaponRegistries.RESISTANCE_BLOCKADE.get(), 160, 0));

        if (player.getAttackStrengthScale(0.5f) < 1.0f) return;

        String typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()).toString();
        LOGGER.info("[SoulSword] onSoulSwordAttack target=" + typeKey + " dead=" + target.isDeadOrDying() + " hp=" + target.getHealth() + "/" + target.getMaxHealth());

        UUID targetId = target.getUUID();

        // 边界修复：必须在 -10 最大生命削减之前判定 OP Boss。
        // 否则 300 血阈值 Boss 第一刀就被削到 290，getMaxHealth() 永远 < 300，
        // 灵魂伤害从第一刀起就静默失效；且打久了（每刀 -10）也会中途掉出阈值。
        boolean opBoss = OP_BOSS_QUALIFIED.contains(targetId) || isOpBoss(target);
        if (opBoss) {
            if (OP_BOSS_QUALIFIED.size() > 2048) {
                OP_BOSS_QUALIFIED.clear();
            }
            OP_BOSS_QUALIFIED.add(targetId);
        }

        // -10 最大生命已移至 tryDirectWriteDamage（所有左键攻击必经之路），
        // 此处不再重复扣，避免 LivingDamageEvent 也触发时双倍扣除。

        if (target.isDeadOrDying()) return;

        // 影子血需要由可回读的存储通道完成扣血。
        if (ShadowHealthChannel.requiresShadowWrite(target)) return;

        DamageSource voidSource = new DamageSource(
                player.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                        .getHolderOrThrow(SOUL_SWORD_DAMAGE), player);
        VOID_DAMAGING.set(true);
        try {
            target.invulnerableTime = 0;
            target.hurt(voidSource, 2.71828e24f);
        } finally {
            VOID_DAMAGING.set(false);
        }

        if (opBoss) {
            // 边界修复：虚空一击可能已经把目标打死，死目标不再结算灵魂伤害
            if (target.isDeadOrDying()) {
                OP_BOSS_QUALIFIED.remove(targetId);
                return;
            }
            // 1) 直接解除 Boss 的特殊无敌帧（自定义字段 + 原版无敌帧）
            clearBossInvulnFrames(target);
            // 2) 普通攻击附带治疗压制 -50%（黑洞的 90% 压制互不冲突）
            SoulHealSuppression.mark(target, SOUL_HEAL_SUPPRESSION_FACTOR);
            // 3) 附加对方最大生命 2% 的灵魂伤害
            float soulAmount = target.getMaxHealth() * SOUL_DAMAGE_PERCENT;
            DamageSource soulSource = soulDamageSource(target.level(), player, player);
            SOUL_DAMAGING.set(true);
            try {
                target.invulnerableTime = 0;
                // 所有实体均走直写改血，绕过 setHealth 及其所有限伤重写
                directWriteHealth(target, soulAmount);
                soulHitFeedback(target, soulSource);
                recordSoulDamageFeedback(target, player, soulAmount);
            } finally {
                SOUL_DAMAGING.set(false);
            }
        }
    }

    /**
     * 直写伤害没有走 hurt()，不会自动记录战斗反馈。
     * 这里手动补齐：
     *  - CombatTracker 最后一条 = 灵魂伤害（1.20.1 死亡播报取最后一条的伤害来源）
     *  - lastHurtByPlayer / lastHurtByMob = 玩家（getKillCredit 击杀归属、进度、击杀经验）
     *  - lastDamageSource / lastDamageStamp / lastHurtByPlayerTime（部分代码路径直接读这些字段）
     */
    private static void recordSoulDamageFeedback(LivingEntity target, Player player, float amount) {
        try {
            DamageSource soulSource = soulDamageSource(target.level(), player, player);
            target.getCombatTracker().recordDamage(soulSource, amount);
            target.setLastHurtByPlayer(player);
            target.setLastHurtByMob(player);
            try {
                Field sourceField = findField(LivingEntity.class, "lastDamageSource", "f_20958_");
                if (sourceField != null) sourceField.set(target, soulSource);
                Field stampField = findField(LivingEntity.class, "lastDamageStamp", "f_20930_");
                if (stampField != null) stampField.setLong(target, target.level().getGameTime());
                // 1.20.1 的 setLastHurtByPlayer 会写成 tickCount，掉落判定要的是倒计时 100
                Field timeField = findField(LivingEntity.class, "lastHurtByPlayerTime", "f_20889_");
                if (timeField != null) timeField.setInt(target, 100);
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            LOGGER.warn("[SoulSword] record soul damage feedback failed: " + t);
        }
    }

    /**
     * 直写扣血：绕过特殊 EntityData 的 setHealth 闸门（外部 ASM 特化），
     * 同时对所有实体通用。
     *
     * 外部凋灵用特殊 EntityData（SynchedEntityData 子类）重写了 set()，
     * 任何 setHealth 都会过 "min(35→14, 0.4×伤害)" 的限伤 + 2 血锁血时停。
     * 这里绕过 set()，直接改 itemsById 里 HEALTH 对应 DataItem 的 value，
     * 并标记 dirty 让服务端下个 tick 同步给客户端。
     *
     * 副作用（都是"无视限伤"的预期结果）：
     *  - 不再吃 35% 闪避 / 5 tick 无敌帧（伤害不经过 hurt()）
     *  - 不再触发 2 血锁血 + 紧急时停
     *  - 不产生伤害事件/死亡播报（纯扣血）
     */
    private static boolean tryDirectSoulDamage(LivingEntity target, float amount) {
        return directWriteHealth(target, amount);
    }

    /**
     * 通用直写扣血：绕过 setHealth（包括被 mod 重写的限伤闸门），
     * 直接修改 SynchedEntityData 里 HEALTH 对应 DataItem 的 value 并标记 dirty，
     * 让服务端下个 tick 同步给客户端。对所有实体通用。
     */
    private static boolean directWriteHealth(LivingEntity target, float amount) {
        return directWriteHealth(target, amount, false);
    }

    /**
     * Undefined Wither attacks get one extra fallback: if DATA_HEALTH writes do
     * not change effective health, apply the generic shadow delta channel before
     * falling back to the target's own hurt() implementation.
     */
    private static boolean directWriteHealth(LivingEntity target, float amount, boolean allowDelta) {
        // 标记「本 mod 灵魂直写」：灵魂护盾闸门据此放行，不把自家伤害当外敌吃掉。
        // 成对 begin/end，异常路径也必须复位，否则会把后续外部伤害误判为自家伤害。
        weapon.armor.SoulArmorEvents.beginSoulWrite();
        try {
            return directWriteHealth0(target, amount, allowDelta);
        } finally {
            weapon.armor.SoulArmorEvents.endSoulWrite();
        }
    }

    private static boolean directWriteHealth0(LivingEntity target, float amount, boolean allowDelta) {
        SynchedEntityData data = target.getEntityData();
        try {
            // External-mod-compatible generic authoritative-store path. This is
            // intentionally before DATA_HEALTH: many bosses expose a mirror
            // there while their real health lives in another accessor.
            //
            // capability 血最先试：真血在模组的 capability 数据里，DATA_HEALTH 只是镜像。
            // 写入走数据管理器（置 dirty + 同步），不动目标的 hurt()/setHealth()。
            if (com.enchantmentSkill.health.CapabilityHealthStore.matches(target)
                    && com.enchantmentSkill.health.CapabilityHealthStore.apply(target, amount)) return true;
            if (writeHiddenHealthByAmount(target, amount)) return true;
            Object dataItem = findHealthDataItem(data);
            if (dataItem == null) return allowDelta && HealthDeltaBridge.applyDamageVerified(target, amount);
            Field valueField = findField(dataItem.getClass(), "value", "f_135391_");
            if (valueField == null) return allowDelta && HealthDeltaBridge.applyDamageVerified(target, amount);
            float oldHealth = (Float) valueField.get(dataItem);
            float healthBefore = target.getHealth();
            if (target instanceof Player player) {
                // This path intentionally bypasses setHealth(), so apply the
                // same raw 20-point cap and direct-write mitigation explicitly.
                if (!StarCoronaCrystalEvents.isSoulHeartHurtInProgress(player)) {
                    amount = StarCoronaCrystalEvents.reduceDirectHealthDamage(player, amount);
                } else {
                    amount = StarCoronaCrystalEvents.capSoulHeartDamageBeforeReduction(player, amount);
                }
            }
            if (target instanceof net.minecraft.world.entity.boss.wither.WitherBoss wither
                    && wither_title.WitherTitleHelper.isUndefinedWither(wither)) {
                amount = wither_title.WitherTitleHelper.capIncomingSoulDamage(wither, amount);
                wither_title.WitherTitleHelper.beginOwnDirectWrite();
                try {
                    wither_title.WitherTitleHelper.applyHiddenDamage(wither, amount);
                    float hidden = wither_title.WitherTitleHelper.getHiddenHp(wither);
                    if (directSetHealth(target, hidden)) return true;
                    wither_title.WitherTitleHelper.restoreDisplayHealth(wither, hidden);
                    return true;
                } finally {
                    wither_title.WitherTitleHelper.endOwnDirectWrite();
                }
            }
            if (directSetHealth(target, oldHealth - amount)) {
                boolean effective = target.getHealth() < healthBefore - 0.5F
                        || (healthBefore > 0.0F && target.getHealth() <= 0.0F);
                if (allowDelta && amount > 0.0F && !effective
                        && HealthDeltaBridge.applyDamageVerified(target, amount)) {
                    return true;
                }
                // 泛用隐藏真血探针（外部 ASM 式逆向直写）：上一步只写进了原版 DATA_HEALTH。
                // 若 getHealth() 没随之下降，说明目标是"真血不在 DATA_HEALTH、每 tick 用它反向
                // 覆盖"的 独立字段型（如独立的战斗血量），DATA_HEALTH
                // 只是它不看的镜像。此时用探针定位"随 getHealth 变化"的真正血量 DataItem 并
                // 直写，绕开目标 hurt 的每击上限/命中免伤/仆从减伤/护甲。
                // 跳过玩家与自带数据容器的特殊实体，避免与其逻辑重复扣血。
                if (amount > 1.0F && !(target instanceof Player)
                        && !isSpecialHealthEntity(target)
                        && target.getHealth() > healthBefore - 0.5F) {
                    // 先试"静态血量表"（真血在模组自己的 static Map 里，DATA_HEALTH 只是镜像）
                    effective = wither_title.StaticHealthStoreProbe.write(target, healthBefore - amount)
                            || writeHiddenHealthIfAny(target, healthBefore - amount);
                }
                return effective;
            }
            return allowDelta && HealthDeltaBridge.applyDamageVerified(target, amount);
        } catch (Throwable t) {
            LOGGER.warn("[SoulSword] direct write health failed: " + t);
            return false;
        }
    }

    /**
     * 探针式隐藏真血直写：定位并写入"随 getHealth 变化"的非原版血量 DataItem，绕开限伤。
     * 命中隐藏存储返回 true；目标用原版 DATA_HEALTH（无隐藏血）返回 false。
     */
    private static boolean writeHiddenHealthIfAny(LivingEntity target, float newHealth) {
        HiddenHealthRef ref = probeHiddenHealthStore(target);
        if (ref == null) return false;
        try {
            SynchedEntityData data = target.getEntityData();
            Object dataItem = findDataItem(data, ref.accessor);
            if (dataItem == null) return false;
            Field valueField = findField(dataItem.getClass(), "value", "f_135391_");
            if (valueField == null) return false;
            Object beforeValue = valueField.get(dataItem);
            double before = beforeValue instanceof Number number ? number.doubleValue() : Double.NaN;
            if (!Double.isFinite(before)) return false;
            float clamped = Math.max(0.0F, newHealth);
            Object box = ref.isFloat ? Float.valueOf(clamped) : Double.valueOf((double) clamped);
            valueField.set(dataItem, box);
            notifyDataItemUpdated(target, dataItem, ref.accessor);
            markSynchedDataDirty(data, dataItem);
            Object afterValue = valueField.get(dataItem);
            double after = afterValue instanceof Number number ? number.doubleValue() : Double.NaN;
            // Validate the authoritative item itself. getHealth() may be
            // clamped by the target and is therefore not a valid success test.
            if (!(before - after >= 0.001D)) {
                HIDDEN_HEALTH_CACHE.remove(target.getClass().getName());
                return false;
            }
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[SoulSword] hidden health direct write failed: " + t);
            HIDDEN_HEALTH_CACHE.remove(target.getClass().getName());
            return false;
        }
    }

    /**
     * 泛用探针：找出目标实体里"随 getHealth() 变化"的隐藏真血 DataItem（非原版 DATA_HEALTH）。
     * 值+行为双验证：先筛出数值等于当前 getHealth 的 Float/Double 项，再用 setHealth 微扰确认
     * 该项会跟着 getHealth 一起变（只有 getHealth 真正读取的存储才满足），最后还原血量。
     * 结果按类缓存。派生血型（如getHealth=NORMAL-AWAY）无任何单项等于 getHealth，探针
     * 扑空 → 返回 null → 上层自动回落 hurt，符合"派生血无法泛用定位"的预期。
     */
    private static HiddenHealthRef probeHiddenHealthStore(LivingEntity target) {
        String key = target.getClass().getName();
        HiddenHealthRef cached = HIDDEN_HEALTH_CACHE.get(key);
        if (cached != null) return cached == NOT_HIDDEN ? null : cached;
        HiddenHealthRef found = null;
        try {
            int vanillaId = vanillaHealthId();
            SynchedEntityData data = target.getEntityData();
            HiddenHealthRef declared = findDeclaredHealthStore(target.getClass(), data, vanillaId);
            if (declared != null) {
                found = declared;
            }
            Field itemsField = findField(SynchedEntityData.class, "itemsById", "f_135345_");
            if (found == null && itemsField != null) {
                Object itemsMap = itemsField.get(data);
                Collection<?> items = (Collection<?>) itemsMap.getClass().getMethod("values").invoke(itemsMap);
                float cur = target.getHealth();
                List<Object> candidates = new ArrayList<>();
                for (Object item : items) {
                    Field vf = findField(item.getClass(), "value", "f_135391_");
                    Field af = findField(item.getClass(), "accessor", "f_135389_");
                    if (vf == null || af == null) continue;
                    EntityDataAccessor<?> acc = (EntityDataAccessor<?>) af.get(item);
                    if (acc == null || acc.getId() == vanillaId) continue;
                    Object v = vf.get(item);
                    if (v instanceof Float fv && Math.abs(fv - cur) < 1.0E-3F) {
                        candidates.add(item);
                    } else if (v instanceof Double dv && Math.abs(dv - (double) cur) < 1.0E-3D) {
                        candidates.add(item);
                    }
                }
                found = confirmHiddenHealthItem(target, candidates, cur);
            }
        } catch (Throwable t) {
            LOGGER.warn("[SoulSword] hidden health probe failed: " + t);
        }
        if (HIDDEN_HEALTH_CACHE.size() >= HIDDEN_HEALTH_CACHE_CAP) {
            HIDDEN_HEALTH_CACHE.clear();
        }
        HIDDEN_HEALTH_CACHE.put(key, found == null ? NOT_HIDDEN : found);
        return found;
    }

    /** External-mod-compatible first pass: use static HEALTH EntityDataAccessor fields. */
    private static HiddenHealthRef findDeclaredHealthStore(Class<?> type,
                                                            SynchedEntityData data,
                                                            int vanillaId) {
        Class<?> current = type;
        while (current != null && LivingEntity.class.isAssignableFrom(current)) {
            for (Field field : current.getDeclaredFields()) {
                String normalized = field.getName().replace("_", "").toUpperCase(Locale.ROOT);
                if (!Modifier.isStatic(field.getModifiers())
                        || !normalized.contains("HEALTH")
                        || normalized.contains("MAXHEALTH")
                        || !EntityDataAccessor.class.isAssignableFrom(field.getType())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(null);
                    if (!(value instanceof EntityDataAccessor<?> accessor)
                            || accessor.getId() == vanillaId) continue;
                    Object item = findDataItem(data, accessor);
                    if (item == null) continue;
                    Field valueField = findField(item.getClass(), "value", "f_135391_");
                    Object itemValue = valueField == null ? null : valueField.get(item);
                    if (itemValue instanceof Float || itemValue instanceof Double) {
                        return new HiddenHealthRef(accessor, itemValue instanceof Float);
                    }
                } catch (Throwable ignored) {
                    // Optional or malformed accessor: continue probing the hierarchy.
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    private static Object findDataItem(SynchedEntityData data, EntityDataAccessor<?> accessor) throws Throwable {
        return findDataItemById(data, accessor.getId());
    }

    private static Object findDataItemById(SynchedEntityData data, int id) throws Throwable {
        Field itemsField = findField(SynchedEntityData.class, "itemsById", "f_135345_");
        if (itemsField == null) return null;
        Object itemsMap = itemsField.get(data);
        if (itemsMap instanceof Map<?, ?> map) return map.get(id);
        return itemsMap.getClass().getMethod("get", int.class).invoke(itemsMap, id);
    }

    private static EntityDataAccessor<?> dataItemAccessor(Object dataItem) {
        if (dataItem == null) return null;
        try {
            Field accessor = findField(dataItem.getClass(), "accessor", "f_135389_");
            Object value = accessor == null ? null : accessor.get(dataItem);
            return value instanceof EntityDataAccessor<?> dataAccessor ? dataAccessor : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Same onSyncedDataUpdated callback the external mod invokes after changing a DataItem. */
    private static void notifyDataItemUpdated(LivingEntity target, Object dataItem,
                                               EntityDataAccessor<?> fallbackAccessor) {
        try {
            EntityDataAccessor<?> accessor = dataItemAccessor(dataItem);
            if (accessor == null) accessor = fallbackAccessor;
            if (accessor == null) return;
            Method callback = findMethod(net.minecraft.world.entity.Entity.class,
                    "onSyncedDataUpdated", "m_7350_");
            if (callback != null) {
                callback.setAccessible(true);
                callback.invoke(target, accessor);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 直接微扰候选 DataItem 确认权威存储。探针不调用 target.setHealth()，
     * 避免再次经过目标自己的单次限伤/冷却；因此同一套泛化逻辑可用于
     * 普通 DATA_HEALTH、独立战斗血量和其它自定义血量实体。
     */
    private static HiddenHealthRef confirmHiddenHealthItem(LivingEntity target, List<Object> candidates, float cur) {
        if (candidates.isEmpty()) return null;
        float max = target.getMaxHealth();
        float testVal = cur >= max - 0.5F ? Math.max(0.5F, cur - 0.5F) : cur + 0.5F;
        SynchedEntityData data = target.getEntityData();
        try {
            for (Object item : candidates) {
                Field vf = findField(item.getClass(), "value", "f_135391_");
                Field af = findField(item.getClass(), "accessor", "f_135389_");
                if (vf == null || af == null) continue;
                Object original = vf.get(item);
                Object probe = original instanceof Float
                        ? Float.valueOf(testVal) : Double.valueOf((double) testVal);
                vf.set(item, probe);
                markSynchedDataDirty(data, item);
                float newCur = target.getHealth();
                vf.set(item, original);
                markSynchedDataDirty(data, item);
                boolean tracks = Math.abs(newCur - testVal) < 1.0E-3F;
                if (tracks) {
                    EntityDataAccessor<?> acc = (EntityDataAccessor<?>) af.get(item);
                    return new HiddenHealthRef(acc, original instanceof Float);
                }
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean writeHiddenHealthByAmount(LivingEntity target, float amount) {
        if (target == null || amount <= 0.0F || !Float.isFinite(amount)) return false;
        HiddenHealthRef ref = probeHiddenHealthStore(target);
        if (ref == null) return false;
        try {
            Object item = findDataItem(target.getEntityData(), ref.accessor);
            Field valueField = item == null ? null : findField(item.getClass(), "value", "f_135391_");
            if (valueField == null) return false;
            Object beforeValue = valueField.get(item);
            if (!(beforeValue instanceof Number number) || !Double.isFinite(number.doubleValue())) return false;
            double next = Math.max(0.0D, number.doubleValue() - amount);
            return writeHiddenHealthIfAny(target, (float) next);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void markSynchedDataDirty(SynchedEntityData data, Object dataItem) throws Throwable {
        Field dirtyItemField = findField(dataItem.getClass(), "dirty", "f_135392_");
        if (dirtyItemField != null) dirtyItemField.setBoolean(dataItem, true);
        Field dirtyField = findField(SynchedEntityData.class, "isDirty", "f_135348_");
        if (dirtyField != null) dirtyField.setBoolean(data, true);
    }

    /** 原版血量 DATA_HEALTH 的 id（探针据此排除原版项）。 */
    private static int vanillaHealthId() throws Throwable {
        Field healthIdField = findField(LivingEntity.class, "DATA_HEALTH_ID", "f_20961_");
        if (healthIdField == null) return -1;
        EntityDataAccessor<Float> acc = (EntityDataAccessor<Float>) healthIdField.get(null);
        return acc.getId();
    }

    /**
     * 强制击杀：直写后剩余生命 <= 20 的实体立刻进入死亡流程（无视无敌/死亡保护/图腾）。
     * 玩家与影子血目标除外（后者血量/死亡走自己的序列，按报告值强杀会表现为被直接清除）。
     * 死亡来源必须记成玩家击杀，否则掉落表的 killed_by_player 不会出战利品。
     */
    public static boolean tryForceKillIfBelowThreshold(LivingEntity target) {
        return tryForceKillIfBelowThreshold(target, null);
    }

    public static boolean tryForceKillIfBelowThreshold(LivingEntity target, LivingEntity attacker) {
        if (target == null || target.isRemoved() || target.dead) return false;
        if (target instanceof Player) return false;
        // A shadow-health target below the threshold is not "below" in its own
        // store; killing it by the reported value clears it without running
        // its death sequence, so leave those to the store-aware path.
        if (ShadowHealthChannel.requiresShadowWrite(target)) return false;
        // capability 血同理：真血在那张数据里，按报告值强杀了会把目标直接清除，
        // 而不是走它自己的死亡演出。让血量归零由它自己的序列接手。
        if (com.enchantmentSkill.health.CapabilityHealthStore.hasStore(target)) return false;
        if (target.getHealth() > 20.0F) return false;

        LivingEntity killer = attacker;
        if (killer == null) {
            Entity credit = target.getKillCredit();
            if (credit instanceof LivingEntity livingCredit) {
                killer = livingCredit;
            }
        }
        if (killer instanceof Player player) {
            recordSoulDamageFeedback(target, player, Math.max(target.getHealth(), 1.0F));
            forceKillEntity(target, target.damageSources().playerAttack(player));
        } else if (killer != null) {
            forceKillEntity(target, soulDamageSource(target.level(), killer, killer));
        } else {
            forceKillEntity(target, target.damageSources().genericKill());
        }
        return true;
    }

    /** 强制击杀实体（绕过所有死亡保护，直接触发死亡流程） */
    private static void forceKillEntity(LivingEntity target, DamageSource source) {
        try {
            target.invulnerableTime = 0;
            clearDeathBlockFields(target);
            directSetHealth(target, 0.0f);
            clearBossHealFields(target);
            boolean alreadyDead = target.dead;
            target.die(source);
            if (!alreadyDead && !target.dead) {
                dropDeathLootDirect(target, source);
                target.dead = true;
            }
        } catch (Throwable ignored) {
            LOGGER.warn("[SoulSword] force kill failed for " + target);
        }
    }

    /** die() 被其它模组取消时，仍按原版掉落表出战利品 */
    private static void dropDeathLootDirect(LivingEntity target, DamageSource source) {
        try {
            java.lang.reflect.Method drop = findMethod(LivingEntity.class, "dropAllDeathLoot", "m_6668_");
            if (drop != null) {
                drop.setAccessible(true);
                drop.invoke(target, source);
            }
        } catch (Throwable t) {
            LOGGER.warn("[SoulSword] dropAllDeathLoot failed: " + t);
        }
    }

    private static java.lang.reflect.Method findMethod(Class<?> clazz, String... names) {
        for (java.lang.reflect.Method m : clazz.getDeclaredMethods()) {
            for (String name : names) {
                if (m.getName().equals(name) && m.getParameterCount() == 1) {
                    return m;
                }
            }
        }
        return null;
    }

    /** 清除BOSS的自然回血相关字段，防止死亡动画期间回血 */
    private static void clearBossHealFields(LivingEntity target) {
        // 常见回血相关字段名
        String[] healBlockNames = {
                "ticksWithoutTarget", "noTargetTicks", "lostTargetTime",
                "healCooldown", "regenCooldown", "naturalHealTimer"
        };
        Class<?> clazz = target.getClass();
        while (clazz != null && clazz != Object.class) {
            for (String name : healBlockNames) {
                try {
                    Field f = clazz.getDeclaredField(name);
                    f.setAccessible(true);
                    Class<?> type = f.getType();
                    if (type == int.class) {
                        // 设置为最大值，使回血条件不满足（ticksWithoutTarget > 0 才回血）
                        f.setInt(target, Integer.MAX_VALUE);
                    }
                } catch (NoSuchFieldException ignored) {
                } catch (Exception e) {
                    LOGGER.warn("[SoulSword] clear heal field {} failed: {}", name, e.getMessage());
                }
            }
            clazz = clazz.getSuperclass();
        }
        // 尝试调用设置目标的方法，使 targetIsNotNull() 返回 true（阻止回血）
        try {
            java.lang.reflect.Method setTarget = target.getClass().getMethod("setTarget", LivingEntity.class);
            // 设置一个虚拟目标（比如自己），使 targetIsNotNull() 返回 true
            setTarget.invoke(target, target);
        } catch (Throwable ignored) {
        }
    }

    /** 反射查找实体中所有可能阻塞死亡的自定义字段，设为允许死亡 */
    private static void clearDeathBlockFields(LivingEntity target) {
        // 常见死亡阻塞字段名（兼容不同 Boss 的自定义命名）
        String[] deathBlockNames = {
                "canDie", "canNotDie", "cannotDie", "isDeathLocked",
                "deathLocked", "preventDeath", "preventDeath",
                "reviving", "isReviving", "reviveLocked"
        };
        Class<?> clazz = target.getClass();
        while (clazz != null && clazz != Object.class) {
            for (String name : deathBlockNames) {
                try {
                    Field f = clazz.getDeclaredField(name);
                    f.setAccessible(true);
                    Class<?> type = f.getType();
                    if (type == boolean.class) {
                        f.setBoolean(target, name.equals("canDie") || name.equals("isDeathLocked")
                                || name.equals("deathLocked") || name.equals("canNotDie")
                                ? !name.contains("Not")  // canDie=true, canNotDie=false
                                : false);                // 其他字段名：reviving=false, preventDeath=false
                    } else if (type == int.class) {
                        f.setInt(target, 0);             // 复活倒计时归零
                    }
                } catch (NoSuchFieldException ignored) {
                } catch (Exception e) {
                    LOGGER.warn("[SoulSword] clear field {} failed: {}", name, e.getMessage());
                }
            }
            // 检查 target 的字段是否可直接可访问
            clazz = clazz.getSuperclass();
        }
    }

    /** 直写设置实体血量（绕过 setHealth 及其所有限伤重写），对所有实体通用 */
    public static boolean directSetHealth(LivingEntity target, float health) {
        SynchedEntityData data = target.getEntityData();
        try {
            Object dataItem = findHealthDataItem(data);
            if (dataItem == null) return false;
            Field valueField = findField(dataItem.getClass(), "value", "f_135391_");
            Field dirtyItemField = findField(dataItem.getClass(), "dirty", "f_135392_");
            if (valueField == null || dirtyItemField == null) return false;
            float before = (Float) valueField.get(dataItem);
            valueField.set(dataItem, Math.max(0.0F, health));
            EntityDataAccessor<?> accessor = dataItemAccessor(dataItem);
            if (accessor != null) notifyDataItemUpdated(target, dataItem, accessor);
            dirtyItemField.setBoolean(dataItem, true);
            // 整个 SynchedEntityData 标记 dirty，确保同步到客户端
            Field dirtyField = findField(SynchedEntityData.class, "isDirty", "f_135348_");
            if (dirtyField == null) return false;
            dirtyField.setBoolean(data, true);
            // 直写绕过了 setHealth：血归零时确保外部接管被解除、死亡计时被推进，
            // 否则依赖 tickDeath 的收尾演出不会启动（表现为"0 血站着不动"）。
            if (health <= 0.0F) ensureDeathSequenceStarts(target, target.getLastHurtByMob());
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[SoulSword] direct set health failed: " + t);
            return false;
        }
    }

    /**
     * 解除外部 coremod 对 {@code getHealth()} 的短路接管。
     *
     * <p>部分 coremod 会把所有 LivingEntity 子类的 {@code getHealth()} 开头改成
     * "若该实体在外部登记表里，则直接返回 登记百分比 × 最大生命"。这类接管会让
     * 血量已经归零的实体对上层表现为"仍按登记表取值"，从而 {@code isAlive()}、
     * {@code isDeadOrDying()}、{@code tickDeath()} 各读到不一致的结果，死亡流程
     * 与收尾演出因此无法启动。
     *
     * <p>这里只按登记表路径反射摘除登记，不认任何实体类型；没有安装该 coremod
     * 时整段静默跳过。摘除只影响"返回值被接管"这一件事，不触碰真实血量。
     */
    private static void releaseHealthShortCircuit(LivingEntity target) {
        if (target == null || target.level().isClientSide) return;
    }

    /**
     * 确保血量归零的目标真正进入死亡流程。
     *
     * <p>直写 {@code DATA_HEALTH} 不经过 {@link LivingEntity#setHealth}，因此原版
     * 在 {@code setHealth} 里做的"血量归零即 die"不会发生。许多 Boss 的收尾
     * （尾杀演出、死亡动画、掉落）挂在 {@code tickDeath} 上，而后者由
     * {@code isDeadOrDying() && shouldTickDeath()} 驱动——只要其中任一环节被
     * 外部接管或读不到真实血量，实体就会停在"0 血但不死"。
     *
     * <p>这里直接推进目标的死亡计时器，让 {@code tickDeath} 具备启动条件；
     * 不调用 {@code die()}，因为部分 Boss 的 {@code die} 覆写要求
     * {@code deathTime > 0} 才放行，在计时器为 0 时调用会被整段吞掉。
     */
    public static void ensureDeathSequenceStarts(LivingEntity target, Entity causing) {
        if (target == null || target.level().isClientSide) return;
        if (target instanceof Player) return;
        try {
            LOGGER.info("[DeathFix] enter {} removed={} dead={} h={} dt={}",
                    target.getClass().getSimpleName(), target.isRemoved(), target.dead,
                    target.getHealth(), target.deathTime);
            if (target.isRemoved()) return;
            float health = target.getHealth();
            if (!Float.isFinite(health) || health > 0.0F) return;

            releaseHealthShortCircuit(target);

            // 摘除登记后复读：若已能正常读到 0，交给引擎自己的 tickDeath。
            float reread = target.getHealth();
            if (Float.isFinite(reread) && reread > 0.0F) return;

            if (causing instanceof Player player) {
                target.setLastHurtByPlayer(player);
            } else if (causing instanceof LivingEntity living) {
                target.setLastHurtByMob(living);
            }
            target.invulnerableTime = 0;
            target.hurtTime = 0;

            // 关键：部分权威伤害执行器会把 dead 直接置真（不走 die 的收尾），
            // 此后引擎不再 tick 该实体，tickDeath 永远不启动，尾杀与死亡演出
            // 全部停在 0 血状态。这里把 dead 拉回来，让 tickDeath 有机会接手；
            // 已真正移除的实体不会走到这里（上面已排除 isRemoved）。
            if (target.dead) {
                ((LivingEntityAccessor) target).shatter$setDead(false);
            }
            if (target.deathTime <= 0) {
                ((LivingEntityAccessor) target).shatter$setDeathTime(1);
            }
            // 部分实现把死亡计时放在同步字段上（getDeathTime/setDeathTime
            // 读写的是自己的同步字段，与原版 deathTime 是两个存储），两边都推一格。
            int syncBefore = readSyncDeathTime(target);
            try {
                Method setDeathTime = target.getClass().getMethod("setDeathTime", int.class);
                setDeathTime.invoke(target, 1);
            } catch (Throwable ignored) {
            }
            // 立即把归零后的血量同步出去，避免客户端血条停在旧值。
            resyncHealth(target, 0.0F);
            LOGGER.info("[DeathFix] {} dead={} fieldDt={} syncDt={}->{} h={} isDOD={} isAlive={}",
                    target.getClass().getSimpleName(), target.dead, target.deathTime,
                    syncBefore, readSyncDeathTime(target),
                    target.getHealth(), target.isDeadOrDying(), target.isAlive());
            DEATH_PROBE.put(target.getUUID(), new int[]{0, 0});
        } catch (Throwable t) {
            LOGGER.warn("[SoulSword] ensure death sequence failed: " + t);
        }
    }

    /** 死亡修复后跟踪若干 tick：确认 tickDeath 是否真的在推进。 */
    private static final java.util.Map<java.util.UUID, int[]> DEATH_PROBE = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 由实体 tick 事件调用，跟踪血量已归零的实体在其后若干 tick 的状态。
     *
     * <p>不依赖伤害是从哪条路径写入的：只要某实体血量读到 0 就纳入跟踪，
     * 用来判断 {@code tickDeath} 到底有没有在推进、卡在哪个字段。
     */
    public static void probeDeathProgress(LivingEntity entity) {
        if (entity == null) return;
        try {
            float hp = entity.getHealth();
            boolean zero = Float.isFinite(hp) && hp <= 0.0F;
            int[] state = DEATH_PROBE.get(entity.getUUID());
            if (state == null) {
                if (!zero) return;
                // 只跟踪"名字里有血条/首领迹象"或明显大血量实体，避免刷屏
                if (entity.getMaxHealth() < 200.0F) return;
                state = new int[]{0, 0};
                DEATH_PROBE.put(entity.getUUID(), state);
                LOGGER.info("[DeathProbe] start {} max={} fieldDt={} syncDt={} h={} isDOD={} dead={} removed={}",
                        entity.getClass().getSimpleName(), entity.getMaxHealth(),
                        entity.deathTime, readSyncDeathTime(entity), hp,
                        entity.isDeadOrDying(), entity.dead, entity.isRemoved());
            }
            if (entity.isRemoved() || state[1] > 25) {
                DEATH_PROBE.remove(entity.getUUID());
                return;
            }
            state[1]++;
            LOGGER.info("[DeathProbe] t+{} fieldDt={} syncDt={} removed={} dead={} h={} isDOD={} isAlive={}",
                    state[1], entity.deathTime, readSyncDeathTime(entity),
                    entity.isRemoved(), entity.dead, hp,
                    entity.isDeadOrDying(), entity.isAlive());
        } catch (Throwable t) {
            LOGGER.warn("[DeathProbe] failed: " + t);
        }
    }

    /** 读取 目标自己的死亡计时同步字段；没有该入口时返回 -1。 */
    private static int readSyncDeathTime(LivingEntity target) {
        try {
            Method get = target.getClass().getMethod("getDeathTime");
            Object v = get.invoke(target);
            return v instanceof Integer i ? i : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    /**
     * 强制把当前血量推给客户端。
     *
     * <p>实体被标记 {@code dead} 后不再参与常规 tick，同步数据也不会再刷新，
     * 客户端血条因此停留在最后一次同步的值上。这里手动标记脏位并广播。
     */
    private static void resyncHealth(LivingEntity target, float health) {
        try {
            SynchedEntityData data = target.getEntityData();
            Object dataItem = findHealthDataItem(data);
            if (dataItem == null) return;
            Field valueField = findField(dataItem.getClass(), "value", "f_135391_");
            Field dirtyItemField = findField(dataItem.getClass(), "dirty", "f_135392_");
            if (valueField == null || dirtyItemField == null) return;
            valueField.set(dataItem, Math.max(0.0F, health));
            EntityDataAccessor<?> accessor = dataItemAccessor(dataItem);
            if (accessor != null) notifyDataItemUpdated(target, dataItem, accessor);
            dirtyItemField.setBoolean(dataItem, true);
            Field dirtyField = findField(SynchedEntityData.class, "isDirty", "f_135348_");
            if (dirtyField != null) dirtyField.setBoolean(data, true);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 读取并直写原版 DATA_HEALTH。返回值按底层 DataItem 的前后值判断，
     * 不依赖目标 getHealth() 是否被其它模组延迟同步或临时钳制。
     */
    private static boolean directWriteRawHealth(LivingEntity target, float amount) {
        if (target == null || amount <= 0.0F || !Float.isFinite(amount)) return false;
        try {
            Object dataItem = findHealthDataItem(target.getEntityData());
            if (dataItem == null) return false;
            Field valueField = findField(dataItem.getClass(), "value", "f_135391_");
            if (valueField == null) return false;
            Object value = valueField.get(dataItem);
            if (!(value instanceof Float before) || !Float.isFinite(before) || before <= 0.0F) return false;
            float next = Math.max(0.0F, before - amount);
            if (!directSetHealth(target, next)) return false;
            Object afterValue = valueField.get(dataItem);
            return afterValue instanceof Float after && before - after >= 0.001F;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 定位 SynchedEntityData 中血量对应的 DataItem（直写用，双名兼容） */
    private static Object findHealthDataItem(SynchedEntityData data) throws Throwable {
        // 双名兼容：开发环境是 Mojang 名，生产环境 Minecraft 类成员是 SRG 名（f_xxxxx）
        Field healthIdField = findField(LivingEntity.class, "DATA_HEALTH_ID", "f_20961_");
        if (healthIdField == null) return null;
        EntityDataAccessor<Float> healthAccessor = (EntityDataAccessor<Float>) healthIdField.get(null);
        int healthId = healthAccessor.getId();
        // SynchedEntityData.itemsById（private final Int2ObjectMap）
        Field itemsField = findField(SynchedEntityData.class, "itemsById", "f_135345_");
        if (itemsField == null) return null;
        Object itemsMap = itemsField.get(data);
        Method getById = itemsMap.getClass().getMethod("get", int.class);
        return getById.invoke(itemsMap, healthId);
    }

    /** 判断目标是否使用了特殊 EntityData（外部 Mod 重写 set 的限伤闸门）。 */
    public static boolean isSpecialHealthEntity(LivingEntity target) {
        return HealthStorageTraits.customDataWriter(target);
    }

    /**
     * 对所有实体直写扣血：绕过 setHealth 及其所有限伤重写，无视 INVULNERABLE 等自定义效果。
     * 附带清特殊无敌帧 + 击杀反馈 + 永久-10最大生命（所有实体都有，不依赖 LivingDamageEvent）。
     */
    public static boolean tryDirectWriteDamage(LivingEntity target, Entity causing, float amount) {
        return tryDirectWriteDamage(target, causing, amount, true);
    }

    /**
     * @param withBossChannel 是否启用 Boss 级特权（OP Boss 登记 / 血量上限削减）。
     *                        倪都斯之剑传 {@code false}，退化成纯灵魂伤害。
     */
    public static boolean tryDirectWriteDamage(LivingEntity target, Entity causing, float amount,
                                               boolean withBossChannel) {
        // 非有限血量代理（真血 Infinity/NaN、hurt 恒 false）：本体是非 Entity 控制器，
        // 现有有限血量链路全被守卫拒。先试泛化「代理→控制器」消亡通道，不认任何类名。
        if (!Float.isFinite(target.getHealth())
                && com.enchantmentSkill.health.ProxyControllerProbe.tryBanish(target, causing)) {
            return true;
        }
        // capability 血：真血在模组的 capability 数据里，DATA_HEALTH 只是镜像。
        // 通用探针按结构定位并直接写那张存储（等价于架空目标的 hurt()/setHealth()），
        // 不认任何类名。
        if (com.enchantmentSkill.health.CapabilityHealthStore.matches(target)) {
            boolean applied = com.enchantmentSkill.health.CapabilityHealthStore.apply(target, amount);
            if (applied) {
                markSpecialHurtFeedback(target, amount);
                visualHitFeedback(target, soulDamageSource(target.level(), causing, causing));
                if (causing instanceof Player player) recordSoulDamageFeedback(target, player, amount);
                return true;
            }
            // 写不进去（这张 capability 不驱动血量）：不阻断，继续走原有通道
        }
        // 影子血目标：真血不在 DATA_HEALTH（或被内部窗口接管），通用直写只会
        // "掉一点后锁血"。交给泛化通道按实测挑选真正驱动 getHealth 的存储。
        // 判据是行为（写入后报告值是否下降），不依赖任何具体 mod 类。
        if (ShadowHealthChannel.requiresShadowWrite(target)) {
            boolean applied = ShadowHealthChannel.apply(target, amount);
            if (applied) ensureDeathSequenceStarts(target, causing);
            return applied;
        }
        // Same opaque-store target reached through the melee/AOE entry: derive the
        // integrity recipe and write directly, bypassing the per-hit cap entirely.
        if (wither_title.OpaqueHealthStore.matches(target)) {
            float opaqueMoved = wither_title.OpaqueHealthStore.apply(target, amount);
            if (opaqueMoved > 0.0F) {
                markSpecialHurtFeedback(target, opaqueMoved);
                soulHitFeedback(target, soulDamageSource(target.level(), causing, causing));
                ensureDeathSequenceStarts(target, causing);
                return true;
            }
        }
        clearBossInvulnFrames(target);
        DamageSource soulSource = soulDamageSource(target.level(), causing, causing);
        
        // OP Boss 判定
        UUID targetId = target.getUUID();
        boolean isTargetOpBoss = withBossChannel && causing instanceof Player
                && (OP_BOSS_QUALIFIED.contains(targetId) || isOpBoss(target));
        if (isTargetOpBoss) {
            if (OP_BOSS_QUALIFIED.size() > 2048) {
                OP_BOSS_QUALIFIED.clear();
            }
            OP_BOSS_QUALIFIED.add(targetId);
        }
        
        if (directWriteHealth(target, amount)) {
            markSpecialHurtFeedback(target, amount);
            soulHitFeedback(target, soulSource);
            // 影子血目标被直写压到 0 时不会自己进入死亡流程（它的报告值由存储
            // 折叠得出），补一次有来源的灵魂伤害触发正常 die 序列，避免"血 0 不死"
            if (target.isAlive() && target.getHealth() <= 0.5F
                    && ShadowHealthChannel.requiresShadowWrite(target)
                    && causing instanceof LivingEntity livingAttacker) {
                soulDamageFallbackHurt(target, livingAttacker, 1.0F);
            }
            // OP Boss 附加虚空伤害+灵魂伤害（与副手无垠长魂之剑逻辑一致）
            if (causing instanceof Player player && !(target instanceof Player) && isTargetOpBoss) {
                // 1) 先造成 2.7e24 虚空伤害（直接秒杀）
                if (!target.isDeadOrDying()) {
                    DamageSource voidSource = new DamageSource(
                            player.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                                    .getHolderOrThrow(SOUL_SWORD_DAMAGE), player);
                    VOID_DAMAGING.set(true);
                    try {
                        target.invulnerableTime = 0;
                        target.hurt(voidSource, 2.71828e24f);
                    } finally {
                        VOID_DAMAGING.set(false);
                    }
                }
                // 2) 如果还没死，附加灵魂伤害（直写血量+强制击杀）
                if (target.isAlive() && !target.isDeadOrDying()) {
                    clearBossInvulnFrames(target);
                    SoulHealSuppression.mark(target, SOUL_HEAL_SUPPRESSION_FACTOR);
                    float soulAmount = target.getMaxHealth() * SOUL_DAMAGE_PERCENT;
                    DamageSource soulDmgSource = soulDamageSource(target.level(), player, player);
                    SOUL_DAMAGING.set(true);
                    try {
                        target.invulnerableTime = 0;
                        directWriteHealth(target, soulAmount);
                        soulHitFeedback(target, soulDmgSource);
                        recordSoulDamageFeedback(target, player, soulAmount);
                    } finally {
                        SOUL_DAMAGING.set(false);
                    }
                }
                // 3) 永久减 10 最大生命
                float current = MAX_HP_REDUCTIONS.getOrDefault(targetId, 0f);
                float reduction = current + 10f;
                MAX_HP_REDUCTIONS.put(targetId, reduction);

                AttributeInstance maxHp = target.getAttribute(Attributes.MAX_HEALTH);
                if (maxHp != null) {
                    maxHp.removeModifier(MAX_HP_REDUCTION_UUID);
                    maxHp.addPermanentModifier(new AttributeModifier(MAX_HP_REDUCTION_UUID,
                            "SoulSword maxHP reduction", -reduction, AttributeModifier.Operation.ADDITION));
                }
            } else if (causing instanceof Player player && !(target instanceof Player)) {
                // 非 OP Boss：只减 10 最大生命。倪都斯之剑关闭此通道，直接跳过整段
                if (withBossChannel) {
                    float current = MAX_HP_REDUCTIONS.getOrDefault(targetId, 0f);
                    float reduction = current + 10f;
                    MAX_HP_REDUCTIONS.put(targetId, reduction);

                    AttributeInstance maxHp = target.getAttribute(Attributes.MAX_HEALTH);
                    if (maxHp != null) {
                        maxHp.removeModifier(MAX_HP_REDUCTION_UUID);
                        maxHp.addPermanentModifier(new AttributeModifier(MAX_HP_REDUCTION_UUID,
                                "SoulSword maxHP reduction", -reduction, AttributeModifier.Operation.ADDITION));
                    }
                }
                recordSoulDamageFeedback(target, player, amount);
            }
            return true;
        }
        return false;
    }

    /** 直写扣血后的击杀归属/死亡播报反馈（仅玩家攻击者需要） */
    private static void soulDamageFeedback(LivingEntity target, LivingEntity attacker, float amount) {
        if (attacker instanceof Player player) {
            recordSoulDamageFeedback(target, player, amount);
        }
    }

    /** 直写不经过 hurt()，Boss 条的伤害数字（读 getLastHurtDamage + hurtTime）不会自己刷新，这里手动补 */
    private static void markSpecialHurtFeedback(LivingEntity target, float amount) {
        try {
            java.lang.reflect.Method setLast = target.getClass().getMethod("setLastHurtDamage", float.class);
            setLast.invoke(target, amount);
        } catch (Throwable ignored) {
        }
        try {
            Field hurtTime = findField(LivingEntity.class, "hurtTime", "f_20916_");
            if (hurtTime != null) {
                hurtTime.setInt(target, 10);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 普通攻击（非黑洞）附带的治疗压制 -50% */
    public static void markSoulSwordHealSuppression(LivingEntity target) {
        SoulHealSuppression.mark(target, SOUL_HEAL_SUPPRESSION_FACTOR);
    }

    /**
     * 纯粹恶意专用直写后门：正常阶段绕过未定义凋灵 20 点单次限伤。
     * 普通伤害最多 20 点，再叠加纯粹恶意额外伤害，V 级单次最多可达 30 点。
     * 尾杀阶段禁止任何额外直写，避免破坏尾杀流程。
     */
    public static boolean applyPureMaliceDamage(LivingEntity target, LivingEntity attacker, float amount) {
        if (target == null || attacker == null || !target.isAlive()) return false;
        if (target.level().isClientSide) return false;
        // capability 血：真血在模组的 capability 数据里，DATA_HEALTH 只是镜像
        if (com.enchantmentSkill.health.CapabilityHealthStore.matches(target)
                && com.enchantmentSkill.health.CapabilityHealthStore.apply(target, amount)) {
            return true;
        }
        if (target instanceof net.minecraft.world.entity.boss.wither.WitherBoss wither
                && wither_title.WitherTitleHelper.isUndefinedWither(wither)) {
            try {
                if (wither.getEntityData().get(wither_title.WitherTitleHelper.UNDEFINED_FINAL_SKILL)) {
                    return false;
                }
            } catch (Throwable ignored) {
            }
        }
        clearBossInvulnFrames(target);
        DamageSource soulSource = soulDamageSource(target.level(), attacker, attacker);
        if (!directWriteHealth(target, amount)) return false;
        soulDamageFeedback(target, attacker, amount);
        tryForceKillIfBelowThreshold(target, attacker);
        // 只播红闪/粒子，禁止再 hurt()：音波 1 点会走 set() 提前打开
        // 未定义凋灵 30 tick 限伤窗，把同一刀尚未结算的武器伤害整段吞掉。
        soulHitFeedbackVisual(target, soulSource);
        return true;
    }

    /** 供 {@link BehaviorUpgradeChain} 复用的破限重入守卫（与武器侧同一把锁）。 */
    public static ThreadLocal<Boolean> limitBreakGuard() {
        return SOUL_DAMAGING;
    }

    /**
     * 灵魂伤害通用入口（damage_soul 语义：几乎无视所有减伤/抗性/限伤/改血）。
     * 对所有实体统一直写扣血，绕开一切 setHealth 限伤/减伤/改血：
     *  - 外部 Mod：直写 SynchedEntityData 血量（含无敌帧清理 + Boss 条反馈）；
     *  - 影子血目标：由 {@link ShadowHealthChannel} 实测定位真正驱动 getHealth 的存储；
     *  - 其余所有实体：通用直写血量。
     * 调用方需自行保证不递归（灵魂伤害自身触发的伤害事件不应再次进入）。
     */
    public static boolean applySoulDamage(LivingEntity target, LivingEntity attacker, float amount) {
        boolean applied = applySoulDamageInternal(target, attacker, amount, false, false);
        if (applied) ensureDeathSequenceStarts(target, attacker);
        return applied;
    }

    /**
     * 武器侧（剑 / 弓）专用灵魂伤害入口。
     *
     * <p>与 {@link #applySoulDamage} 的差别是打开了两个凋灵专属的通用能力：
     * <ul>
     *   <li><b>增量通道</b>（{@code allowDelta}）：直写打不动时改写 {@code min(health, maxHealth+delta)} 折叠出来的
     *       影子血量，专破「用 delta 把当前血钳死」的限伤；</li>
     *   <li><b>限伤破除</b>（{@code limitBreak}）：直写打穿后按差额/上限补打，保证被夹的那一刀仍有实质伤害
     *       （见 {@link LimitBreakPursuit}）。</li>
     * </ul>
     */
    public static boolean applyWeaponSoulDamage(LivingEntity target, LivingEntity attacker,
                                                float amount, boolean limitBreak) {
        boolean applied = applySoulDamageInternal(target, attacker, amount, true, limitBreak);
        // 收尾统一兜底：无论走直写、影子存储还是增量通道，只要这次结算把目标
        // 打到了 0 血，就确保它的死亡计时已经启动，避免"0 血但不进死亡演出"。
        if (applied) ensureDeathSequenceStarts(target, attacker);
        return applied;
    }

    /**
     * 破限杀手的改血通道：把被伤害上限吃掉的那部分<b>直接写进目标的权威血量存储</b>。
     *
     * <p>这正是「破限」与「延迟伤害」的差别——它不走 {@code hurt()} 让目标的阶段门禁
     * 再夹一次，而是把差额直接写进它读的那张存储，所以落地的是一整个数，
     * 不是被夹过的残段。
     *
     * <p>它仍然只做扣血：不改伤害类型、不附加灵魂伤害语义、不触发强制击杀阈值，
     * 也不碰玩家的血量链。
     */
    public static boolean applyLimitBreakDamage(LivingEntity target, LivingEntity attacker, float amount) {
        if (target == null || target.level().isClientSide) return false;
        if (!target.isAlive() || amount <= 0.0F || !Float.isFinite(amount)) return false;
        float before = target.getHealth();
        boolean applied = directWriteHealth(target, amount, true);
        if (!applied || target.getHealth() >= before - 0.001F) {
            // 真血在 capability 里的目标：DATA_HEALTH 只是镜像
            applied = com.enchantmentSkill.health.CapabilityHealthStore.matches(target)
                    && com.enchantmentSkill.health.CapabilityHealthStore.apply(target, amount);
        }
        if (!applied) return false;
        if (attacker instanceof Player player) {
            target.setLastHurtByPlayer(player);
        }
        tryForceKillIfBelowThreshold(target, attacker);
        return target.getHealth() < before - 0.001F || (before > 0.0F && target.getHealth() <= 0.0F);
    }

    /** Soul damage emitted by an Undefined Wither; enables the generic delta channel. */
    public static boolean applyUndefinedSoulDamage(LivingEntity target, LivingEntity attacker, float amount) {
        boolean applied = applySoulDamageInternal(target, attacker, amount, true, true);
        if (applied) ensureDeathSequenceStarts(target, attacker);
        return applied;
    }

    private static boolean isUndefinedWitherTarget(LivingEntity target) {
        return target instanceof net.minecraft.world.entity.boss.wither.WitherBoss wither
                && wither_title.WitherTitleHelper.isUndefinedWither(wither);
    }

    private static boolean applySoulDamageInternal(LivingEntity target, LivingEntity attacker,
                                                    float amount, boolean allowDelta,
                                                    boolean limitBreak) {
        if (target == null || attacker == null || !target.isAlive()) return false;
        if (target.level().isClientSide) return false;

        // capability 血：真血在模组的 capability 数据里，DATA_HEALTH 只是镜像。
        // 通用探针按结构定位并直写那张存储，否则写入只会被目标的 getHealth() 覆盖回去。
        if (com.enchantmentSkill.health.CapabilityHealthStore.matches(target)
                && com.enchantmentSkill.health.CapabilityHealthStore.apply(target, amount)) {
            return true;
        }

        // 灵魂套装穿戴者：抗性 + 限伤对「所有来源」一律生效，包括毁灭凋灵的
        // limitBreak 追击。理由：soulResistance 和 DAMAGE_CAP 是套装自带的防御属性，
        // 「破限伤」只能突破别的目标的限伤，不该连自己人的防御一起废掉。
        // 注意本分支只处理「打玩家」，不改变 limitBreak 对非玩家目标的行为。
        if (target instanceof Player soulArmorTarget
                && weapon.armor.SoulArmorEvents.shieldGateActive(soulArmorTarget)) {
            amount = weapon.armor.SoulArmorEvents.applyArmorResistances(soulArmorTarget, amount);
            amount = Math.min(amount, weapon.armor.SoulArmorEvents.DAMAGE_CAP);

            // ★ 关键：夹紧之后必须真的让护盾吸收，否则这 20 点照样写进血量，
            //   护盾一个点都不掉 —— 表现为「血量一直掉、护盾几乎不动」。
            float absorbed = weapon.armor.SoulArmorEvents.absorbWithShield(soulArmorTarget, amount);
            float remain = amount - absorbed;
            if (remain <= 0.0F) {
                // 护盾全额吃下：这一击到此为止，不再进入任何写入路径。
                return true;
            }
            amount = remain;
        }

        if (limitBreak) {
            return applyWeaponSoulDamageWithLimitBreak(target, attacker, amount);
        }
        // 灵魂护甲：按穿戴者的「灵魂法术强度」放大出伤
        amount = weapon.armor.SoulArmorEvents.scaleOutgoingSoulDamage(attacker, amount);

        DamageSource soulSource = soulDamageSource(target.level(), attacker, attacker);

        // Shadow-health targets need their authoritative store first: a plain
        // DATA_HEALTH write can read back as effective while the store that
        // actually drives getHealth() never moved. The channel below locates
        // that store by writing and re-reading, so it needs no class name and
        // no per-boss adapter.
        // Opaque store first: real health kept in a static Map<entity, Entry> whose
        // value is a custom object carrying its own integrity check, not a Number.
        // A plain DATA_HEALTH write cannot move it and StaticHealthStoreProbe cannot
        // parse it, so such a target would otherwise swallow the hit entirely. This
        // channel derives the check recipe from an existing entry, so the write
        // self-validates; when the recipe cannot be derived it reports sealed and the
        // caller falls through to hurt() instead of silently dropping the damage.
        if (wither_title.OpaqueHealthStore.matches(target)) {
            float opaqueMoved = wither_title.OpaqueHealthStore.apply(target, amount);
            if (opaqueMoved > 0.0F) {
                soulDamageFeedback(target, attacker, opaqueMoved);
                soulHitFeedbackVisual(target, soulDamageSource(target.level(), attacker, attacker));
                tryForceKillIfBelowThreshold(target, attacker);
                return true;
            }
        }

        if (ShadowHealthChannel.requiresShadowWrite(target)) {
            if (ShadowHealthChannel.apply(target, amount)) {
                soulDamageFeedback(target, attacker, amount);
                soulHitFeedbackVisual(target, soulDamageSource(target.level(), attacker, attacker));
                clearBossInvulnFrames(target);
                return true;
            }
            // The store refused the write. Undefined Wither attacks must not
            // re-enter hurt() here: title-phase targets cancel that path and
            // recreate their external invulnerability state.
            //
            // Exception: a target whose real health lives in an opaque static store
            // we can locate but cannot unseal. Its own hurt() is then the only path
            // that still produces damage, so dropping the hit here would amount to
            // total immunity rather than a merely broken cap.
            if (allowDelta && !wither_title.OpaqueHealthStore.sealed(target)) return false;
            return soulDamageFallbackHurt(target, attacker, amount);
        }

        // Undefined Wither attacks use the generic effective-health channel first.
        // It is independent of hurt()/setHealth(), so targets that cancel hurt in a
        // phase or apply a per-hit cap still receive the delta.  The bridge selects
        // the local storage
        // without naming any target mod or entity class.
        if (allowDelta && HealthDeltaBridge.applyDamageVerified(target, amount)) {
            soulDamageFeedback(target, attacker, amount);
            // A delta hit has already applied the complete amount. Use visual
            // feedback only so a target's ordinary hurt event cannot recreate
            // an external invulnerability timer after the bypass.
            soulHitFeedbackVisual(target, soulSource);
            clearBossInvulnFrames(target);
            tryForceKillIfBelowThreshold(target, attacker);
            return true;
        }

        // 所有实体均走直写改血，绕过 setHealth 及其所有限伤重写
        clearBossInvulnFrames(target);
        float hpBeforeWrite = target.getHealth();
        if (directWriteHealth(target, amount, allowDelta)) {
            // 泛用行为探测：直写后回读 getHealth()。派生型隐藏血不认
            // DATA_HEALTH，直写只是改了个它不看的字段，血量纹丝不动 → 判定直写无效，
            // 改走 hurt() 灌注，触发目标自身真正扣血的那条路径。零 mod 类名硬编码。
            if (isIneffectiveDirectWrite(target, hpBeforeWrite, amount)) {
                // 真血在静态表里的目标走 hurt() 会被 coremod 的招架/减伤/上限接管。
                // 写不进表就放弃这一击，不要把未定义凋灵的攻击送进那条 hurt()。
                if (allowDelta && wither_title.StaticHealthStoreProbe.owns(target)) return false;
                return soulDamageFallbackHurt(target, attacker, amount);
            }
            soulDamageFeedback(target, attacker, amount);
            soulHitFeedback(target, soulSource);
            tryForceKillIfBelowThreshold(target, attacker);
            return true;
        }
        // 直写失败兜底：清命中冷却/无敌帧后正常 hurt()。
        // 静态真血的目标除外，见上面的 owns() 判断。
        if (allowDelta && wither_title.StaticHealthStoreProbe.owns(target)) return false;
        return soulDamageFallbackHurt(target, attacker, amount);
    }

    /**
     * 带「限伤破除」的灵魂伤害结算入口：回读实际掉血 → 判定是否被夹 → 按差额/上限补打。
     *
     * <p>这是凋灵 {@code finishUndefinedAttack} 闭环在武器侧的等价实现，但判据更严：
     * 凋灵版要求「探测到有限上限」或「实际伤害不到一半」才追击，这里只看
     * <b>实际掉血 + 追加真伤 是否达到本应打出的量</b>。理由见 {@link LimitBreakPursuit}：
     * 上限藏在 {@code hurt()} 局部变量、写在私有字段、或压根探测不到（返回 +∞）三种情况，
     * 在「打得少」这一现象上是等价的，用同一条判据覆盖。
     *
     * <p>执行顺序：内层直写 → 回读差额 → 在目标自己的无敌帧窗口内改血补齐。
     */
    private static boolean applyWeaponSoulDamageWithLimitBreak(LivingEntity target, LivingEntity attacker,
                                                               float amount) {
        if (target == null || attacker == null || target.level().isClientSide) return false;
        // ① 内层：真正的直写结算（allowDelta=false、limitBreak=false，不会回到本方法，杜绝自递归）
        float healthBefore = target.getHealth();
        boolean applied = applySoulDamageInternal(target, attacker, amount, false, false);
        float moved = Math.max(0.0F, healthBefore - target.getHealth());

        if (!target.isAlive()) return applied;
        // 与左键共用同一判据和零伤记录。只处理本次剩余差额。
        if (moved < amount * BehaviorUpgradeChain.CLAMP_RATIO) {
            return BehaviorUpgradeChain.pursueIfClamped(target, attacker, amount, healthBefore) || applied;
        }
        // 轻度限伤保留原武器追击，不触发结构探针。
        applied |= LimitBreakPursuit.resolve(SOUL_DAMAGING, target, attacker, healthBefore, amount, 0.0F,
                (victim, chunk) -> applyLimitBreakDamage(victim, attacker, chunk));
        return applied;
    }

    /**
     * 泛用行为探测：判断一次直写扣血是否真正生效，无需识别具体 mod 实体。
     * 依据直写前后 getHealth() 的变化量：
     *  - 普通目标：getHealth 读 DATA_HEALTH，直写改的就是它，血量按量下降 → 生效；
     *  - 派生型隐藏血（getHealth 被重写、真血不在 DATA_HEALTH 且每 tick 用真血覆盖回
     *    DATA_HEALTH）：直写只动了它不看的字段，血量几乎不变
     *    → 无效，应改走 hurt() 灌注。
     * 玩家（走灵魂之心专用直写）与未定义凋灵（走隐藏血专用直写）各有成熟路径，不参与此判定，
     * 避免把它们的正常直写误判为无效而错误回落 hurt。
     * 仅当伤害本身有意义（>1F）且血量下降不足 0.5F 时判为无效，规避微量伤害误判。
     */
    private static boolean isIneffectiveDirectWrite(LivingEntity target, float hpBefore, float amount) {
        if (target instanceof Player) return false;
        if (target instanceof net.minecraft.world.entity.boss.wither.WitherBoss wither
                && wither_title.WitherTitleHelper.isUndefinedWither(wither)) return false;
        if (amount <= 1.0F) return false;
        return hpBefore - target.getHealth() < 0.5F;
    }

    /**
     * 直写命中的视觉反馈（不走 hurt()）：
     *  - 红色受击闪烁：广播伤害事件包（客户端 handleDamageEvent 会把实体闪红）；
     *  - 灵魂沙式蓝色粒子：以目标为中心向四周爆出。
     */
    private static void soulHitFeedbackVisual(LivingEntity target, DamageSource soulSource) {
        try {
            target.level().broadcastDamageEvent(target, soulSource);
        } catch (Throwable ignored) {
        }
        if (target.level() instanceof ServerLevel serverLevel) {
            double x = target.getX();
            double y = target.getY() + target.getBbHeight() * 0.5D;
            double z = target.getZ();
            serverLevel.sendParticles(ParticleTypes.SOUL, x, y, z, 24, 0.6D, 0.6D, 0.6D, 0.4D);
            serverLevel.sendParticles(ParticleTypes.SOUL, x, y, z, 10, 0.15D, 0.2D, 0.15D, 0.15D);
        }
    }

    /**
     * 只要视觉反馈、不要那 1 点音波 hurt。
     *
     * <p>给「真血走独立存储」的目标用：它们吃下音波 hurt 会顺带把自己的命中冷却顶起来，
     * 下一次近战又被拒绝，表现成「打了没反应」。红闪与粒子由
     * {@link #soulHitFeedbackVisual} 直接广播，不需要真的造成伤害。
     */
    public static void visualHitFeedback(LivingEntity target, DamageSource soulSource) {
        soulHitFeedbackVisual(target, soulSource);
    }

    /**
     * 直写命中反馈：视觉 + 1 点音波 hurt（给其它 Boss 补全身发红）。
     * 未定义凋灵的纯粹恶意路径禁止走音波 hurt，见 applyPureMaliceDamage。
     */
    private static void soulHitFeedback(LivingEntity target, DamageSource soulSource) {
        soulHitFeedbackVisual(target, soulSource);
        // 附加 1 点音波伤害：走 hurt 流程产生 BOSS 受击全身发红反馈（直写扣血本身无 hurt 反馈）
        // 有来源（soulSource 的 causing，玩家/凋灵），SONIC_FEEDBACK 守卫防止
        // hurt → LivingDamageEvent(onSoulSwordAttack) → 再直写 → 再反馈 的递归循环
        // hurt 前清无敌帧：黑洞/右键每 10 tick 一跳，上一跳 hurt 设的 invulnerableTime=20
        // 会把后续音波 hurt 前置拦截（拦截时不广播伤害包 → 无红闪），必须每跳清零
        if (!SONIC_FEEDBACK.get() && target.isAlive() && !target.isDeadOrDying()) {
            SONIC_FEEDBACK.set(true);
            try {
                target.invulnerableTime = 0;
                target.hurt(target.level().damageSources().sonicBoom(soulSource.getEntity()), 1.0F);
            } catch (Throwable ignored) {
            } finally {
                SONIC_FEEDBACK.set(false);
            }
        }
    }

    /** 直写失败兜底：清命中冷却/无敌帧后走正常 hurt()。对方自己的 hurt() 不跟进去。 */
    private static boolean soulDamageFallbackHurt(LivingEntity target, LivingEntity attacker, float amount) {
        if (wither_title.WitherTitleHelper.isForeignHurt(target)) return false;
        clearBossInvulnFrames(target);
        target.invulnerableTime = 0;
        SOUL_DAMAGING.set(true);
        try {
            return target.hurt(soulDamageSource(target.level(), attacker, attacker), amount);
        } finally {
            SOUL_DAMAGING.set(false);
        }
    }

    /** 按顺序尝试多个字段名（Mojang 开发名 / SRG 运行时名），找到即返回并放开访问 */
    private static Field findField(Class<?> clazz, String... names) {
        for (String name : names) {
            try {
                Field f = clazz.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    /** OP 级 Boss 判定：非玩家、非驯服生物，且最大生命 >= 阈值 */
    private static boolean isOpBoss(LivingEntity target) {
        if (target instanceof Player) return false;
        if (target instanceof TamableAnimal tamed && tamed.isTame()) return false;
        return target.getMaxHealth() >= OP_BOSS_MIN_MAX_HEALTH;
    }

    /** 清掉 Boss 自定义的"特殊无敌帧"，让灵魂伤害（以及后续攻击）必定命中 */
    private static void clearBossInvulnFrames(LivingEntity target) {
        wither_title.StaticHealthStoreProbe.releaseHurtGate(target);
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Player player = event.player;
        boolean hasTrue = hasTrueSoulSword(player);
        boolean hasNidus = hasNidusSword(player);
        boolean has = hasTrue || hasNidus;

        // 两把剑的护甲/韧性/移速加成不同，统一走 applySwordModifier 保证可切换
        double armorAmount = hasTrue ? 40.0 : (hasNidus ? 4.0 : 0.0);
        double toughnessAmount = hasTrue ? 20.0 : (hasNidus ? 2.0 : 0.0);
        applySwordModifier(player, Attributes.ARMOR, ARMOR_UUID,
                "SoulSword armor", armorAmount, AttributeModifier.Operation.ADDITION);
        applySwordModifier(player, Attributes.ARMOR_TOUGHNESS, TOUGHNESS_UUID,
                "SoulSword toughness", toughnessAmount, AttributeModifier.Operation.ADDITION);
        applySwordModifier(player, Attributes.MOVEMENT_SPEED, SPEED_UUID,
                "SoulSword speed", has ? 0.2 : 0.0, AttributeModifier.Operation.MULTIPLY_BASE);

        AttributeInstance kb = player.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
        boolean blocking = player.isUsingItem()
                && player.getUseItem().getItem() instanceof SoulSwordItem;
        if (kb != null) {
            if (blocking && kb.getModifier(KB_RESIST_UUID) == null) {
                kb.addPermanentModifier(new AttributeModifier(KB_RESIST_UUID,
                        "SoulSword knockback", 10.0, AttributeModifier.Operation.ADDITION));
            } else if (!blocking) {
                kb.removeModifier(KB_RESIST_UUID);
            }
        }

        // 每秒回复：无垠长魂之剑 5%，倪都斯之剑 1%
        float healPercentPerSecond = hasTrue ? 0.05f : (hasNidus ? 0.01f : 0.0f);
        if (healPercentPerSecond > 0.0f && player.getHealth() < player.getMaxHealth()) {
            player.heal(player.getMaxHealth() * healPercentPerSecond / 20f);
        }

        // 回饱食度与清理附近危险物属于无垠长魂之剑的特权
        if (hasTrue && player.tickCount % 20 == 0) {
            player.getFoodData().eat(2, 0.5f);
        }

        if (hasTrue && !player.level().isClientSide() && player.tickCount % 5 == 0) {
        }

        // 伤害适应过期清理 + 直写改血防护（快照回滚）
        if (!player.level().isClientSide()) {
            pruneAdaptation(player);
            restoreUnexplainedHealth(player);
        }

        if (!player.level().isClientSide()) {
            SOUL_HURT_DEFEND.computeIfPresent(player.getUUID(), (k, v) -> v <= 1 ? null : v - 1);
            TOTEM_COOLDOWNS.computeIfPresent(player.getUUID(), (k, v) -> v <= 1 ? null : v - 1);
        }

        // 客户端：复活后 30 秒 soulHurtDefend 窗口内，生成少量灵魂粒子环绕玩家
        if (player.level().isClientSide()) {
            UUID id = player.getUUID();
            int remaining = CLIENT_SOUL_HURT_DEFEND.getOrDefault(id, 0);
            if (remaining > 0) {
                // 每 4 tick 生成 2 个灵魂粒子，围绕玩家随机飘散
                if (player.tickCount % 4 == 0) {
                    double x = player.getX() + (player.getRandom().nextDouble() - 0.5) * 1.8;
                    double y = player.getY() + player.getRandom().nextDouble() * 2.0;
                    double z = player.getZ() + (player.getRandom().nextDouble() - 0.5) * 1.8;
                    player.level().addParticle(ParticleTypes.SOUL, x, y, z,
                            0, 0.04, 0);
                    player.level().addParticle(ParticleTypes.SOUL,
                            player.getX() + (player.getRandom().nextDouble() - 0.5) * 1.8,
                            player.getY() + player.getRandom().nextDouble() * 2.0,
                            player.getZ() + (player.getRandom().nextDouble() - 0.5) * 1.8,
                            0, 0.04, 0);
                }
                CLIENT_SOUL_HURT_DEFEND.put(id, remaining - 1);
            } else {
                CLIENT_SOUL_HURT_DEFEND.remove(id);
            }
        }
    }

    /** 自定义受击无敌帧是否生效（复活后 30 秒窗口，由 mixin 拦截 HEALTH 扣血写入） */
    /**
     * 幂等地把某个属性修正设成指定值：
     * {@code amount == 0} 时移除；数值/操作没变时什么都不做，避免每 tick 反复摘挂。
     */
    private static void applySwordModifier(Player player, Attribute attribute, UUID id,
                                           String name, double amount, AttributeModifier.Operation operation) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance == null) return;

        AttributeModifier existing = instance.getModifier(id);
        if (amount == 0.0) {
            if (existing != null) instance.removeModifier(id);
            return;
        }
        if (existing != null) {
            if (existing.getOperation() == operation && Math.abs(existing.getAmount() - amount) < 1.0E-6) {
                return;
            }
            instance.removeModifier(id);
        }
        instance.addPermanentModifier(new AttributeModifier(id, name, amount, operation));
    }

    public static boolean isSoulHurtDefendActive(Player player) {
        return SOUL_HURT_DEFEND.getOrDefault(player.getUUID(), 0) > 0;
    }

    /** 客户端侧设置 soulHurtDefend 剩余时长，由 S2CSoulSwordTotemPack 调用 */
    public static void setClientSoulHurtDefend(UUID uuid, int ticks) {
        CLIENT_SOUL_HURT_DEFEND.put(uuid, ticks);
    }

    /**
     * 外部 Mod 式"改底层血量"亡语防护：格挡时每 tick 记录血量快照，
     * 若血量下降超出本 tick 已通过正常伤害事件结算的量，说明是绕过事件直写血量
     * （catchSetTrueHealth / 健康修正等），把多扣的部分改回快照值。
     */
    private static void restoreUnexplainedHealth(Player player) {
        UUID id = player.getUUID();
        boolean blocking = isBlockingSoulSword(player);
        // soulHurtDefend 窗口内即使不格挡也执行快照回滚：
        // 事件层（取消/归零）和 set() 层（mixin）拦不住的 VarHandle 直写（外部 Mod catchSetTrueHealth 等）
        // 只能靠每 tick 快照回滚兜住，否则窗口内血会被直写慢慢抽干
        boolean defending = isSoulHurtDefendActive(player);
        if ((blocking || defending) && !player.isRemoved()) {
            // 外部 Mod 的健康修正会把 getHealth 钳制在 最大生命+delta，先清空 delta 才能按原始血回滚
            float explained = EXPLAINED_DAMAGE.getOrDefault(id, 0.0F);
            Float snapshot = BLOCK_HEALTH_SNAPSHOT.get(id);
            if (snapshot != null && snapshot > 0.0F) {
                float expected = snapshot - explained;
                float current = player.getHealth();
                if (expected > 0.0F && current < expected - RESTORE_EPSILON) {
                    float restore = Math.min(expected - current, player.getMaxHealth() - current);
                    if (restore > RESTORE_EPSILON) {
                        player.setHealth(current + restore);
                        // 直写可能已把玩家打进死亡流程，解除死亡标记/死亡计时
                        reviveFromForcedDeath(player);
                    }
                }
            }
            BLOCK_HEALTH_SNAPSHOT.put(id, player.getHealth());
        } else {
            BLOCK_HEALTH_SNAPSHOT.remove(id);
        }
        EXPLAINED_DAMAGE.remove(id);
    }

    /** 直写伤害把血量清零后，若玩家已被强制标记死亡，解除死亡状态使其继续存活 */
    private static void reviveFromForcedDeath(Player player) {
        if (!player.isDeadOrDying() && player.getHealth() > 0.0F) return;
        try {
            ((LivingEntityAccessor) player).shatter$setDead(false);
            ((LivingEntityAccessor) player).shatter$setDeathTime(0);
        } catch (Throwable ignored) {
        }
    }

    /** 是否正在右键格挡无垠长魂之剑（不含倪都斯之剑） */
    private static boolean isBlockingSoulSword(Player player) {
        return player.isUsingItem() && player.getUseItem().getItem() instanceof SoulSwordItem
                && !(player.getUseItem().getItem() instanceof SoulSwordNidusItem);
    }

    /** 是否正在右键格挡倪都斯之剑 */
    private static boolean isBlockingNidusSword(Player player) {
        return player.isUsingItem() && player.getUseItem().getItem() instanceof SoulSwordNidusItem;
    }

    /** 避免高血量目标的反射伤害触发反馈循环。 */
    private static boolean feedsBackOnReflect(Entity attacker) {
        if (!(attacker instanceof LivingEntity living)) return false;
        if (living instanceof Player) return false;
        if (!living.isAlive()) return false;
        return living.getMaxHealth() >= OP_BOSS_MIN_MAX_HEALTH;
    }

    /** 伤害类型标识：优先用注册表 key（同种伤害类型共享同一计数），无 key 时退回 msgId */
    private static String damageTypeKey(DamageSource source) {
        return source.typeHolder().unwrapKey()
                .map(key -> key.location().toString())
                .orElseGet(source::getMsgId);
    }

    private record AttackStamp(DamageSource source, long tick) {}
    private static final Map<UUID, AttackStamp> COUNTED_AT_ATTACK = new HashMap<>();

    private static boolean wasCountedAtAttack(Player player, DamageSource source) {
        AttackStamp stamp = COUNTED_AT_ATTACK.remove(player.getUUID());
        return stamp != null && stamp.tick == player.level().getGameTime() && stamp.source == source;
    }

    private static void recordAdaptationHit(Player player, DamageSource source) {
        long now = player.level().getGameTime();
        String type = damageTypeKey(source);
        Map<String, AdaptationEntry> perPlayer = ADAPTATION.computeIfAbsent(player.getUUID(), k -> new HashMap<>());
        AdaptationEntry entry = perPlayer.get(type);
        if (entry == null) {
            perPlayer.put(type, new AdaptationEntry(1, now));
        } else {
            entry.hits++;
            entry.lastHitTick = now;
        }
    }

    /** 该伤害类型当前的适应额外减伤（0 = 首次/未适应，之后 0.2/0.4/…/0.8） */
    private static float getAdaptationReduction(Player player, DamageSource source) {
        Map<String, AdaptationEntry> perPlayer = ADAPTATION.get(player.getUUID());
        if (perPlayer == null) return 0.0F;
        AdaptationEntry entry = perPlayer.get(damageTypeKey(source));
        if (entry == null) return 0.0F;
        return Math.min(MAX_ADAPTATION, ADAPTATION_STEP * (entry.hits - 1));
    }

    /** 移除超过 20 秒未再命中的伤害类型计数，使其回到普通格挡减伤流程 */
    private static void pruneAdaptation(Player player) {
        long now = player.level().getGameTime();
        Map<String, AdaptationEntry> perPlayer = ADAPTATION.get(player.getUUID());
        if (perPlayer == null) return;
        perPlayer.entrySet().removeIf(e -> now - e.getValue().lastHitTick > ADAPTATION_WINDOW_TICKS);
        if (perPlayer.isEmpty()) {
            ADAPTATION.remove(player.getUUID());
        }
    }

    private static final class AdaptationEntry {
        int hits;
        long lastHitTick;

        AdaptationEntry(int hits, long lastHitTick) {
            this.hits = hits;
            this.lastHitTick = lastHitTick;
        }
    }

    public static boolean hasSoulSword(Player player) {
        for (ItemStack stack : player.getInventory().items) {
            if (stack.getItem() instanceof SoulSwordItem) return true;
        }
        for (ItemStack stack : player.getInventory().armor) {
            if (stack.getItem() instanceof SoulSwordItem) return true;
        }
        if (player.getOffhandItem().getItem() instanceof SoulSwordItem) return true;
        return false;
    }

    /** 背包里是否有「真正的」无垠长魂之剑（倪都斯之剑不算）。 */
    private static boolean hasTrueSoulSword(Player player) {
        for (ItemStack stack : player.getInventory().items) {
            if (isTrueSoulSword(stack)) return true;
        }
        for (ItemStack stack : player.getInventory().armor) {
            if (isTrueSoulSword(stack)) return true;
        }
        return isTrueSoulSword(player.getOffhandItem());
    }

    private static boolean isTrueSoulSword(ItemStack stack) {
        return stack.getItem() instanceof SoulSwordItem && !(stack.getItem() instanceof SoulSwordNidusItem);
    }

    /** 背包里是否有倪都斯之剑。 */
    private static boolean hasNidusSword(Player player) {
        for (ItemStack stack : player.getInventory().items) {
            if (stack.getItem() instanceof SoulSwordNidusItem) return true;
        }
        for (ItemStack stack : player.getInventory().armor) {
            if (stack.getItem() instanceof SoulSwordNidusItem) return true;
        }
        return player.getOffhandItem().getItem() instanceof SoulSwordNidusItem;
    }

}
