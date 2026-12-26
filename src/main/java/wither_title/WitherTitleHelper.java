package wither_title;

import com.enchantmentSkill.nativeguard.GuardNative;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.WitherSkeleton;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.WitherSkull;
import weapon.starcrystal.StarCoronaCurios;
import wither_title.WitherPhaseNova;

public class WitherTitleHelper {
    public static final String TITLE_KEY = "WitherTitleId";
    public static final String STAR_NBT_KEY = "malice_enhanced:wither_title";
    public static final String LANG_PREFIX = "wither_title.malice_enhanced.";
    public static final int MIN_TITLE = 1;
    public static final int MAX_TITLE = 13;
    public static final int UNDEFINED_ID = 14;
    public static final String UNDEFINED_NBT_KEY = "malice_enhanced:undefined_wither";
    public static final String UNDEFINED_FINAL_SKILL_NBT_KEY = "malice_enhanced:undefined_final_skill";
    public static final String UNDEFINED_STAR_NAME = "灵魂之心";
    /** 未定义凋灵专属掉落物：灵魂之星 */
    public static final String SOUL_STAR_NAME = "灵魂之星";
    /** 尾杀总时长包含溶解动画、两波音波与收尾。 */
    public static final int UNDEFINED_FINAL_TOTAL_TICKS = 340;
    /** 溶解动画时长 */
    public static final int UNDEFINED_DISSOLVE_TICKS = 200;
    /** 第二波音波的起始 tick。 */
    public static final int SOUL_BOOM_SECOND_WAVE_TICK = 300;
    /** 未定义凋灵每 tick 外来伤害预算（同 tick 多段伤害共享，先到先得），由数据层 WitherTitleHealthCapMixin 强制执行 */
    public static final float UNDEFINED_DAMAGE_CAP = 20.0F;
    /** 未定义凋灵固定生命上限；改 MAX_HEALTH 属性不能削真上限 */
    public static final float UNDEFINED_MAX_HEALTH = 1453.0F;
    /** 受伤后的自定义受击无敌窗口（soulHurtDefend 同思路，时长 30 tick） */
    public static final int HURT_DEFEND_TICKS = 30;

    // 数据同步器
    public static final EntityDataAccessor<Boolean> UNDEFINED_DATA =
            SynchedEntityData.defineId(WitherBoss.class, EntityDataSerializers.BOOLEAN);

    // 尾杀阶段标记（外部 Mod 风格锁血机制）
    public static final EntityDataAccessor<Boolean> UNDEFINED_FINAL_SKILL =
            SynchedEntityData.defineId(WitherBoss.class, EntityDataSerializers.BOOLEAN);

    // 尾杀倒计时
    public static final EntityDataAccessor<Integer> UNDEFINED_DEATH_TIME =
            SynchedEntityData.defineId(WitherBoss.class, EntityDataSerializers.INT);

    /** 冲撞前虚化：客户端按此标记把本体画成 90% 透明 */
    public static final EntityDataAccessor<Boolean> DIVE_GHOST =
            SynchedEntityData.defineId(WitherBoss.class, EntityDataSerializers.BOOLEAN);

    /** 未定义凋灵攻击闪电颜色 #C7C9D5。0 表示原版闪电。 */
    public static final int UNDEFINED_LIGHTNING_COLOR = 0xC7C9D5;
    public static final EntityDataAccessor<Integer> LIGHTNING_COLOR =
            SynchedEntityData.defineId(LightningBolt.class, EntityDataSerializers.INT);

    /**
     * 确保自定义闪电颜色数据项已注册。
     *
     * 某些整合环境会在 LightningBolt 的同步数据 Mixin 执行前创建实体，
     * 此时直接 set 会在 SynchedEntityData 中取到 null DataItem 并使服务器崩溃。
     * 颜色只是视觉效果，注册失败时应回退到原版闪电，而不是中断伤害事件。
     */
    public static boolean setLightningColor(LightningBolt lightning, int color) {
        if (lightning == null) return false;
        try {
            SynchedEntityData data = lightning.getEntityData();
            if (!data.hasItem(LIGHTNING_COLOR)) {
                data.define(LIGHTNING_COLOR, 0);
            }
            data.set(LIGHTNING_COLOR, color);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 客户端渲染读取颜色；数据项缺失时返回 0，表示使用原版颜色。 */
    public static int getLightningColor(LightningBolt lightning) {
        if (lightning == null) return 0;
        try {
            SynchedEntityData data = lightning.getEntityData();
            if (!data.hasItem(LIGHTNING_COLOR)) return 0;
            Integer color = data.get(LIGHTNING_COLOR);
            return color == null ? 0 : color;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /** 瞬移连闪倒计时：>0 时客户端画残影/闪白（演出层用，见 WitherTitleShow#markBlink）。 */
    public static final EntityDataAccessor<Integer> BLINK_TICKS =
            SynchedEntityData.defineId(WitherBoss.class, EntityDataSerializers.INT);

    /** 半血护壳倒计时：>0 期间压制头部发射冷却（见 WitherTitleShow#startPhaseSurge）。 */
    public static final EntityDataAccessor<Integer> PHASE_TICKS =
            SynchedEntityData.defineId(WitherBoss.class, EntityDataSerializers.INT);

    public static int getBlinkTicks(WitherBoss wither) {
        try {
            Integer v = wither.getEntityData().get(BLINK_TICKS);
            return v == null ? 0 : v;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public static void setBlinkTicks(WitherBoss wither, int ticks) {
        if (wither.level().isClientSide) return;
        try {
            SynchedEntityData data = wither.getEntityData();
            if (!data.hasItem(BLINK_TICKS)) data.define(BLINK_TICKS, 0);
            data.set(BLINK_TICKS, ticks);
        } catch (Throwable ignored) {
        }
    }

    public static void tickBlinkCountdown(WitherBoss wither) {
        if (wither.level().isClientSide) return;
        int cur = getBlinkTicks(wither);
        if (cur > 0) setBlinkTicks(wither, cur - 1);
    }

    public static int getPhaseTicks(WitherBoss wither) {
        try {
            Integer v = wither.getEntityData().get(PHASE_TICKS);
            return v == null ? 0 : v;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public static void setPhaseTicks(WitherBoss wither, int ticks) {
        if (wither.level().isClientSide) return;
        try {
            SynchedEntityData data = wither.getEntityData();
            if (!data.hasItem(PHASE_TICKS)) data.define(PHASE_TICKS, 0);
            data.set(PHASE_TICKS, ticks);
        } catch (Throwable ignored) {
        }
    }

    public static void tickPhaseCountdown(WitherBoss wither) {
        if (wither.level().isClientSide) return;
        int cur = getPhaseTicks(wither);
        if (cur > 0) setPhaseTicks(wither, cur - 1);
    }

    private static final Map<String, Boolean> FOREIGN_HURT = new HashMap<>();

    /**
     * 这一击真正会进的 hurt() 是不是别的 mod 自己的实现。
     * 原版和本 mod 的不算。对方用子类重写或 coremod 把结算搬进自己的 hurt() 时，
     * 调用方应直接退出，不要跟进去。
     */
    public static boolean isForeignHurt(LivingEntity target) {
        if (target == null) return false;
        String key = target.getClass().getName();
        Boolean cached = FOREIGN_HURT.get(key);
        if (cached != null) return cached;
        boolean foreign = foreignHurtOwner(target.getClass());
        if (FOREIGN_HURT.size() > 512) FOREIGN_HURT.clear();
        FOREIGN_HURT.put(key, foreign);
        return foreign;
    }

    private static boolean foreignHurtOwner(Class<?> type) {
        Class<?>[] params = {DamageSource.class, float.class};
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            for (String name : new String[]{"hurt", "m_6469_"}) {
                try {
                    String owner = current.getDeclaredMethod(name, params).getDeclaringClass().getName();
                    return !(owner.startsWith("net.minecraft.")
                            || owner.startsWith("net.minecraftforge.")
                            || owner.startsWith("wither_title.")
                            || owner.startsWith("weapon.")
                            || owner.startsWith("com.enchantmentSkill."));
                } catch (NoSuchMethodException ignored) {
                }
            }
        }
        return false;
    }
    public static final String SKULL_TARGET_KEY = "WTarget";
    public static final String FLAME_SKULL_KEY = "FlameSkull";
    /** 未定义凋灵：20% 追踪型凋零之首（改 xPower 锁敌 + 灵魂火尾焰） */
    public static final String SEEKING_SKULL_KEY = "SeekingSkull";
    public static final float SEEKING_SKULL_CHANCE = 0.2F;
    public static final EntityDataAccessor<Boolean> SEEKING_SKULL_DATA =
            EntityDataSerializers.BOOLEAN.createAccessor(80);
    public static final EntityDataAccessor<Integer> SEEKING_TARGET_ID =
            EntityDataSerializers.INT.createAccessor(81);
    /** 头衔9 坍缩力场：蓝色凋零之首爆炸后生成引力奇点 */
    public static final String SINGULARITY_SKULL_KEY = "SingularitySkull";
    /** 凋零之首正常碰撞/爆炸（非被外部吞掉） */
    public static final String SKULL_NATURAL_HIT_KEY = "NaturalHit";
    /** 头颅已被计入俯冲窗口，防止 remove + LeaveLevel 双计 */
    public static final String SKULL_DIVE_COUNTED_KEY = "DiveCounted";
    public static final String WITHER_OWNER_KEY = "WitherOwner";
    public static final String T6_FIRED_KEY = "T6Fired";
    /** 仆从凋灵骷髅寿命到期 gameTime（Goety setLimitedLife 同思路，0/缺失=永久，兼容旧存档） */
    public static final String WITHER_SERVANT_EXPIRE_KEY = "WitherServantExpire";
    /** 仆从默认寿命：1200 tick（60 秒），可由配置覆盖 */
    public static final int SERVANT_LIFETIME_TICKS = 1200;
    /** 仆从管理（消散/继承仇恨/反击）扫描半径与间隔 */
    public static final double SERVANT_MANAGE_RANGE = 32.0D;
    public static final int SERVANT_MANAGE_INTERVAL = 10;
    public static final String SMITE_EXPIRE_KEY = "SmiteExpire";
    /** T11 半血恢复独立压制 key（1 秒） */
    public static final String T11_SMITE_EXPIRE_KEY = "T11SmiteExpire";

    private static final Map<UUID, Long> SINGULARITY_MARK = new HashMap<>();
    /** 未定义凋灵受伤后剩余无敌 tick（服务端，不持久化） */
    private static final Map<UUID, Integer> HURT_DEFEND = new HashMap<>();
    /** 窗口激活时的 gameTime：激活当 tick 不硬拦，同 tick 多段伤害走每 tick 预算分摊 */
    private static final Map<UUID, Long> HURT_DEFEND_START_TICK = new HashMap<>();
    /** 每 tick 外来伤害预算剩余值（同 tick 多段共享 UNDEFINED_DAMAGE_CAP，先到先得，不读伤害来源） */
    private static final Map<UUID, Float> TICK_BUDGET_LEFT = new HashMap<>();
    /** 预算所属的 gameTime（跨 tick 自动重置为满额） */
    private static final Map<UUID, Long> TICK_BUDGET_TICK = new HashMap<>();

    /**
     * 隐藏真血：正规 hurt()/heal() 才改这里。
     * 改血/直写先吃每 tick 20 点预算和 30 tick 无敌，再按适应系数扣真血、改回显示。
     */
    private static final Map<UUID, Float> HIDDEN_HP = new HashMap<>();
    private static final java.util.Map<UUID, Float> HIDDEN_HP_MIRROR = new HashMap<>();

    private static boolean nativeLedgerActive() {
        try { return GuardNative.available() && GuardNative.versionOk() && GuardNative.ledgerEnabled(); }
        catch (Throwable ignored) { return false; }
    }
    /** 改血/直写适应段：0=100%，1=80%，2=60%，3+=10% */
    private static final Map<UUID, Integer> WRITE_ADAPT_STAGE = new HashMap<>();
    private static final float[] WRITE_ADAPT_FACTORS = {1.0F, 0.8F, 0.6F, 0.1F};
    /** 本 tick 已经按适应扣过真血：同 tick 的 setHealth + 数据层 + VarHandle 只计一次 */
    private static final Map<UUID, Long> WRITE_ADAPT_TICK = new HashMap<>();
    /**
     * hurt()/heal() 进行中：数据层这次扣/加血算正规路径（按线程，避免集成端抢计数）。
     * <p>栈语义：外层正规 hurt 接受（TRUE）后在帧内发生的任意写入都算正规；一旦帧内嵌套了
     * 被拒绝的 hurt（FALSE 压在上面），内层写入立刻按非法处理，直到内层 RETURN 弹栈。
     * 顶层遗留的无配对 TRUE（第三方监听器抛异常跳过 {@code @At("RETURN")}）由
     * {@code WitherTitleEventHandler.onServerTick} 在 tick 边界整体清理。
     */
    private static final class LegitWriteFrame {
        final boolean accepted;
        final long pushTick;
        LegitWriteFrame(boolean accepted, long pushTick) {
            this.accepted = accepted;
            this.pushTick = pushTick;
        }
    }

    private static final ThreadLocal<Deque<LegitWriteFrame>> LEGIT_WRITE_STACK =
            ThreadLocal.withInitial(ArrayDeque::new);

    private static long serverTick() {
        try {
            var server = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
            return server == null ? -1L : server.overworld().getGameTime();
        } catch (Throwable ignored) {
            return -1L;
        }
    }
    /** 正在把 DATA_HEALTH 改回隐藏真血，限伤 mixin 放行 */
    private static final ThreadLocal<Boolean> DISPLAY_SYNC_ACTIVE = ThreadLocal.withInitial(() -> false);
    /** 本 mod 灵魂/纯粹恶意直写：绿灯——不进预算与改血适应，30 tick 窗口放行（基准同步下移） */
    private static final ThreadLocal<Boolean> OWN_DIRECT_WRITE = ThreadLocal.withInitial(() -> false);

    /**
     * 本 mod 自身的"合法移除"白名单：尾杀收尾那一次 setRemoved() 需要放行，
     * 其余任何来源（含直接调 setRemoved(KILLED/DISCARDED)）都由 EntityMixin 拦下。
     * 用线程局部而不是全局开关，避免服务端主线程之外的调用串味。
     */
    private static final ThreadLocal<Integer> SELF_REMOVAL_DEPTH = ThreadLocal.withInitial(() -> 0);

    public static boolean isSelfRemovalAllowed() {
        Integer depth = SELF_REMOVAL_DEPTH.get();
        return depth != null && depth > 0;
    }

    public static void beginSelfRemoval() {
        SELF_REMOVAL_DEPTH.set(SELF_REMOVAL_DEPTH.get() + 1);
    }

    public static void endSelfRemoval() {
        int depth = SELF_REMOVAL_DEPTH.get() - 1;
        if (depth <= 0) {
            SELF_REMOVAL_DEPTH.remove();
        } else {
            SELF_REMOVAL_DEPTH.set(depth);
        }
    }

    /**
     * 客户端"服务端权威移除"标记。
     *
     * <p>服务端真正移除实体（尾杀收尾、离开追踪范围、区块卸载）时，原版会发
     * {@code ClientboundRemoveEntitiesPacket}，客户端统一按 DISCARDED 走
     * {@code ClientLevel.removeEntity}。客户端的移除护栏（EntityMixin.setRemoved /
     * isRemoved、ClientSectionEvictGuardMixin）原本把所有 DISCARDED 都当外部清除拦掉，
     * 结果尾杀结束后客户端留下一个永远不会消失的实体（重进世界才没），
     * 离开追踪范围再回来还会出现 "Duplicate entity UUID"。
     *
     * <p>这里只记录被原版移除包点名的那个实体实例（弱引用，实体对象作废后自动回收）；
     * 外部模组的自定义删除包 / 直写 removalReason 不经过 ClientLevel.removeEntity，仍然被拦。
     */
    private static final java.util.Set<net.minecraft.world.entity.Entity> SERVER_REMOVED_ON_CLIENT =
            java.util.Collections.synchronizedSet(
                    java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()));

    public static void markServerRemovedOnClient(net.minecraft.world.entity.Entity entity) {
        if (entity != null) SERVER_REMOVED_ON_CLIENT.add(entity);
    }

    public static boolean isServerRemovedOnClient(net.minecraft.world.entity.Entity entity) {
        return entity != null && SERVER_REMOVED_ON_CLIENT.contains(entity);
    }

    /**
     * 清除被外部反射直写的 removalReason（KILLED/DISCARDED）。
     * 某些强制移除逻辑 绕过 setRemoved() 直接写字段，
     * 只清字段还不够——必须配合 EntityRemovalCallbackGuardMixin 掐掉 onRemove，
     * 否则实体会被从区块实体表里摘掉，变成"血条没了、AI 没了、没有掉落、只剩碰撞箱"的幽灵。
     */
    private static java.lang.reflect.Field ENTITY_REMOVAL_REASON_FIELD;

    public static void clearRemovalReason(net.minecraft.world.entity.Entity entity) {
        if (entity == null) return;
        try {
            java.lang.reflect.Field field = ENTITY_REMOVAL_REASON_FIELD;
            if (field == null) {
                for (java.lang.reflect.Field candidate
                        : net.minecraft.world.entity.Entity.class.getDeclaredFields()) {
                    if (candidate.getType() == net.minecraft.world.entity.Entity.RemovalReason.class) {
                        candidate.setAccessible(true);
                        field = candidate;
                        break;
                    }
                }
                ENTITY_REMOVAL_REASON_FIELD = field;
            }
            if (field != null) {
                field.set(entity, null);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Reads the effective per-hit damage cap used by the target when one is
     * exposed by the target/mod. Minecraft itself has no common damage-cap API,
     * so this deliberately only accepts known cap-shaped methods/fields.
     */
    public static float getTargetDamageLimit(LivingEntity target) {
        if (target == null) return Float.POSITIVE_INFINITY;
        if (target instanceof Player player && StarCoronaCurios.hasSoulHeart(player)) return 20.0F;
        // 灵魂护盾：护盾值本身就是本 tick 的可承受上限。
        // 与上一行「灵魂之心 20 点」同一语义 —— 都是「玩家身上有额外血条」。
        // 这直接决定 finishUndefinedAttack 的追击判定：
        // 只要这一击把上限打满（actual >= limit），就不会再追加追击。
        if (target instanceof Player player && weapon.armor.SoulArmorEvents.hasShield(player)) {
            return weapon.armor.SoulArmorEvents.currentShield(player);
        }
        if (target instanceof WitherBoss wither && isUndefinedWither(wither)) {
            return WitherTitleConfig.hurtLimit();
        }

        // 上限探测一律按「方法的形状 / 字段的形状」做，不再看目标的类名：
        // 探测不到（+∞）时上游用行为比对（实际掉血 vs 应伤害）判定是否被夹，结论相同。
        Float methodLimit = readLimitMethod(target, target.getClass());
        if (methodLimit != null) return methodLimit;
        try {
            Object data = target.getEntityData();
            methodLimit = readLimitMethod(data, data.getClass());
            if (methodLimit != null) return methodLimit;
            Float fieldLimit = readLimitField(data, data.getClass());
            if (fieldLimit != null) return fieldLimit;
        } catch (Throwable ignored) {
        }
        Float fieldLimit = readLimitField(target, target.getClass());
        return fieldLimit != null ? fieldLimit : Float.POSITIVE_INFINITY;
    }

    private static Float readLimitMethod(Object instance, Class<?> type) {
        String[] names = {"getMaxDamagePertick", "getMaxDamagePerTick", "getDamageCap",
                "getMaxDamageTaken", "getHurtLimit", "getDamageLimit"};
        for (Class<?> clazz = type; clazz != null && clazz != Object.class; clazz = clazz.getSuperclass()) {
            for (String name : names) {
                try {
                    Method method = clazz.getDeclaredMethod(name);
                    method.setAccessible(true);
                    if (method.getParameterCount() != 0 || method.getReturnType() == void.class) continue;
                    Float value = asFiniteLimit(method.invoke(instance));
                    if (value != null) return value;
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static Float readLimitField(Object instance, Class<?> type) {
        String[] names = {"maxDamageTaken", "damageCap", "maxDamagePertick", "maxDamagePerTick",
                "hurtLimit", "damageLimit", "maxHurtDamage", "damageThreshold", "damageBudget"};
        for (Class<?> clazz = type; clazz != null && clazz != Object.class; clazz = clazz.getSuperclass()) {
            for (String name : names) {
                try {
                    Field field = clazz.getDeclaredField(name);
                    if (Modifier.isStatic(field.getModifiers())) continue;
                    field.setAccessible(true);
                    Float value = asFiniteLimit(field.get(instance));
                    if (value != null) return value;
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static Float asFiniteLimit(Object value) {
        if (!(value instanceof Number number)) return null;
        double amount = number.doubleValue();
        return Double.isFinite(amount) && amount > 0.0D && amount <= 1_000_000.0D
                ? (float) amount : null;
    }

    public static int getTitleId(WitherBoss wither) {
        return wither.getPersistentData().getInt(TITLE_KEY);
    }

    public static boolean hasTitle(WitherBoss wither, int id) {
        return getTitleId(wither) == id;
    }

    public static boolean hasTitle(WitherBoss wither) {
        return getTitleId(wither) >= MIN_TITLE;
    }

    public static void setTitleId(WitherBoss wither, int id) {
        wither.getPersistentData().putInt(TITLE_KEY, id);
    }

    public static Component getTitleName(int id) {
        return Component.translatable(LANG_PREFIX + id).withStyle(ChatFormatting.DARK_RED);
    }

    /**
     * 未定义凋灵血条名的纯文本形态，必须与 getUndefinedDisplayName 的字面文本保持一致。
     * 客户端血条识别（UndefinedWitherBossBar）与外部 mod 血条守卫
     * 血条渲染共用这一处判定。
     */
    public static final String UNDEFINED_BAR_TEXT = "?凋灵?";

    /** 这管血条是不是未定义凋灵的（按显示名文本判定） */
    public static boolean isUndefinedBarName(Component name) {
        return name != null && UNDEFINED_BAR_TEXT.equals(name.getString());
    }

    /**
     * 未定义凋灵动态流动渐变存活名 "?凋灵?"。
     * getDisplayName 拦截（EntityGetDisplayNameMixin）与 BOSS 血条每 tick 更新共用。
     */
    public static MutableComponent getUndefinedDisplayName() {
        Style fontStyle = Style.EMPTY.withBold(true).withItalic(false);
        long tick = System.currentTimeMillis() / 50; // 速度加倍

        // "?凋灵?" 共 4 个字符，位置 0 和 3 固定白色，1-2 为"凋灵"部分流动渐变
        MutableComponent result = Component.literal("");
        String text = UNDEFINED_BAR_TEXT;
        int n = 2; // "凋灵"共 2 个字符
        for (int i = 0; i < text.length(); i++) {
            if (i == 0 || i == 3) {
                result.append(Component.literal(String.valueOf(text.charAt(i)))
                        .withStyle(fontStyle.withColor(0xFFFFFF)));
            } else {
                int j = i - 1;
                float t = ((tick + j * (20 / n)) % 20) / 20.0f;
                int color = gradient4Color(t);
                result.append(Component.literal(String.valueOf(text.charAt(i)))
                        .withStyle(fontStyle.withColor(color)));
            }
        }
        return result;
    }

    /** 渐变颜色: #07C0F2 -> #4CE2F2 -> #B9E8EB -> #707CE3 循环插值 */
    public static int gradient4Color(float t) {
        int c1 = 0x07C0F2, c2 = 0x4CE2F2, c3 = 0xB9E8EB, c4 = 0x707CE3;
        if (t < 1.0f / 4.0f) return lerpColor(c1, c2, t * 4.0f);
        if (t < 2.0f / 4.0f) return lerpColor(c2, c3, (t - 1.0f / 4.0f) * 4.0f);
        if (t < 3.0f / 4.0f) return lerpColor(c3, c4, (t - 2.0f / 4.0f) * 4.0f);
        return lerpColor(c4, c1, (t - 3.0f / 4.0f) * 4.0f);
    }

    public static Component getFullDisplayName(int id) {
        return Component.translatable("entity.minecraft.wither").append("·").append(getTitleName(id));
    }

    public static boolean isHurtDefendActive(WitherBoss wither) {
        return HURT_DEFEND.getOrDefault(wither.getUUID(), 0) > 0;
    }

    /**
     * 窗口是否进入"硬拦"阶段：激活当 tick 放行（同 tick 多段伤害，例如
     * 预打击 + 主攻击——由每 tick 预算统一分摊，不做来源判断），之后的 tick 才拦截一切扣血。
     */
    public static boolean isHurtDefendBlocking(WitherBoss wither) {
        if (!isHurtDefendActive(wither)) return false;
        Long start = HURT_DEFEND_START_TICK.get(wither.getUUID());
        return start == null || wither.level().getGameTime() > start;
    }

    public static void activateHurtDefend(WitherBoss wither) {
        if (wither.level().isClientSide) return;
        HURT_DEFEND.put(wither.getUUID(), WitherTitleConfig.hurtDefendTicks());
        HURT_DEFEND_START_TICK.put(wither.getUUID(), wither.level().getGameTime());
    }

    /** 本 tick 剩余外来伤害预算：同 tick 多段伤害共享 UNDEFINED_DAMAGE_CAP，先到先得 */
    public static float getRemainingTickBudget(WitherBoss wither) {
        Long tick = TICK_BUDGET_TICK.get(wither.getUUID());
        if (tick == null || tick != wither.level().getGameTime()) return WitherTitleConfig.hurtLimit();
        return TICK_BUDGET_LEFT.getOrDefault(wither.getUUID(), WitherTitleConfig.hurtLimit());
    }

    public static void consumeTickBudget(WitherBoss wither, float amount) {
        if (amount <= 0.0F) return;
        TICK_BUDGET_TICK.put(wither.getUUID(), wither.level().getGameTime());
        float left = getRemainingTickBudget(wither) - amount;
        TICK_BUDGET_LEFT.put(wither.getUUID(), Math.max(0.0F, left));
    }

    public static void tickHurtDefend(WitherBoss wither) {
        HURT_DEFEND.computeIfPresent(wither.getUUID(), (k, v) -> v <= 1 ? null : v - 1);
    }

    public static void clearHurtDefend(WitherBoss wither) {
        HURT_DEFEND.remove(wither.getUUID());
        HURT_DEFEND_START_TICK.remove(wither.getUUID());
        TICK_BUDGET_LEFT.remove(wither.getUUID());
        TICK_BUDGET_TICK.remove(wither.getUUID());
    }

    // ==================== 绝对无敌帧：任意 30 tick 内累计伤害 ≤ hurtLimit ====================
    // 不看伤害来源、不看写入路径：只认"真血(hidden)在窗口里掉了多少"。
    // 外部写入可能绕过 setHealth → SynchedEntityData.set 直写 DataItem，
    // 再反射写字段，数据层混入看不到；而真血账本无论谁写都要对账，所以这里才是最终闸门。

    /** 绝对无敌帧长度（tick） */
    public static final int DAMAGE_WINDOW_TICKS = 30;

    /** 窗口起点 gameTime */
    private static final Map<UUID, Long> DAMAGE_WINDOW_START = new HashMap<>();
    /** 窗口起点的真血：本窗口最低只能到 base - hurtLimit */
    private static final Map<UUID, Float> DAMAGE_WINDOW_BASE = new HashMap<>();

    /**
     * 把真血夹进当前 30 tick 窗口的下限，并同步显示血量。
     *
     * @return 钳制后的真血（没超限时等于当前真血）
     */
    public static float enforceDamageWindow(WitherBoss wither) {
        if (wither == null || wither.level().isClientSide) return 0.0F;
        float hidden = getHiddenHp(wither);
        float floored = WINDOW_REWRITE.get() ? hidden : applyWindowFloor(wither, hidden);
        if (floored > hidden + 0.01F) {
            WINDOW_REWRITE.set(true);
            HIDDEN_BYPASS.set(true);
            try {
                setHiddenHp(wither, floored);
            } finally {
                WINDOW_REWRITE.set(false);
                HIDDEN_BYPASS.set(false);
            }
            restoreDisplayHealth(wither, floored);
        }
        return getHiddenHp(wither);
    }

    /** 正在执行窗口回填，避免 setHiddenHp 递归钳制 */
    private static final ThreadLocal<Boolean> WINDOW_REWRITE = ThreadLocal.withInitial(() -> Boolean.FALSE);

    /** 初始化/读档恢复真血：允许任意数值写入，不受窗口与"禁止外部抬高"约束 */
    private static final ThreadLocal<Boolean> HIDDEN_BYPASS = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static final Map<UUID, Long> RAISE_LOG_TICK = new HashMap<>();

    private static void logForeignRaise(WitherBoss wither, float previous, float requested) {
        long now = wither.level().getGameTime();
        Long last = RAISE_LOG_TICK.get(wither.getUUID());
        if (last != null && now - last < 40L) return;
        RAISE_LOG_TICK.put(wither.getUUID(), now);
        LOGGER.warn("[wither-guard] foreign health raise ignored: {} -> {}", previous, requested);
    }

    private static final org.slf4j.Logger LOGGER =
            org.slf4j.LoggerFactory.getLogger("UndefinedWitherGuard");

    /** 每个实体一条/20 tick 的钳制日志，避免刷屏 */
    private static final Map<UUID, Long> WINDOW_LOG_TICK = new HashMap<>();

    /**
     * 窗口下限（真正在"写入点"生效的那道闸）。
     *
     * <p>不是 tick 末对账：任何一次 {@link #setHiddenHp} 想把真血写到 base - allowance 以下，
     * 在写入前就被抬回下限。所以哪怕一 tick 内被打 100 次，真血也只会掉一个窗口的量。
     *
     * <p>豁免：
     * <ul>
     *   <li>本 mod 自己的移除/尾杀收尾流程（{@link #isSelfRemovalAllowed()}）——不钳、不记账；</li>
     *   <li>本 mod 的灵魂直写（{@link #isOwnDirectWrite()}）——绿灯：整发落地，
     *       并把窗口基准同步下移同样的量。只放行不下移的话，tick 末的
     *       {@link #enforceDamageWindow} 会按旧基准把真血拉回下限，同一 tick 内
     *       「先掉几百、再弹回来」，BOSS 血条就在「残血 ↔ 大半管」之间来回跳。
     *       基准下移后，外部伤害在本窗口的额度（hurtLimit × 适应系数）不变。</li>
     * </ul>
     */
    private static float applyWindowFloor(WitherBoss wither, float requested) {
        if (wither == null || wither.level().isClientSide) return requested;
        // 只豁免自家收尾流程。尾杀阶段曾经也豁免，
        // 结果是一旦误触尾杀，闸门就永久关闭 —— 血量直接负数还死不了。
        if (isSelfRemovalAllowed()) return requested;

        UUID id = wither.getUUID();
        long now = wither.level().getGameTime();
        // 写入前的真血——窗口换新时用它当基准，绝不能用"这次请求值"，
        // 否则一发巨量写入只要落在窗口第一 tick 就会整发通过（读档/召唤瞬间就是这么被清空的）。
        float previous = getHiddenHp(wither);
        Long start = DAMAGE_WINDOW_START.get(id);
        if (start == null || now - start >= DAMAGE_WINDOW_TICKS) {
            DAMAGE_WINDOW_START.put(id, now);
            DAMAGE_WINDOW_BASE.put(id, previous);
        }

        float base = Math.max(DAMAGE_WINDOW_BASE.getOrDefault(id, previous), previous);
        if (isOwnDirectWrite() && requested < previous) {
            // 自家灵魂伤害绿灯：本发全额生效，窗口基准跟着下移，tick 末对账不会再弹回
            DAMAGE_WINDOW_BASE.put(id, Math.max(0.0F, base - (previous - requested)));
            return requested;
        }
        if (requested > base) {
            // 外部把真血"写高"一律不采信：外部的血量偏移 会让它以为自己血量更高，
            // 照着写回来就等于给它一次免费回血，之后每发又能从抬高的基准往下削。
            // 只有正规 hurt/heal、本 mod 自己的写入、以及初始化/读档恢复可以抬高。
            if (!isLegitWrite() && !isOwnDirectWrite() && !HIDDEN_BYPASS.get()) {
                logForeignRaise(wither, previous, requested);
                return base;
            }
            DAMAGE_WINDOW_BASE.put(id, requested);
            return requested;
        }

        float allowance = WitherTitleConfig.hurtLimit() * getWriteAdaptFactor(wither);
        float floor = Math.max(0.0F, base - allowance);
        if (requested >= floor - 0.01F) return requested;

        logWindowBlock(wither, requested, floor);
        return floor;
    }

    private static void logWindowBlock(WitherBoss wither, float requested, float floor) {
        long now = wither.level().getGameTime();
        Long last = WINDOW_LOG_TICK.get(wither.getUUID());
        if (last != null && now - last < 20L) return;
        WINDOW_LOG_TICK.put(wither.getUUID(), now);
        String caller = "?";
        for (StackTraceElement frame : new Throwable().getStackTrace()) {
            String cls = frame.getClassName();
            // 跳过本类自己的包装层，直接指到真正发起写入的那一方
            if (cls.startsWith("wither_title.WitherTitleHelper")) continue;
            if (cls.startsWith("wither_title.") || cls.startsWith("com.enchantmentSkill.")
                    || cls.startsWith("net.minecraft.")) {
                caller = cls + "." + frame.getMethodName();
                break;
            }
        }
        LOGGER.warn("[wither-guard] 30t floor held: requested {} -> {} (legit={} own={} caller={})",
                requested, floor, isLegitWrite(), isOwnDirectWrite(), caller);
    }

    /** 是否处于尾杀（锁血）阶段 */
    public static boolean isFinalSkill(WitherBoss wither) {
        if (wither == null) return false;
        try {
            return Boolean.TRUE.equals(wither.getEntityData().get(UNDEFINED_FINAL_SKILL));
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 撤销"误触的尾杀"：真血还在，却被标成了尾杀。
     * 这会让闸门被豁免、实体长期倒地发红且打不死，必须复位。
     */
    public static void clearSpuriousFinalSkill(WitherBoss wither) {
        if (wither == null) return;
        try {
            wither.getEntityData().set(UNDEFINED_FINAL_SKILL, false);
            wither.getEntityData().set(UNDEFINED_DEATH_TIME, UNDEFINED_FINAL_TOTAL_TICKS);
        } catch (Throwable ignored) {
        }
        try {
            wither.getPersistentData().putBoolean(UNDEFINED_FINAL_SKILL_NBT_KEY, false);
        } catch (Throwable ignored) {
        }
    }

    /** 清掉窗口账本（实体离世/重新初始化时调用） */
    public static void clearDamageWindow(WitherBoss wither) {
        if (wither == null) return;
        DAMAGE_WINDOW_START.remove(wither.getUUID());
        DAMAGE_WINDOW_BASE.remove(wither.getUUID());
    }

    /** 仅当最内层帧是已接受的正规写入/hurt 时才放行（外层接受不能借给内层被拒绝的嵌套 hurt）。 */
    public static boolean isLegitWrite() {
        Deque<LegitWriteFrame> stack = LEGIT_WRITE_STACK.get();
        return !stack.isEmpty() && stack.peekLast().accepted;
    }

    /** 是否存在任何活动帧（调试/诊断用）。 */
    public static int legitWriteDepth() {
        return LEGIT_WRITE_STACK.get().size();
    }

    /** 正规写入帧（heal()/本 mod 的合法 setHealth 等）：无条件放行，压栈 TRUE。 */
    public static void beginLegitWrite() {
        Deque<LegitWriteFrame> stack = LEGIT_WRITE_STACK.get();
        stack.addLast(new LegitWriteFrame(true, serverTick()));
    }

    public static void endLegitWrite() {
        Deque<LegitWriteFrame> stack = LEGIT_WRITE_STACK.get();
        if (stack.isEmpty()) {
            LEGIT_WRITE_STACK.remove();
            return;
        }
        // 正常配对：heal() 帧 / 本 mod 合法写入帧都在栈顶压 TRUE；若栈顶不是 TRUE
        // （异常/第三方栈错配），只移除最近的 TRUE 帧，绝不误弹 hurt 的接受/拒绝帧。
        if (stack.peekLast().accepted) {
            stack.pollLast();
        } else {
            Iterator<LegitWriteFrame> it = stack.descendingIterator();
            while (it.hasNext()) {
                if (it.next().accepted) {
                    it.remove();
                    break;
                }
            }
        }
        if (stack.isEmpty()) LEGIT_WRITE_STACK.remove();
    }

    /** 已接受/被拒绝的 hurt() 帧压栈；被拒绝的帧压 FALSE，屏蔽外层正规标记直到本帧结束。 */
    private static void pushLegitWriteFrame(boolean accepted) {
        LEGIT_WRITE_STACK.get().addLast(new LegitWriteFrame(accepted, serverTick()));
    }

    private static void popLegitWriteFrame() {
        Deque<LegitWriteFrame> stack = LEGIT_WRITE_STACK.get();
        if (!stack.isEmpty()) stack.pollLast();
        if (stack.isEmpty()) LEGIT_WRITE_STACK.remove();
    }

    /**
     * tick 边界安全复位：第三方监听器在 hurt() 内抛出未捕获异常时，RETURN 注入不会执行，
     * 线程局部栈会遗留已接受帧（下一 tick 的外部直写会被误判为正规）。只在没有活动帧时清。
     */
    private static final Map<Long, Long> STALE_STACK_LOG_TICK = new HashMap<>();

    public static void resetLegitWriteStackIfIdle() {
        Deque<LegitWriteFrame> stack = LEGIT_WRITE_STACK.get();
        if (stack.isEmpty()) return;
        long now = serverTick();
        boolean stale = now < 0L;
        if (!stale) {
            for (LegitWriteFrame frame : stack) {
                if (frame.pushTick >= 0L && frame.pushTick < now) { stale = true; break; }
            }
        }
        if (!stale) return;
        int dropped = stack.size();
        LEGIT_WRITE_STACK.remove();
        Long last = STALE_STACK_LOG_TICK.get(0L);
        if (last == null || now < 0L || now - last >= 40L) {
            STALE_STACK_LOG_TICK.put(0L, now);
            LOGGER.warn("[wither-guard] stale legit-write frames reset: count={} tick={}", dropped, now);
        }
    }

    /** 本线程栈顶帧是否仍处于已接受的 hurt/heal 帧内（供 tick 边界判断能否清理）。 */
    public static boolean isInLegitWriteFrame() {
        return !LEGIT_WRITE_STACK.get().isEmpty();
    }

    public static boolean isDisplaySyncActive() {
        return DISPLAY_SYNC_ACTIVE.get();
    }

    public static boolean isOwnDirectWrite() {
        return Boolean.TRUE.equals(OWN_DIRECT_WRITE.get());
    }

    public static void beginOwnDirectWrite() {
        OWN_DIRECT_WRITE.set(true);
    }

    public static void endOwnDirectWrite() {
        OWN_DIRECT_WRITE.remove();
    }

    public static void initHiddenHp(WitherBoss wither, float health) {
        if (wither.level().isClientSide) return;
        HIDDEN_BYPASS.set(true);
        try {
            setHiddenHp(wither, health);
        } finally {
            HIDDEN_BYPASS.set(false);
        }
        clearDamageWindow(wither);
    }

    /** 真血持久化键：读档/区块重载后不能再用 DATA_HEALTH（那是镜像，可能已经是 0.3999 的假血） */
    private static final String HIDDEN_HP_KEY = "malice_hidden_hp";

    /** NBT 里存过的真血；没有则返回 null */
    public static Float storedHiddenHp(WitherBoss wither) {
        if (wither == null) return null;
        try {
            net.minecraft.nbt.CompoundTag tag = wither.getPersistentData();
            if (tag.contains(HIDDEN_HP_KEY)) return tag.getFloat(HIDDEN_HP_KEY);
        } catch (Throwable ignored) {
        }
        return null;
    }

    static float peekHiddenHp(WitherBoss wither) {
        return HIDDEN_HP.getOrDefault(wither.getUUID(), Float.NaN);
    }

    public static float getHiddenHp(WitherBoss wither) {
        Float hidden = HIDDEN_HP.get(wither.getUUID());
        if (hidden != null) return hidden;
        if (!wither.level().isClientSide && nativeLedgerActive()) {
            UUID id = wither.getUUID();
            float[] value = new float[1];
            if (GuardNative.ledgerReadonlyReverse(id.getMostSignificantBits(), id.getLeastSignificantBits(), value) == 1
                    && Float.isFinite(value[0])) {
                setHiddenHpFromNative(wither, value[0]);
                return value[0];
            }
        }
        Float stored = storedHiddenHp(wither);
        float fallback = wither.getMaxHealth();
        if (stored != null) {
            fallback = stored;
        } else {
            try {
                fallback = wither.getEntityData().get(com.enchantmentSkill.mixin.LivingEntityAccessor.shatter$getDataHealthId());
            } catch (Throwable ignored) {
            }
        }
        if (!wither.level().isClientSide) {
            HIDDEN_HP.put(wither.getUUID(), clampHidden(wither, fallback));
            putNativeLedger(wither, clampHidden(wither, fallback));
        }
        return fallback;
    }

    /** Native-authority rollback: replace Java mirror without re-triggering player-facing adaptation. */
    public static void setHiddenHpFromNative(WitherBoss wither, float health) {
        if (wither == null || wither.level().isClientSide) return;
        if (!Float.isFinite(health)) return;
        float clamped = clampHidden(wither, health);
        HIDDEN_HP.put(wither.getUUID(), clamped);
        try { wither.getPersistentData().putFloat(HIDDEN_HP_KEY, clamped); } catch (Throwable ignored) {
        }
    }

    public static void setHiddenHp(WitherBoss wither, float health) {
        if (wither == null || wither.level().isClientSide) return;
        float clamped = clampHidden(wither, health);
        // 写入点闸门：任何路径（直写、反射、自家钩子）在真血落地前都被 30 tick 窗口钳一次
        if (!WINDOW_REWRITE.get()) clamped = applyWindowFloor(wither, clamped);
        HIDDEN_HP.put(wither.getUUID(), clamped);
        putNativeLedger(wither, clamped);
        // 同步落 NBT：读档/重载时真血不跟着镜像血走
        try {
            wither.getPersistentData().putFloat(HIDDEN_HP_KEY, clamped);
        } catch (Throwable ignored) {
        }
    }

    public static void applyHiddenDamage(WitherBoss wither, float amount) {
        if (amount <= 0.0F) return;
        setHiddenHp(wither, getHiddenHp(wither) - amount);
        // 改血适应计数只认"外部直写真的扣到了真血"：自家灵魂伤害/正规 hurt 路径不计
        if (!isLegitWrite() && !isOwnDirectWrite()) {
            long now = wither.level().getGameTime();
            Long last = WRITE_ADAPT_TICK.get(wither.getUUID());
            if (last == null || last != now) {
                noteIllicitWriteHit(wither);
                WRITE_ADAPT_TICK.put(wither.getUUID(), now);
            }
        }
    }

    public static void applyHiddenHeal(WitherBoss wither, float amount) {
        if (amount <= 0.0F) return;
        setHiddenHp(wither, getHiddenHp(wither) + amount);
    }

    public static float getWriteAdaptFactor(WitherBoss wither) {
        int stage = WRITE_ADAPT_STAGE.getOrDefault(wither.getUUID(), 0);
        if (stage < 0) stage = 0;
        if (stage >= WRITE_ADAPT_FACTORS.length) return WRITE_ADAPT_FACTORS[WRITE_ADAPT_FACTORS.length - 1];
        return WRITE_ADAPT_FACTORS[stage];
    }

    private static final Map<UUID, Long> ILLICIT_ATTEMPT_COUNT = new HashMap<>();
    private static final Map<UUID, Long> ILLICIT_ATTEMPT_LOG = new HashMap<>();

    private static final java.util.Set<UUID> ILLICIT_ATTEMPT_SEEN_THIS_TICK =
            java.util.Collections.newSetFromMap(new HashMap<>());

    public static void noteIllicitWriteAttempt(WitherBoss wither, float drop) {
        if (wither == null || wither.level().isClientSide) return;
        UUID id = wither.getUUID();
        ILLICIT_ATTEMPT_SEEN_THIS_TICK.add(id);
        ILLICIT_ATTEMPT_COUNT.merge(id, 1L, Long::sum);
        long now = wither.level().getGameTime();
        Long last = ILLICIT_ATTEMPT_LOG.get(id);
        if (last == null || now - last >= 40L) {
            ILLICIT_ATTEMPT_LOG.put(id, now);
            LOGGER.warn("[wither-guard] blocked illicit health drop uuid={} drop={} attempts={}",
                    id, drop, ILLICIT_ATTEMPT_COUNT.get(id));
        }
    }

    public static void noteIllicitWriteHit(WitherBoss wither) {
        if (wither.level().isClientSide) return;
        WRITE_ADAPT_STAGE.merge(wither.getUUID(), 1, Integer::sum);
    }

    /**
     * 改血/直写：先套旧版每 tick 20 点预算 + 30 tick 无敌，再按适应系数扣隐藏真血，最后把 DATA_HEALTH 改回真血。
     * 同一 gameTime 只适应一次（setHealth 与 VarHandle 常成对出现）。
     * 本 mod 灵魂伤害/纯粹恶意直写绿灯：不进预算与改血适应，30 tick 窗口放行（见 applyWindowFloor）。
     */
    public static float applyIllicitWriteAndRestore(WitherBoss wither, float illicitDrop) {
        if (illicitDrop > 0.0F) {
            if (isOwnDirectWrite()) {
                applyHiddenDamage(wither, illicitDrop);
            } else if (WitherTitleConfig.antiCheatMode()) {
                noteIllicitWriteAttempt(wither, illicitDrop);
            } else if (isHurtDefendBlocking(wither)) {
                restoreDisplayHealth(wither, getHiddenHp(wither));
                return getHiddenHp(wither);
            } else {
                float allowed = Math.min(illicitDrop, getRemainingTickBudget(wither));
                if (allowed > 0.0F) {
                    applyHiddenDamage(wither, allowed * getWriteAdaptFactor(wither));
                    consumeTickBudget(wither, allowed);
                    activateHurtDefend(wither);
                }
            }
        }
        float hidden = getHiddenHp(wither);
        restoreDisplayHealth(wither, hidden);
        return hidden;
    }

    public static void restoreDisplayHealth(WitherBoss wither, float hidden) {
        if (wither.level().isClientSide) return;
        DISPLAY_SYNC_ACTIVE.set(true);
        try {
            wither.getEntityData().set(
                    com.enchantmentSkill.mixin.LivingEntityAccessor.shatter$getDataHealthId(), hidden);
        } catch (Throwable ignored) {
        } finally {
            DISPLAY_SYNC_ACTIVE.remove();
        }
    }

    // ===== 每 tick 血量账本：对抗绕过 setHealth()/SynchedEntityData.set() 的直写 =====
    // 直接修改同步数据槽时，常规受击回调可能缺失。
    //   setHealth() → getTrueHealth 校验 → DataItem.setValue 直写 → 全数据槽 → 反射写字段 → 反射调 setHealth
    // 这套升级链会绕过数据层混入，只有"tick 快照 + tick 末对账"能兜住。

    private static final Map<UUID, Float> TICK_HEALTH_LEDGER = new HashMap<>();

    /** 直接读数据槽原始血量，绕开 getHealth() 的伪血量拦截 */
    public static float rawHealth(WitherBoss wither) {
        try {
            return wither.getEntityData().get(
                    com.enchantmentSkill.mixin.LivingEntityAccessor.shatter$getDataHealthId());
        } catch (Throwable t) {
            return wither.getHealth();
        }
    }

    /** tick 开始：记下这一 tick 的"应有血量" */
    public static void snapshotTickHealth(WitherBoss wither) {
        if (wither == null || wither.level().isClientSide) return;
        TICK_HEALTH_LEDGER.put(wither.getUUID(), rawHealth(wither));
        LEDGER_TICK_SNAPSHOT.put(wither.getUUID(), wither.level().getGameTime());
        LEGIT_WRITE_SEEN_TICK.remove(wither.getUUID());
        EXPECTED_RAW_THIS_TICK.remove(wither.getUUID());
        RUNTIME_WRITE_THIS_TICK.remove(wither.getUUID());
        ILLICIT_ATTEMPT_SEEN_THIS_TICK.remove(wither.getUUID());
    }

    /** 本 tick 的应有血量（没有账本时退回当前真实血量） */
    public static float referenceTickHealth(WitherBoss wither) {
        if (wither == null) return 0.0F;
        Float ledger = TICK_HEALTH_LEDGER.get(wither.getUUID());
        return ledger != null ? ledger : rawHealth(wither);
    }

    /**
     * tick 末对账：单 tick 合法掉落不可能超过 hurtLimit（20），
     * 超出的部分必然是外部直写 → 交给统一闸门（预算/适应/无敌/隐藏血）处理并回滚显示血量。
     */
    public static void reconcileTickHealth(WitherBoss wither) {
        if (wither == null || wither.level().isClientSide) return;
        UUID id = wither.getUUID();
        Float expectedObj = TICK_HEALTH_LEDGER.get(id);
        if (expectedObj == null) return;
        float raw = rawHealth(wither);
        float drop = expectedObj - raw;
        if (isDisplaySyncActive() || isFinalSkill(wither)) {
            TICK_HEALTH_LEDGER.put(id, raw);
            return;
        }
        float hidden = getHiddenHp(wither);
        if (drop > WitherTitleConfig.hurtLimit() + 0.5F) {
            applyIllicitWriteAndRestore(wither, drop);
        } else if (!isOwnDirectWrite() && !HIDDEN_BYPASS.get() && raw < hidden - 0.001F) {
            float expectedRaw = expectedRawHealthThisTick(id, expectedObj);
            if (raw < expectedRaw - 0.001F) {
                if (!wasIllicitAttemptThisTick(id)) noteIllicitWriteAttempt(wither, expectedRaw - raw);
                restoreDisplayHealth(wither, hidden);
            }
        }
        float reconciled = rawHealth(wither);
        TICK_HEALTH_LEDGER.put(id, reconciled);
        RUNTIME_WRITE_THIS_TICK.remove(id);
        ILLICIT_ATTEMPT_SEEN_THIS_TICK.remove(id);
        EXPECTED_RAW_THIS_TICK.remove(id);
    }

    /** 由 heal() 帧或已接受的 hurt() 帧内的正规写入标记：本 tick 出现过合法血量写入。 */
    private static final Map<UUID, Long> LEGIT_WRITE_SEEN_TICK = new HashMap<>();
    private static final Map<UUID, Float> EXPECTED_RAW_THIS_TICK = new HashMap<>();

    public static void noteLegitHealthSettlement(WitherBoss wither) {
        if (wither == null || wither.level().isClientSide) return;
        EXPECTED_RAW_THIS_TICK.put(wither.getUUID(), rawHealth(wither));
    }

    private static float expectedRawHealthThisTick(UUID id, float fallback) {
        Float v = EXPECTED_RAW_THIS_TICK.get(id);
        return v != null ? v : fallback;
    }

    private static boolean legitHealthWriteSeen(UUID id) {
        Long seen = LEGIT_WRITE_SEEN_TICK.get(id);
        return seen != null && seen == LEDGER_TICK_SNAPSHOT.getOrDefault(id, Long.MIN_VALUE);
    }

    /** tick 起点 snapshot 时记录 gameTime，与 LEGIT_WRITE_SEEN_TICK 比对。 */
    private static final Map<UUID, Long> LEDGER_TICK_SNAPSHOT = new HashMap<>();

    /** 已接受 hurt() 帧进入时调用：该帧内后续的合法 20 点结算可在 tick 末被识别。 */
    public static void markLegitHealthWrite(WitherBoss wither) {
        if (wither == null) return;
        LEGIT_WRITE_SEEN_TICK.put(wither.getUUID(), wither.level().getGameTime());
    }

    /** heal() 帧进入时调用：合法回血会让显示槽高于隐藏血，不参与 tick 末“小掉落”判定。 */
    public static void markLegitHealWrite(WitherBoss wither) {
        if (wither == null) return;
        LEGIT_WRITE_SEEN_TICK.remove(wither.getUUID());
    }

    /** 数据层本 tick 是否观察到过一次（合法或非法）写入点调用；用于区分“显示同步”与“漏网直写”。 */
    private static final java.util.Set<UUID> RUNTIME_WRITE_THIS_TICK = java.util.Collections.newSetFromMap(new HashMap<>());

    public static void noteDataLayerWriteSeen(WitherBoss wither) {
        if (wither != null) RUNTIME_WRITE_THIS_TICK.add(wither.getUUID());
    }

    public static boolean dataLayerWriteSeenThisTick(WitherBoss wither) {
        return wither != null && RUNTIME_WRITE_THIS_TICK.contains(wither.getUUID());
    }

    private static boolean wasIllicitAttemptThisTick(UUID id) {
        return ILLICIT_ATTEMPT_SEEN_THIS_TICK.contains(id);
    }

    private static final Map<UUID, Long> SUSPICIOUS_HURT_LOG = new HashMap<>();

    /** 可疑命令/非法写入驱动的 hurt 尝试：40 tick 限频告警（常规环境伤害不调用）。 */
    public static void logSuspiciousHurtAttempt(WitherBoss wither, DamageSource source, float amount) {
        if (wither == null || wither.level().isClientSide) return;
        UUID id = wither.getUUID();
        long now = wither.level().getGameTime();
        Long last = SUSPICIOUS_HURT_LOG.get(id);
        if (last != null && now - last < 40L) return;
        SUSPICIOUS_HURT_LOG.put(id, now);
        LOGGER.warn("[wither-guard] suspicious non-combat hurt blocked: uuid={} src={} amount={} hidden={}",
                id, source == null ? "null" : source.getMsgId(), amount, getHiddenHp(wither));
    }

    public static void clearTickHealth(WitherBoss wither) {
        if (wither != null) TICK_HEALTH_LEDGER.remove(wither.getUUID());
    }

    // ===== 存活注册表：供"被外部移除 → 复活"泛用巡检使用（不依赖任何具体模组） =====

    // 强引用：外部模组把实体从世界里摘掉后，弱引用会让实体被 GC，
    // 之后连"重新挂回世界"都没机会。这里故意持有强引用（只有未定义凋灵，数量极少），
    // 由 trulyKillUndefinedWither 在自家收尾成功后注销。
    private static final Map<UUID, WitherBoss> LIVE_WITHERS = new ConcurrentHashMap<>();

    /**
     * 传送白名单：只有"玩家/命令方块的传送指令"和本 mod 自己的位移能大跨度移动未定义凋灵。
     * 其余模组（例如把 BOSS 踢到 x=1e9 的抹除逻辑）一律拦在源头。
     */
    private static final StackWalker TELEPORT_WALKER = StackWalker.getInstance();

    /** 当前调用栈是否来自原版指令系统（/kill、/tp、命令方块等） */
    public static boolean isCommandSource() {
        return TELEPORT_WALKER.walk(frames -> frames.anyMatch(
                frame -> frame.getClassName().startsWith("net.minecraft.commands.")));
    }

    public static boolean isTeleportAllowed() {
        return TELEPORT_WALKER.walk(frames -> frames.anyMatch(frame -> {
            String cls = frame.getClassName();
            // 栈始终包含本方法。只认可调用方，不能让守卫自身成为传送许可。
            if (cls.equals(WitherTitleHelper.class.getName())) return false;
            return cls.startsWith("net.minecraft.commands.")
                    || cls.startsWith("net.minecraft.server.network.ServerGamePacketListenerImpl")
                    || cls.startsWith("com.enchantmentSkill.")
                    || cls.startsWith("wither_title.");
        }));
    }

    /** 在实体移动回调中记录已获许可的大跨度位移，避免下一次巡检撤销自有传送。 */
    public static void acceptTeleport(WitherBoss wither, net.minecraft.world.phys.Vec3 pos) {
        setSafePos(wither, pos);
        WitherGuard.acceptTeleport(wither, pos);
        WitherGuardGeneric.forget(wither.getUUID());
    }

    /** 最近一次"正常"坐标：外部把实体扔到 1e9 时，回调里立刻写回这里 */
    private static final Map<UUID, net.minecraft.world.phys.Vec3> SAFE_POS = new HashMap<>();

    /** 客户端"最后一个正常坐标"：对方用自定义包把客户端实体直接写到 1e9 时，用它拉回来 */
    private static final Map<UUID, net.minecraft.world.phys.Vec3> CLIENT_LAST_POS = new HashMap<>();

    public static void setClientLastPos(WitherBoss wither, net.minecraft.world.phys.Vec3 pos) {
        if (wither == null || pos == null) return;
        if (!Double.isFinite(pos.x) || !Double.isFinite(pos.y) || !Double.isFinite(pos.z)) return;
        CLIENT_LAST_POS.put(wither.getUUID(), pos);
    }

    public static net.minecraft.world.phys.Vec3 getClientLastPos(WitherBoss wither) {
        return wither == null ? null : CLIENT_LAST_POS.get(wither.getUUID());
    }

    private static final String SAFE_X = "malice_safe_x";
    private static final String SAFE_Y = "malice_safe_y";
    private static final String SAFE_Z = "malice_safe_z";

    public static void setSafePos(WitherBoss wither, net.minecraft.world.phys.Vec3 pos) {
        if (wither == null || pos == null) return;
        if (!Double.isFinite(pos.x) || !Double.isFinite(pos.y) || !Double.isFinite(pos.z)) return;
        SAFE_POS.put(wither.getUUID(), pos);
        // 同时写进实体 NBT：读档后如果坐标已经是 NaN，还能找回最后的安全位置
        net.minecraft.nbt.CompoundTag tag = wither.getPersistentData();
        tag.putDouble(SAFE_X, pos.x);
        tag.putDouble(SAFE_Y, pos.y);
        tag.putDouble(SAFE_Z, pos.z);
    }

    public static net.minecraft.world.phys.Vec3 getSafePos(WitherBoss wither) {
        if (wither == null) return null;
        net.minecraft.world.phys.Vec3 cached = SAFE_POS.get(wither.getUUID());
        if (cached != null) return cached;
        net.minecraft.nbt.CompoundTag tag = wither.getPersistentData();
        if (!tag.contains(SAFE_X)) return null;
        net.minecraft.world.phys.Vec3 restored = new net.minecraft.world.phys.Vec3(
                tag.getDouble(SAFE_X), tag.getDouble(SAFE_Y), tag.getDouble(SAFE_Z));
        if (!Double.isFinite(restored.x) || !Double.isFinite(restored.y) || !Double.isFinite(restored.z)) {
            return null;
        }
        SAFE_POS.put(wither.getUUID(), restored);
        return restored;
    }

    /** 复活中的凋灵：重新入世时走 resync（保留血量/AI），不要走 setup（重置满血） */
    private static final java.util.Set<UUID> RESURRECTING = new java.util.HashSet<>();

    public static void beginResurrect(WitherBoss wither) {
        if (wither != null) RESURRECTING.add(wither.getUUID());
    }

    public static void endResurrect(WitherBoss wither) {
        if (wither != null) RESURRECTING.remove(wither.getUUID());
    }

    public static boolean isResurrecting(WitherBoss wither) {
        return wither != null && RESURRECTING.contains(wither.getUUID());
    }

    public static void registerLiveWither(WitherBoss wither) {
        if (wither == null || wither.level().isClientSide) return;
        WitherBoss old = LIVE_WITHERS.put(wither.getUUID(), wither);
        if (nativeLedgerActive()) putNativeLedger(wither, getHiddenHp(wither));
        // 同 UUID 的两个实例会共用同一份血量/窗口账本，互相把对方的数据盖掉，
        // 表现为"血条忽高忽低 + 一发就蒸发"。这里保证同一 UUID 只有一个活实例。
        if (old != null && old != wither && !old.isRemoved()
                && old.level() == wither.level() && old.isAlive()) {
            org.slf4j.LoggerFactory.getLogger("UndefinedWitherGuard").warn(
                    "[wither-guard] duplicate instance discarded: uuid={} oldId={} newId={}",
                    wither.getUUID(), old.getId(), wither.getId());
            old.discard();
        }
    }

    /** 未定义凋灵 tick 自愈：若注册表没有当前实例（或指向已死陈旧实例），补登记。 */
    public static void ensureLiveWitherRegistered(WitherBoss wither) {
        if (wither == null || wither.level().isClientSide) return;
        try {
            WitherBoss live = LIVE_WITHERS.get(wither.getUUID());
            if (live == wither) return;
            if (live != null && live != wither && live.isAlive() && !live.isRemoved()) return;
            registerLiveWither(wither);
        } catch (Throwable ignored) {
        }
    }

    public static void unregisterLiveWither(WitherBoss wither) {
        if (wither == null) return;
        UUID id = wither.getUUID();
        // 同 UUID 的过期实例不能清除新实例的血量或 native 槽。
        if (!LIVE_WITHERS.remove(id, wither)) return;
        clearHiddenHp(wither);
        WitherGuard.forgetInstance(id);
        SAFE_POS.remove(id);
        TICK_HEALTH_LEDGER.remove(id);
        LEGIT_WRITE_SEEN_TICK.remove(id);
        RUNTIME_WRITE_THIS_TICK.remove(id);
        ILLICIT_ATTEMPT_SEEN_THIS_TICK.remove(id);
    }

    /** 当前仍可访问的存活凋灵（强引用注册表，迭代安全） */
    public static List<WitherBoss> liveWithers() {
        List<WitherBoss> out = new ArrayList<>();
        for (WitherBoss w : LIVE_WITHERS.values()) {
            if (w != null) out.add(w);
        }
        return out;
    }

    /** 服务器停止：清空全部存活注册与关联内存态，避免跨世界/重启残留强引用。 */
    public static void clearLiveRegistry() {
        // 账本：服务器停止时把仍登记在 native ledger 的条目全部移除，防止 256 槽跨世界写满。
        java.util.Set<UUID> slots = new java.util.HashSet<>(LIVE_WITHERS.keySet());
        slots.addAll(HIDDEN_HP_MIRROR.keySet());
        for (UUID id : slots) {
            try {
                GuardNative.ledgerRemove(id.getMostSignificantBits(), id.getLeastSignificantBits());
            } catch (Throwable ignored) {
            }
        }
        LIVE_WITHERS.clear();
        HIDDEN_HP.clear();
        HIDDEN_HP_MIRROR.clear();
        WRITE_ADAPT_STAGE.clear();
        WRITE_ADAPT_TICK.clear();
        DAMAGE_WINDOW_START.clear();
        DAMAGE_WINDOW_BASE.clear();
        HURT_DEFEND.clear();
        HURT_DEFEND_START_TICK.clear();
        TICK_BUDGET_LEFT.clear();
        TICK_BUDGET_TICK.clear();
        TICK_HEALTH_LEDGER.clear();
        LEDGER_TICK_SNAPSHOT.clear();
        RUNTIME_WRITE_THIS_TICK.clear();
        ILLICIT_ATTEMPT_SEEN_THIS_TICK.clear();
        LEGIT_WRITE_SEEN_TICK.clear();
        EXPECTED_RAW_THIS_TICK.clear();
        ILLICIT_ATTEMPT_COUNT.clear();
        ILLICIT_ATTEMPT_LOG.clear();
        SUSPICIOUS_HURT_LOG.clear();
        WINDOW_LOG_TICK.clear();
        RAISE_LOG_TICK.clear();
        RESURRECTING.clear();
        SAFE_POS.clear();
        CLIENT_LAST_POS.clear();
        HEAL_SUPPRESSION.clear();
        STALE_STACK_LOG_TICK.clear();
        LEGIT_WRITE_STACK.remove();
    }

    /**
     * 显示血量被外部直写压低（低于隐藏真血）时先还原，
     * 免得后面的 hurt()/die() 拿假血量当致死判定依据。
     */
    public static void repairDisplayHealth(WitherBoss wither) {
        if (wither == null || wither.level().isClientSide) return;
        float hidden = getHiddenHp(wither);
        if (rawHealth(wither) < hidden - 0.5F) {
            restoreDisplayHealth(wither, hidden);
        }
    }



    /** Diagnostic view of the optional native authority; safe when no agent is attached. */
    public static String nativeGuardStatus() {
        try {
            if (!GuardNative.available()) return "absent";
            return "api=" + GuardNative.apiVersion() + " ledger=" + GuardNative.ledgerEnabled()
                    + " classes=" + GuardNative.classLoadCount() + " transforms=" + GuardNative.transformCount()
                    + " rejected=" + GuardNative.rejectedTransformCount();
        } catch (Throwable ignored) { return "unavailable"; }
    }

    static void seedNativeLedger(WitherBoss wither) {
        putNativeLedger(wither, getHiddenHp(wither));
    }

    private static void putNativeLedger(WitherBoss wither, float health) {
        UUID id = wither.getUUID();
        if (!nativeLedgerActive() || LIVE_WITHERS.get(id) != wither || !Float.isFinite(health)) return;
        if (GuardNative.ledgerPut(id.getMostSignificantBits(), id.getLeastSignificantBits(),
                health, Math.max(0.0F, wither.getMaxHealth()))) {
            HIDDEN_HP_MIRROR.put(id, health);
        }
    }

    public static void clearHiddenHp(WitherBoss wither) {
        UUID id = wither.getUUID();
        WitherBoss live = LIVE_WITHERS.get(id);
        if (live != null && live != wither) return;
        HIDDEN_HP.remove(id);
        HIDDEN_HP_MIRROR.remove(id);
        try { GuardNative.ledgerRemove(id.getMostSignificantBits(), id.getLeastSignificantBits()); } catch (Throwable ignored) {}
        WRITE_ADAPT_STAGE.remove(id);
        WRITE_ADAPT_TICK.remove(id);
        DAMAGE_WINDOW_START.remove(id);
        DAMAGE_WINDOW_BASE.remove(id);
    }

    private static float clampHidden(WitherBoss wither, float health) {
        float cap = WitherTitleConfig.maxHealth();
        if (Float.isNaN(health)) return cap;
        // 诺瓦爆发（半血锁定）期间，血量上限临时压到最大生命的一半，
        // 免得演出还没结束就被外部伤害打穿，跳过后半段
        if (WitherPhaseNova.isActive(wither)) {
            return Math.min(wither.getMaxHealth() * 0.5F, cap);
        }
        return Math.max(0.0F, Math.min(health, cap));
    }

    public static void enforceMaxHealth(WitherBoss wither) {
        if (wither.level().isClientSide) return;
        var maxHealth = wither.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH);
        if (maxHealth == null) return;
        double cap = WitherTitleConfig.maxHealth();
        if (maxHealth.getBaseValue() != cap) {
            maxHealth.setBaseValue(cap);
        }
        for (var modifier : new java.util.ArrayList<>(maxHealth.getModifiers())) {
            if (modifier.getAmount() < 0.0D) {
                maxHealth.removeModifier(modifier);
            }
        }
    }

    public static boolean isVanillaWitherSkull(WitherSkull skull) {
        return skull != null && skull.getClass() == WitherSkull.class;
    }

    public static boolean isSeekingSkull(WitherSkull skull) {
        if (isVanillaWitherSkull(skull)) {
            try {
                if (skull.getEntityData().get(SEEKING_SKULL_DATA)) return true;
            } catch (Exception ignored) {
            }
        }
        return skull.getPersistentData().getBoolean(SEEKING_SKULL_KEY);
    }

    public static Entity getSeekingTarget(WitherSkull skull) {
        if (isVanillaWitherSkull(skull)) {
            try {
                int id = skull.getEntityData().get(SEEKING_TARGET_ID);
                if (id > 0) {
                    Entity byId = skull.level().getEntity(id);
                    if (byId != null && byId.isAlive()) return byId;
                }
            } catch (Exception ignored) {
            }
        }
        if (skull.level().isClientSide) return null;
        if (!(skull.level() instanceof ServerLevel serverLevel)) return null;
        if (!skull.getPersistentData().hasUUID(SKULL_TARGET_KEY)) return null;
        Entity byUuid = serverLevel.getEntity(skull.getPersistentData().getUUID(SKULL_TARGET_KEY));
        if (byUuid != null && byUuid.isAlive() && isVanillaWitherSkull(skull)) {
            try {
                skull.getEntityData().set(SEEKING_TARGET_ID, byUuid.getId());
            } catch (Exception ignored) {
            }
        }
        return byUuid;
    }

    /** 未定义凋灵单次入魂伤害上限（配置项，默认 200） */
    public static float capIncomingSoulDamage(WitherBoss wither, float amount) {
        if (amount <= 0.0F) return amount;
        return Math.min(amount, WitherTitleConfig.soulHurtLimit());
    }

    public static boolean isDiveGhost(WitherBoss wither) {
        try {
            return wither.getEntityData().get(DIVE_GHOST);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void setDiveGhost(WitherBoss wither, boolean ghost) {
        if (wither.level().isClientSide) return;
        try {
            wither.getEntityData().set(DIVE_GHOST, ghost);
        } catch (Throwable ignored) {
        }
    }
    /**
     * 共享的“这次 hurt 是否算正规战斗伤害”纯判定（事件层与数据层共用）。
     *
     * <ul>
     *   <li>非有限值 / 非正数一律拒绝（0 伤害、NaN 伤害不得借正规帧改血）；</li>
     *   <li>{@code generic_kill}、{@code out_of_world}（/kill、虚空）由指令/环境规则判定，不是战斗；</li>
     *   <li>无实体来源的环境伤害（摔落、岩浆、火、爆炸无主等）不是战斗；</li>
     *   <li>创造/旁观玩家攻击不是战斗；</li>
     *   <li>攻击者已 removed 或跨维度不是战斗（客户端实体/不同世界）；</li>
     *   <li>投射物（箭/头颅）按“直接实体是投射物”处理：只要投射物本身仍有效，就按其
     *       {@link DamageSource#getEntity()} 归属或投射物自身判定；不要求仍指向活着的射手。
     *       射手死亡/换维度/投射物暂时 removed 不因此拒绝这次合法命中（归属源仍须是同维度有效实体或
     *       投射物的 owner 来源）。</li>
     * </ul>
     */
    public static boolean isLegitHurtAllowed(WitherBoss wither, DamageSource source, float amount) {
        if (wither == null || source == null) return false;
        if (wither.level().isClientSide) return false;

        if (!(Float.isFinite(amount) && amount > 0.0F)) return false;
        if (source.is(net.minecraft.world.damagesource.DamageTypes.GENERIC_KILL)) return false;
        // Forge 1.20.1 没有 DamageTypes.OUT_OF_WORLD 常量：沿用原始别名字符串判定
        if ("out_of_world".equals(source.getMsgId())) return false;
        Entity direct = source.getDirectEntity();
        Entity owner = source.getEntity();
        // bypasses_armor 且没有任何实体来源（旧口径直接拒绝的“非法/命令”类伤害）
        if (source.typeHolder().is(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR)
                && direct == null && owner == null) return false;
        // 无实体环境伤害（摔落、岩浆、火、无主爆炸、饥饿等）：来源/直接实体皆空
        if (direct == null && owner == null) return false;
        if ((source.typeHolder().is(net.minecraft.tags.DamageTypeTags.IS_FIRE)
                || source.typeHolder().is(net.minecraft.tags.DamageTypeTags.IS_FALL))
                && direct == null) return false;
        // 创造/旁观玩家攻击不是战斗（含箭矢归属到该玩家）
        if (owner instanceof Player player && (player.isCreative() || player.isSpectator())) return false;
        // 投射物路径：直接实体是投射物（箭/头颅/雪球/火球等）时，射手已死/换维度/被移除
        // 或投射物暂时 removed 不代表命中非法。只要求投射物本身与目标同维度。
        boolean projectile = direct != null && direct != wither
                && (direct instanceof net.minecraft.world.entity.projectile.Projectile
                    || direct instanceof WitherSkull
                    || source.typeHolder().is(net.minecraft.tags.DamageTypeTags.IS_PROJECTILE));
        if (projectile) {
            // 投射物本体仍可能被外部 mod “暂时 removed”后同一 tick 归还；只要它与目标
            // 同维度、且其 owner 不是创造/旁观玩家（上方已判定），即按正规命中放行。
            return direct.level() == wither.level();
        }
        // 非投射物：攻击实体必须存在、同维度且未 removed
        Entity attacker = owner != null ? owner : direct;
        if (attacker == null) return false;
        if (attacker.isRemoved()) return false;
        if (attacker.level() != wither.level()) return false;
        return true;
    }

    /** Called at hurt() HEAD; only a valid positive combat hit enters the write scope. */
    public static boolean beginLegitHurtScope(WitherBoss wither, DamageSource source, float amount) {
        boolean accepted = isLegitHurtAllowed(wither, source, amount);
        pushLegitWriteFrame(accepted);
        return accepted;
    }

    public static void endLegitHurtScope(WitherBoss wither) {
        if (wither == null) return;
        popLegitWriteFrame();
    }

    public static boolean isUndefinedWither(WitherBoss wither) {
        if (wither == null) return false;
        try {
            WitherBoss live = LIVE_WITHERS.get(wither.getUUID());
            if (live == wither) {
                restoreUndefinedIdentity(wither);
                return true;
            }
            // UUID 仍登记但指向另一个实例（读档/重载后旧实例残留）：不能算身份。
            // 若旧实例已被替换/移除，顺手清掉陈旧映射，避免把普通凋灵误认成未定义。
            if (live != null && live != wither && (!live.isAlive() || live.isRemoved())) {
                LIVE_WITHERS.remove(wither.getUUID(), live);
            }
        } catch (Throwable ignored) {
        }
        // 实体 Tag 会随实体生成/同步包发送到客户端。未定义凋灵的专属 NBT
        // 只保存在服务端，客户端仅靠 NBT 判定会把它当作普通凋灵，导致
        // 幽蓝皮肤、神环和环境穹顶全部不渲染。
        if (wither.getTags().contains("undefined_wither")) return true;
        // 优先使用数据同步器（高效、客户端同步）
        // 降级到 NBT 持久化数据（兼容旧存档）
        try {
            if (wither.getEntityData().get(UNDEFINED_DATA)) return true;
        } catch (Exception ignored) {
            // 数据同步器尚未初始化时（如构造阶段），忽略异常
        }
        return wither.getPersistentData().getBoolean(UNDEFINED_NBT_KEY);
    }

    private static void restoreUndefinedIdentity(WitherBoss wither) {
        if (wither.level().isClientSide) return;
        // 仅在真值缺失时补写，避免热路径反复 dirty 同步数据（每帧 isUndefinedWither 都会被调用）
        try {
            var tag = wither.getPersistentData();
            if (!tag.getBoolean(UNDEFINED_NBT_KEY)) tag.putBoolean(UNDEFINED_NBT_KEY, true);
        } catch (Throwable ignored) {}
        try {
            if (!wither.getTags().contains("undefined_wither")) wither.addTag("undefined_wither");
        } catch (Throwable ignored) {}
        try {
            if (!Boolean.TRUE.equals(wither.getEntityData().get(UNDEFINED_DATA))) {
                wither.getEntityData().set(UNDEFINED_DATA, true);
            }
        } catch (Throwable ignored) {}
    }

    public static boolean isWitherServant(Entity entity, UUID ownerUUID) {
        if (!(entity instanceof WitherSkeleton skeleton) || ownerUUID == null) return false;
        // 1.20.1 的 CompoundTag#getUUID 对不存在的键会直接 NPE（NbtUtils.loadUUID 不做空值检查），
        // 普通凋灵骷髅身上没有 WitherOwner，必须先判存在再读。
        if (!skeleton.getPersistentData().hasUUID(WITHER_OWNER_KEY)) return false;
        return ownerUUID.equals(skeleton.getPersistentData().getUUID(WITHER_OWNER_KEY));
    }

    public static void markSingularity(LivingEntity entity, int durationTicks) {
        if (entity.level().isClientSide) return;
        SINGULARITY_MARK.put(entity.getUUID(), entity.level().getGameTime() + durationTicks);
    }

    public static boolean isMarkedBySingularity(LivingEntity entity) {
        Long expire = SINGULARITY_MARK.get(entity.getUUID());
        if (expire == null) return false;
        if (entity.level().getGameTime() > expire) {
            SINGULARITY_MARK.remove(entity.getUUID());
            return false;
        }
        return true;
    }

    public static void cleanupStaleMarks(long gameTime) {
        Iterator<Map.Entry<UUID, Long>> it = SINGULARITY_MARK.entrySet().iterator();
        while (it.hasNext()) {
            if (gameTime > it.next().getValue()) it.remove();
        }
    }

    // ==================== 半血治疗压制（未定义凋灵） ====================
    /** 普通治疗路径（heal()/再生效果/吸血/自然回血）的压制系数：回血 -50% */
    public static final float HEAL_SUPPRESSION_FACTOR = 0.5F;
    /** 直写血量路径（setHealth()/SynchedEntityData 数据层写入）的压制系数：回血 -80% */
    public static final float HEAL_SUPPRESSION_DATA_FACTOR = 0.2F;
    /** 治疗压制持续时长：2 秒（40 tick），每次被攻击刷新 */
    public static final int HEAL_SUPPRESSION_TICKS = 40;
    /** 目标 UUID -> 压制到期 gameTime（服务端，不持久化） */
    private static final Map<UUID, Long> HEAL_SUPPRESSION = new HashMap<>();
    /**
     * heal() 路径写入进行中标记（服务端单线程）：
     * heal 层已按 -50% 削减，随后的 setHealth→数据层写入凭此标记放行，避免双重叠加。
     */
    public static boolean healPathActive = false;

    /** 未定义凋灵是否已进入半血（血量 <= 上限一半）——半血后其攻击才附加治疗压制 */
    public static boolean isAtOrBelowHalfHealth(WitherBoss wither) {
        return wither.getHealth() <= wither.getMaxHealth() * 0.5F;
    }

    /** 标记目标进入治疗压制窗口（2s），每次命中刷新到期时间 */
    public static void markHealSuppression(LivingEntity target) {
        if (target.level().isClientSide) return;
        long now = target.level().getGameTime();
        HEAL_SUPPRESSION.put(target.getUUID(), now + HEAL_SUPPRESSION_TICKS);
        if (HEAL_SUPPRESSION.size() > 256) {
            HEAL_SUPPRESSION.entrySet().removeIf(e -> e.getValue() <= now);
        }
    }

    /** 目标是否处于治疗压制窗口内；过期即惰性清理 */
    public static boolean isHealSuppressed(LivingEntity entity) {
        if (entity.level().isClientSide) return false;
        Long expire = HEAL_SUPPRESSION.get(entity.getUUID());
        if (expire == null) return false;
        if (entity.level().getGameTime() > expire) {
            HEAL_SUPPRESSION.remove(entity.getUUID());
            return false;
        }
        return true;
    }

    /** 普通治疗（heal() 路径）压制系数：压制中 0.5（回血 -50%），否则 1.0 */
    public static float getHealSuppressionFactor(LivingEntity entity) {
        return isHealSuppressed(entity) ? HEAL_SUPPRESSION_FACTOR : 1.0F;
    }

    /** 直写血量（setHealth()/数据层）压制系数：压制中 0.2（回血 -80%），否则 1.0 */
    public static float getHealSuppressionDataFactor(LivingEntity entity) {
        return isHealSuppressed(entity) ? HEAL_SUPPRESSION_DATA_FACTOR : 1.0F;
    }

    public static void clearHealSuppression(LivingEntity entity) {
        HEAL_SUPPRESSION.remove(entity.getUUID());
    }

    public static void spawnSphereParticles(ServerLevel level, Entity center, ParticleOptions option,
                                            double radius, int count, double speed) {
        double cy = center.getY() + center.getBbHeight() / 2.0D;
        for (int i = 0; i < count; i++) {
            double theta = level.getRandom().nextDouble() * Math.PI * 2.0D;
            double phi = Math.acos(2.0D * level.getRandom().nextDouble() - 1.0D);
            double px = radius * Math.sin(phi) * Math.cos(theta);
            double py = radius * Math.sin(phi) * Math.sin(theta);
            double pz = radius * Math.cos(phi);
            level.sendParticles(option, center.getX() + px, cy + py, center.getZ() + pz,
                    1, 0.0D, 0.0D, 0.0D, speed);
        }
    }

    /**
     * 生成循环流动渐变文本（和无垠长魂之剑一样的动画效果）。
     * 每个字符独立偏移相位，产生从左向右流动的动画。
     * 四色版本。
     */
    public static MutableComponent gradientTextAnimated(String text, int c1, int c2, int c3, int c4, Style baseStyle) {
        if (text.isEmpty()) return Component.literal("");

        long tick = System.currentTimeMillis() / 50; // 速度加倍
        MutableComponent result = Component.literal("");
        int n = Math.max(text.length(), 1);

        for (int i = 0; i < text.length(); i++) {
            float t = ((tick + i * (20 / n)) % 20) / 20.0f;
            int color = lerp4Color(c1, c2, c3, c4, t);
            result.append(Component.literal(String.valueOf(text.charAt(i)))
                    .withStyle(baseStyle.withColor(color)));
        }
        return result;
    }

    /** 三阶颜色循环插值 */
    private static int lerp3Color(int c1, int c2, int c3, float t) {
        if (t < 1.0f / 3.0f) {
            return lerpColor(c1, c2, t * 3.0f);
        } else if (t < 2.0f / 3.0f) {
            return lerpColor(c2, c3, (t - 1.0f / 3.0f) * 3.0f);
        } else {
            return lerpColor(c3, c1, (t - 2.0f / 3.0f) * 3.0f);
        }
    }

    /** 四阶颜色循环插值 */
    private static int lerp4Color(int c1, int c2, int c3, int c4, float t) {
        if (t < 1.0f / 4.0f) {
            return lerpColor(c1, c2, t * 4.0f);
        } else if (t < 2.0f / 4.0f) {
            return lerpColor(c2, c3, (t - 1.0f / 4.0f) * 4.0f);
        } else if (t < 3.0f / 4.0f) {
            return lerpColor(c3, c4, (t - 2.0f / 4.0f) * 4.0f);
        } else {
            return lerpColor(c4, c1, (t - 3.0f / 4.0f) * 4.0f);
        }
    }

    /** 插值两个 RGB 颜色 */
    private static int lerpColor(int from, int to, float t) {
        int fr = (from >> 16) & 0xFF, fg = (from >> 8) & 0xFF, fb = from & 0xFF;
        int tr = (to >> 16) & 0xFF, tg = (to >> 8) & 0xFF, tb = to & 0xFF;
        int r = (int) (fr + (tr - fr) * t);
        int g = (int) (fg + (tg - fg) * t);
        int b = (int) (fb + (tb - fb) * t);
        return (r << 16) | (g << 8) | b;
    }
}