package weapon.armor;

import com.enchantmentSkill.mixin.LivingEntityAccessor;
import com.enchantmentSkill.mixin.SynchedEntityDataAccessor;
import com.mojang.logging.LogUtils;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.MobEffectEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.LivingKnockBackEvent;
import net.minecraftforge.event.entity.player.ArrowLooseEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import org.slf4j.Logger;
import weapon.IronSpellsCompat;
import weapon.armor.SoulArmorCompat;
import weapon.armor.SoulArmorItem;
import weapon.armor.SoulArmorStats;
import weapon.client.SoulShieldClientState;
import weapon.net.NetworkHandler;
import weapon.net.S2CSoulShieldPack;

@Mod.EventBusSubscriber(modid="malice_enhanced", bus=Mod.EventBusSubscriber.Bus.FORGE)
public final class SoulArmorEvents {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final float SHIELD_MAX = 777.0f;
    public static final float SHIELD_REGEN_COMBAT = 5.0f;
    public static final float SHIELD_REGEN_IDLE = 33.0f;
    public static final float DAMAGE_CAP = 20.0f;
    /** 临时诊断开关：定位护盾漏点期间置 true。 */
    public static final boolean DEBUG_GATE = true;

    public static final float SOUL_DAMAGE_CAP = 100.0f;
    private static final double VOID_RESISTANCE = 0.33;
    private static final int COMBAT_WINDOW_TICKS = 200;
    private static final int ADAPT_DECAY_TICKS = 60;
    /** 伤害家族：灵魂伤害。 */
    private static final String FAMILY_SOUL = "soul";

    /** 伤害家族：普通物理/其它。 */
    private static final String FAMILY_PHYSICAL = "physical";

    /** 适应层数上限（每层 -20%）。满 5 层 = 完全免疫同类攻击。 */
    private static final int ADAPT_MAX_STAGE = 5;

    /**
     * 同类伤害的「记忆窗口」：30 秒 = 600 tick。
     *
     * <p>超过这么久没受同类伤害，该家族的适应<b>整层清零</b>并重新开始累加。
     * 每种伤害家族单独计算适应窗口。
     */
    private static final long ADAPT_MEMORY_TICKS = 600L;
    private static final ResourceKey<DamageType> SOUL_DAMAGE = ResourceKey.create((ResourceKey)Registries.DAMAGE_TYPE, (ResourceLocation)ResourceLocation.fromNamespaceAndPath((String)"malice_enhanced", (String)"damage_soul"));
    private static final EquipmentSlot[] ARMOR_SLOTS = new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final UUID REACH_UUID = SoulArmorEvents.uuid("reach");
    private static final UUID ATTACK_SPEED_UUID = SoulArmorEvents.uuid("attack_speed");
    private static final UUID MOVE_SPEED_UUID = SoulArmorEvents.uuid("move_speed");
    private static final UUID IRON_SPELL_POWER_UUID = uuid("isb_spell_power");
    private static final UUID IRON_MAX_MANA_UUID = uuid("isb_max_mana");
    private static final UUID IRON_COOLDOWN_UUID = uuid("isb_cooldown");
    private static final UUID IRON_MANA_REGEN_UUID = uuid("isb_mana_regen");
    private static final UUID CAST_SPEED_UUID = SoulArmorEvents.uuid("cast_speed");
    private static final UUID GOETY_WITCH_UUID = SoulArmorEvents.uuid("goety_witch");
    private static final UUID GOETY_FOCUS_UUID = SoulArmorEvents.uuid("goety_focus");
    private static final UUID GOETY_SOULFLOW_UUID = SoulArmorEvents.uuid("goety_soulflow");
    private static final Map<UUID, ShieldState> SHIELDS = new HashMap<UUID, ShieldState>();
    private static final Map<UUID, Map<String, AdaptState>> ADAPTATION = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_HURT = new HashMap<UUID, Long>();
    private static final Map<UUID, Long> HURT_TICK = new HashMap<UUID, Long>();
    private static final Map<UUID, Integer> BOW_TICKS = new HashMap<UUID, Integer>();
    private static final Set<UUID> FLIGHT_GRANTED = new HashSet<UUID>();
    private static final ThreadLocal<Player> UNPROTECTED_HEALTH_READ = new ThreadLocal<>();
    private static final Map<UUID, ShieldSync> LAST_SYNCED = new HashMap<>();

    private SoulArmorEvents() {
    }

    private static UUID uuid(String suffix) {
        return UUID.nameUUIDFromBytes(("malice_enhanced:soul_armor_effect/" + suffix).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 玩家当前穿着的灵魂护甲件数（0–4）。
     *
     * <p><b>构造期安全</b>：{@code Player} 构造过程中 {@code inventory} 仍为 null，
     * 此时 {@code getItemBySlot} 会抛 NPE。这个方法是所有护甲判定的公共入口，
     * 所以护栏放在这里，覆盖面最广。
     */
    public static int pieces(Player player) {
        if (player == null) {
            return 0;
        }
        if (!SoulArmorEvents.hasInventory(player)) {
            return 0;
        }
        int count = 0;
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            if (SoulArmorItem.worn(player, slot) == null) continue;
            ++count;
        }
        return count;
    }

    public static boolean hasSet2(Player player) {
        return SoulArmorEvents.pieces(player) >= 2;
    }

    public static boolean hasSet4(Player player) {
        return SoulArmorEvents.pieces(player) >= 4;
    }

    public static float shieldOf(Player player) {
        ShieldState state = SHIELDS.get(player.getUUID());
        return state == null ? 0.0f : state.value;
    }

    public static int applySoulDiscount(Player player, int amount) {
        if (player == null || amount <= 0) {
            return amount;
        }
        int pieces = SoulArmorEvents.pieces(player);
        if (pieces <= 0) {
            return amount;
        }
        double discount = Math.min(0.75, 0.15 * (double)pieces);
        int reduced = (int)Math.ceil((double)amount * (1.0 - discount));
        return Math.max(1, reduced);
    }

    public static float scaleOutgoingSoulDamage(LivingEntity attacker, float amount) {
        Player player;
        block4: {
            block3: {
                if (!(attacker instanceof Player)) break block3;
                player = (Player)attacker;
                if (!(amount <= 0.0f)) break block4;
            }
            return amount;
        }
        double bonus = 0.0;
        boolean any = false;
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            SoulArmorItem item = SoulArmorItem.worn(player, slot);
            if (item == null) continue;
            bonus += item.stats().soulSpellPower();
            any = true;
        }
        return any ? (float)((double)amount * (1.0 + bonus)) : amount;
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        Player player = event.player;
        if (player == null || player.level().isClientSide()) {
            return;
        }
        if (event.phase == TickEvent.Phase.START) {
            restoreAfterWrite(player);
            return;
        }
        long now = player.level().getGameTime();
        int pieces = SoulArmorEvents.pieces(player);
        if (pieces <= 0) {
            SoulArmorEvents.clearAll(player);
            SoulArmorEvents.syncShield(player);
            return;
        }
        if (pieces >= 4 && shieldGateActive(player)) {
            settleHealth(player, true, null);
        } else {
            ShieldState state = SHIELDS.get(player.getUUID());
            if (state != null) state.clearHealthObservation();
        }
        SoulArmorEvents.refreshAttributes(player, pieces);
        if (pieces >= 2) {
            SoulArmorEvents.tickSet2(player, now);
        }
        if (pieces >= 4) {
            SoulArmorEvents.tickSet4(player, now);
        } else {
            SoulArmorEvents.releaseFlight(player);
        }
        SoulArmorEvents.syncShield(player);
    }

    private static void syncShield(Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) return;
        ShieldState state = SHIELDS.get(player.getUUID());
        boolean active = state != null && hasSet4(player);
        float shield = active ? state.value : 0.0F;
        float effective = active && state.compensatedDeficit > 0.0F ? player.getHealth() : Float.NaN;
        ShieldSync previous = LAST_SYNCED.get(player.getUUID());
        if (previous != null && Math.abs(previous.shield() - shield) < 0.5F
                && (Float.compare(previous.health(), effective) == 0
                    || Math.abs(previous.health() - effective) < 0.001F)) return;
        LAST_SYNCED.put(player.getUUID(), new ShieldSync(shield, effective));
        NetworkHandler.CHANNEL.send(PacketDistributor.PLAYER.with(() -> serverPlayer),
                new S2CSoulShieldPack(shield, effective));
    }

    private static void refreshAttributes(Player player, int pieces) {
        double moveSpeed = 0.0;
        double spellPower = 0.0;
        int maxMana = 0;
        double cooldown = 0.0;
        double manaRegen = 0.0;
        double witchPower = 0.0;
        double focusCooldown = 0.0;
        double soulFlow = 0.0;
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            SoulArmorItem item = SoulArmorItem.worn(player, slot);
            if (item == null) continue;
            SoulArmorStats.Stats stats = item.stats();
            moveSpeed += stats.moveSpeed();
            spellPower += stats.spellPower();
            maxMana += stats.maxMana();
            cooldown += stats.cooldownReduction();
            manaRegen += stats.manaRegen();
            witchPower += stats.witchPower();
            focusCooldown += stats.focusCooldownReduction();
            soulFlow += stats.soulFlow();
        }
        // 移动速度用「乘算」而不是「加算」：
        // 原版基础移速是 0.1，若用 ADDITION，stats 里写 0.02 实际只是 +0.02
        // （相对 +20%），写 0.20 会变成 +200%（总移速 0.3，三倍速）。
        // 用 MULTIPLY_TOTAL 后，stats 里的值就是<b>相对百分比</b>：
        // 0.20 = 最终移速 ×1.20，即 +20%。
        SoulArmorEvents.setModifier((LivingEntity)player, Attributes.MOVEMENT_SPEED, MOVE_SPEED_UUID, "soul_armor_move_speed", moveSpeed, AttributeModifier.Operation.MULTIPLY_TOTAL);
        SoulArmorEvents.setModifier((LivingEntity)player, (Attribute)ForgeMod.ENTITY_REACH.get(), REACH_UUID, "soul_armor_reach", pieces >= 4 ? 1.0 : 0.0, AttributeModifier.Operation.ADDITION);
        SoulArmorEvents.setModifier((LivingEntity)player, Attributes.ATTACK_SPEED, ATTACK_SPEED_UUID, "soul_armor_attack_speed", pieces >= 4 ? 0.2 : 0.0, AttributeModifier.Operation.MULTIPLY_BASE);
        setModifier(player, IronSpellsCompat.attribute("spell_power"), IRON_SPELL_POWER_UUID,
                "soul_armor_spell_power", spellPower, AttributeModifier.Operation.MULTIPLY_BASE);
        setModifier(player, IronSpellsCompat.attribute("max_mana"), IRON_MAX_MANA_UUID,
                "soul_armor_max_mana", maxMana, AttributeModifier.Operation.ADDITION);
        setModifier(player, IronSpellsCompat.attribute("cooldown_reduction"), IRON_COOLDOWN_UUID,
                "soul_armor_cooldown", cooldown, AttributeModifier.Operation.MULTIPLY_BASE);
        setModifier(player, IronSpellsCompat.attribute("mana_regen"), IRON_MANA_REGEN_UUID,
                "soul_armor_mana_regen", manaRegen, AttributeModifier.Operation.MULTIPLY_BASE);
        SoulArmorEvents.setModifier((LivingEntity)player, SoulArmorCompat.goetyWitchPower(), GOETY_WITCH_UUID, "soul_armor_witch_power", witchPower, AttributeModifier.Operation.ADDITION);
        SoulArmorEvents.setModifier((LivingEntity)player, SoulArmorCompat.goetyFocusCooldown(), GOETY_FOCUS_UUID, "soul_armor_focus_cooldown", focusCooldown, AttributeModifier.Operation.ADDITION);
        SoulArmorEvents.setModifier((LivingEntity)player, SoulArmorCompat.goetySoulFlow(), GOETY_SOULFLOW_UUID, "soul_armor_soul_flow", soulFlow, AttributeModifier.Operation.ADDITION);
        SoulArmorItem boots = SoulArmorItem.worn(player, EquipmentSlot.FEET);
        double castSpeed = boots != null && IronSpellsCompat.isCasting(player)
                ? boots.stats().castMoveSpeed() : 0.0;
        SoulArmorEvents.setModifier((LivingEntity)player, Attributes.MOVEMENT_SPEED, CAST_SPEED_UUID, "soul_armor_cast_speed", castSpeed, AttributeModifier.Operation.MULTIPLY_BASE);
    }

    private static void setModifier(LivingEntity entity, Attribute attribute, UUID id, String name, double value, AttributeModifier.Operation operation) {
        if (attribute == null) {
            return;
        }
        AttributeInstance instance = entity.getAttribute(attribute);
        if (instance == null) {
            return;
        }
        AttributeModifier existing = instance.getModifier(id);
        if (Math.abs(value) < 1.0E-9) {
            if (existing != null) {
                instance.removeModifier(id);
            }
            return;
        }
        if (existing == null) {
            instance.addTransientModifier(new AttributeModifier(id, name, value, operation));
        } else if (Math.abs(existing.getAmount() - value) > 1.0E-9 || existing.getOperation() != operation) {
            instance.removeModifier(id);
            instance.addTransientModifier(new AttributeModifier(id, name, value, operation));
        }
    }

    private static void tickSet2(Player player, long now) {
        FoodData food;
        if (now % 20L == 0L) {
            player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 220, 1, true, false, false));
            player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 220, 1, true, false, false));
            player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 400, 0, true, false, false));
        }
        player.setAirSupply(player.getMaxAirSupply());

        // 2 件套：免疫所有负面药水效果。
        // 每 tick 清理一次（含外部 mod 用 addEffect 强加的），
        // 但<b>不动套装自己给的增益</b>（抗性/力量/夜视在上一段添加，都是 BENEFICIAL）。
        if (now % 5L == 0L) {
            SoulArmorEvents.purgeHarmfulEffects(player);
        }

        if (now % 100L == 0L && (food = player.getFoodData()).getFoodLevel() < 19) {
            food.setFoodLevel(food.getFoodLevel() + 1);
            food.setSaturation(Math.min(19.0f, food.getSaturationLevel() + 1.0f));
        }
    }

    /**
     * 移除玩家身上所有负面药水效果（2 件套起生效）。
     *
     * <p>只处理 {@link MobEffectCategory#HARMFUL}，增益效果原样保留。
     * 直接遍历当前效果列表再逐个 remove，避免在遍历中修改集合。
     */
    public static void purgeHarmfulEffects(Player player) {
        if (player == null || player.level() == null || player.level().isClientSide) return;
        if (SoulArmorEvents.pieces(player) < 2) return;
        try {
            java.util.List<MobEffectInstance> harmful = new java.util.ArrayList<>();
            for (MobEffectInstance effect : player.getActiveEffects()) {
                if (effect.getEffect().getCategory() == MobEffectCategory.HARMFUL) {
                    harmful.add(effect);
                }
            }
            for (MobEffectInstance effect : harmful) {
                player.removeEffect(effect.getEffect());
            }
        } catch (Throwable ignored) {
        }
    }

    private static void tickSet4(Player player, long now) {
        Abilities abilities = player.getAbilities();
        if (!abilities.mayfly) {
            abilities.mayfly = true;
            FLIGHT_GRANTED.add(player.getUUID());
            player.onUpdateAbilities();
        }
        if (now % 10L == 0L) {
            float max = player.getMaxHealth();
            float base = baseHealth(player);
            if (Float.isFinite(base) && base > 0.0F && base < max) {
                player.setHealth(Math.min(max, base + 1.0F));
            }
            ShieldState state = SoulArmorEvents.shieldState(player);
            boolean combat = SoulArmorEvents.isInCombat(player, now);
            state.value = Math.min(777.0f, state.value + (combat ? 5.0f : 33.0f));
        }
    }

    private static void releaseFlight(Player player) {
        if (!FLIGHT_GRANTED.remove(player.getUUID())) {
            return;
        }
        if (player.isCreative() || player.isSpectator()) {
            return;
        }
        Abilities abilities = player.getAbilities();
        if (abilities.mayfly) {
            abilities.mayfly = false;
            abilities.flying = false;
            player.onUpdateAbilities();
        }
    }

    private static void clearAll(Player player) {
        UUID id = player.getUUID();
        SoulArmorEvents.releaseFlight(player);
        SHIELDS.remove(id);
        ADAPTATION.remove(id);
        LAST_HURT.remove(id);
        HURT_TICK.remove(id);
        clearShieldBudget(id);
        BOW_TICKS.remove(id);
        SoulArmorEvents.removeModifier((LivingEntity)player, Attributes.MOVEMENT_SPEED, MOVE_SPEED_UUID);
        SoulArmorEvents.removeModifier((LivingEntity)player, Attributes.MOVEMENT_SPEED, CAST_SPEED_UUID);
        SoulArmorEvents.removeModifier((LivingEntity)player, Attributes.ATTACK_SPEED, ATTACK_SPEED_UUID);
        SoulArmorEvents.removeModifier((LivingEntity)player, (Attribute)ForgeMod.ENTITY_REACH.get(), REACH_UUID);
        removeModifier(player, IronSpellsCompat.attribute("spell_power"), IRON_SPELL_POWER_UUID);
        removeModifier(player, IronSpellsCompat.attribute("max_mana"), IRON_MAX_MANA_UUID);
        removeModifier(player, IronSpellsCompat.attribute("cooldown_reduction"), IRON_COOLDOWN_UUID);
        removeModifier(player, IronSpellsCompat.attribute("mana_regen"), IRON_MANA_REGEN_UUID);
        SoulArmorEvents.removeModifier((LivingEntity)player, SoulArmorCompat.goetyWitchPower(), GOETY_WITCH_UUID);
        SoulArmorEvents.removeModifier((LivingEntity)player, SoulArmorCompat.goetyFocusCooldown(), GOETY_FOCUS_UUID);
        SoulArmorEvents.removeModifier((LivingEntity)player, SoulArmorCompat.goetySoulFlow(), GOETY_SOULFLOW_UUID);
    }

    private static void removeModifier(LivingEntity entity, Attribute attribute, UUID id) {
        if (attribute == null) {
            return;
        }
        AttributeInstance instance = entity.getAttribute(attribute);
        if (instance != null && instance.getModifier(id) != null) {
            instance.removeModifier(id);
        }
    }

    /**
     * 2 件套：在药水效果<b>施加前</b>拦截所有负面效果。
     *
     * <p>比「每 tick 清理」更彻底：{@code MobEffectEvent.Applicable} 在效果落袋前触发，
     * 连「瞬间生效型」负面效果（中毒/瞬间伤害等）也能一并拒绝，
     * 而 tick 清理只能事后移除、附带的那一下伤害已经吃到。
     *
     * <p>保留 tick 清理作为兜底：某些 mod 用 {@code addEffect} 强行写入时未必走这个事件。
     */
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void onMobEffectApplicable(MobEffectEvent.Applicable event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (player.level() == null || player.level().isClientSide) return;
        if (SoulArmorEvents.pieces(player) < 2) return;
        try {
            if (event.getEffectInstance().getEffect().getCategory() == MobEffectCategory.HARMFUL) {
                event.setResult(Event.Result.DENY);
            }
        } catch (Throwable ignored) {
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void onLivingAttack(LivingAttackEvent event) {
        LivingEntity livingEntity = event.getEntity();
        if (!(livingEntity instanceof Player)) {
            return;
        }
        Player player = (Player)livingEntity;
        int pieces = SoulArmorEvents.pieces(player);
        if (pieces < 2) {
            return;
        }
        HURT_TICK.put(player.getUUID(), player.level().getGameTime());
        DamageSource source = event.getSource();
        if (SoulArmorEvents.isEnvironmentDamage(source)) {
            event.setCanceled(true);
            return;
        }
        if (pieces >= 4 && !SoulArmorEvents.isSoul(source) && SoulArmorEvents.isNormalProjectile(source)) {
            event.setCanceled(true);
            return;
        }
        float amount = event.getAmount();
        if ((amount == Float.POSITIVE_INFINITY || Float.isNaN(amount)) && shieldGateActive(player)
                && player.getHealth() > 0.0F && absorbInvalidHealthWrite(player)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void onLivingHurt(LivingHurtEvent event) {
        LivingEntity livingEntity = event.getEntity();
        if (!(livingEntity instanceof Player)) {
            return;
        }
        Player player = (Player)livingEntity;
        int pieces = SoulArmorEvents.pieces(player);
        if (pieces < 2) {
            return;
        }
        float amount = event.getAmount();
        if (!Float.isFinite(amount) || amount <= 0.0f) {
            return;
        }
        DamageSource source = event.getSource();
        long now = player.level().getGameTime();
        HURT_TICK.put(player.getUUID(), now);
        boolean soul = SoulArmorEvents.isSoul(source);
        double factor = 1.0;
        factor *= 1.0 - Math.min(0.9, 0.08 * (double)pieces);
        double magic = 1.0;
        double fire = 1.0;
        double explosion = 1.0;
        double projectile = 1.0;
        double soulResist = 1.0;
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            SoulArmorItem item = SoulArmorItem.worn(player, slot);
            if (item == null) continue;
            SoulArmorStats.Stats stats = item.stats();
            magic *= 1.0 - stats.magicResistance();
            fire *= 1.0 - stats.fireResistance();
            explosion *= 1.0 - stats.explosionResistance();
            projectile *= 1.0 - stats.projectileResistance();
            soulResist *= 1.0 - stats.soulResistance();
        }
        if (soul) {
            factor *= soulResist;
        } else {
            if (SoulArmorEvents.isMagic(source)) {
                factor *= magic;
            }
            if (source.is(DamageTypeTags.IS_FIRE)) {
                factor *= fire;
            }
            if (source.is(DamageTypeTags.IS_EXPLOSION)) {
                factor *= explosion;
            }
            if (SoulArmorEvents.isNormalProjectile(source)) {
                factor *= projectile;
            }
            if (source.is(DamageTypes.FELL_OUT_OF_WORLD)) {
                factor *= 0.6699999999999999;
            }
            factor *= (double)SoulArmorEvents.adaptationFactor(player, now);
        }
        amount *= (float)factor;
        // 注意：限伤不在这里做。
        // 正规伤害会继续流经 SynchedEntityData 闸门，由闸门统一「先夹紧再吃盾」；
        // 若这里先夹一次，闸门看到的就是已压缩值，护盾消耗会与直写路径不一致。
        event.setAmount(Math.max(0.0f, amount));
        LAST_HURT.put(player.getUUID(), now);
        if (!soul) {
            SoulArmorEvents.noteAdaptation(player, now);
        }
    }

    /**
     * 正规伤害通道只负责「记录战斗状态」。
     *
     * <p>护盾在血量写入和有效血量结算处扣除。此事件只记录战斗状态。
     */
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void onLivingDamage(LivingDamageEvent event) {
        LivingEntity livingEntity = event.getEntity();
        if (!(livingEntity instanceof Player)) {
            return;
        }
        Player player = (Player)livingEntity;
        if (SoulArmorEvents.pieces(player) < 1) {
            return;
        }
        LAST_HURT.put(player.getUUID(), player.level().getGameTime());
    }

    // ─────────────────────────── 护盾写入闸门 API（1.0.6） ───────────────────────────

    /** 本 mod 自己的灵魂伤害直写深度（ThreadLocal，白名单用，不吃盾）。 */
    private static final ThreadLocal<Integer> SOUL_WRITE_DEPTH = ThreadLocal.withInitial(() -> 0);

    /** 正在由护盾闸门改写血量：闸门重入放行，避免自锁。 */
    private static final ThreadLocal<Integer> SHIELD_REWRITING = ThreadLocal.withInitial(() -> 0);

    /** 标记「接下来这段写入是本 mod 的灵魂伤害」：不吃盾、不计入护盾。 */
    public static void beginSoulWrite() {
        SOUL_WRITE_DEPTH.set(SOUL_WRITE_DEPTH.get() + 1);
    }

    public static void endSoulWrite() {
        int depth = SOUL_WRITE_DEPTH.get() - 1;
        if (depth <= 0) {
            SOUL_WRITE_DEPTH.remove();
        } else {
            SOUL_WRITE_DEPTH.set(depth);
        }
    }

    public static boolean isSoulWriteInProgress() {
        return SOUL_WRITE_DEPTH.get() > 0;
    }

    public static boolean isShieldRewriting() {
        return SHIELD_REWRITING.get() > 0;
    }

    /**
     * 进入「护盾自身改写」状态。
     *
     * <p>用<b>计数</b>而非布尔值：写回血量会再次触发 {@code SynchedEntityData.set}
     * 与 {@code onSyncedDataUpdated}，形成嵌套。布尔值会在内层 {@code end} 时
     * 被过早清掉，导致外层后续写入被误判为敌方攻击，引发递归或重复扣盾。
     */
    public static void beginShieldRewrite() {
        SHIELD_REWRITING.set(SHIELD_REWRITING.get() + 1);
    }

    public static void endShieldRewrite() {
        int depth = SHIELD_REWRITING.get() - 1;
        SHIELD_REWRITING.set(Math.max(0, depth));
    }

    /**
     * 该玩家当前是否启用护盾闸门（四件套 + 服务端 + 已穿甲）。
     *
     * <p><b>必须在构造期安全</b>：{@code Player} 的构造函数里就会调用
     * {@code setHealth()}（{@code LivingEntity.<init>} → {@code setHealth}），
     * 此时 {@code ServerPlayer.gameMode} 还没赋值。因此这里绝对不能调用
     * {@code isCreative()} / {@code isSpectator()} —— 它们内部读 {@code gameMode}，
     * 会抛 {@code NullPointerException: this.f_8941_ is null}，
     * 表现为「创建世界时 Couldn't place player in world」。
     *
     * <p>创造/旁观模式本来就不会被伤害写入，也不需要护盾保护，
     * 所以这里的判断可以完全省略。
     */
    public static boolean shieldGateActive(LivingEntity entity) {
        if (!(entity instanceof Player player)) return false;
        if (player.level() == null || player.level().isClientSide) return false;

        // ── 构造期护栏（必须保留）──────────────────────────────────────
        // Player 的构造函数里就会调用 setHealth()（LivingEntity.<init> → setHealth
        // → SynchedEntityData.set），此刻对象尚未完成构造：
        //   · gameMode        —— null（isCreative/isSpectator 会 NPE）
        //   · inventory       —— null（getItemBySlot 会 NPE）
        // 任何触碰这两者的调用都会让「创建世界」直接失败。
        // 这里用「未初始化即视为未穿甲」的方式安全跳过：
        // 玩家真正进入世界后，下一次写入时这些字段已就绪，闸门自然生效。
        if (!SoulArmorEvents.hasInventory(player)) return false;

        // 创造 / 旁观模式：原版本身免疫伤害，血量由官方机制强制锁定。
        // 若在这里也启用护盾，会出现「护盾在扣、血量被官方回满/锁死」的错位，
        // 反而掩盖真实伤害来源。构造期 gameMode 为 null，用 try 包住。
        try {
            if (player.isCreative() || player.isSpectator()) return false;
        } catch (Throwable ignored) {
            // gameMode 尚未初始化（构造期）：保守视为非创造，继续下面的判定
        }

        return SoulArmorEvents.pieces(player) >= 4;
    }

    /**
     * 玩家的 {@code inventory} 是否已初始化。
     *
     * <p>{@link Player#getInventory()} 在构造期可能返回 null（字段
     * {@code f_36093_} 尚未赋值）。这里用反射读取以避免与 SRG 名强耦合，
     * 读不到字段时保守返回 false（不启用闸门），绝不让护盾逻辑拖垮登录流程。
     */
    private static boolean hasInventory(Player player) {
        try {
            Object inv = player.getInventory();
            return inv != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 单次写入允许通过的最大伤害（决策 A：限伤优先）。
     * <p>灵魂伤害 100，其余 20。护盾只吸收这个「已夹紧」的量，
     * 超出部分直接丢弃 —— 这正是能挡住 OP 改血的关键。
     */
    /**
     * 套装抗性减伤（灵魂 / 魔法 / 火焰 / 爆炸 / 投掷）。
     *
     * <p>与 {@code onLivingHurt} 里那套计算同口径，但独立成方法，
     * 供「绕过 hurt() 的直写路径」复用 —— 否则外部 mod 的直写会完全跳过抗性。
     */
    public static float applyArmorResistances(Player player, float amount) {
        return applyArmorResistances(player, amount, FAMILY_SOUL);
    }

    /**
     * @param family 伤害家族（决定读取哪一套适应层数）
     */
    public static float applyArmorResistances(Player player, float amount, String family) {
        if (player == null || !Float.isFinite(amount) || amount <= 0.0F) return amount;
        int pieces = SoulArmorEvents.pieces(player);
        if (pieces <= 0) return amount;

        double magic = 1.0;
        double fire = 1.0;
        double explosion = 1.0;
        double projectile = 1.0;
        double soulResist = 1.0;
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            SoulArmorItem item = SoulArmorItem.worn(player, slot);
            if (item == null) continue;
            SoulArmorStats.Stats stats = item.stats();
            magic *= 1.0 - stats.magicResistance();
            fire *= 1.0 - stats.fireResistance();
            explosion *= 1.0 - stats.explosionResistance();
            projectile *= 1.0 - stats.projectileResistance();
            soulResist *= 1.0 - stats.soulResistance();
        }
        // 与 onLivingHurt 完全同口径：
        //   · 每件 8%（上限 90%）的通用减伤
        //   · 灵魂伤害再乘 soulResist；其余按类型乘 magic
        //   · 改血适应
        // 无伤害事件的直写按调用方提供的伤害家族结算。
        long now = player.level() == null ? 0L : player.level().getGameTime();

        // 只读取当前适应系数，不在这里推进层数。
        // 推进统一由 noteIncomingHit() 负责 —— 否则一次写入会被记两次，
        // 且 hurt() 路径会与直写路径重复计数。
        double factor = 1.0 - Math.min(0.9, 0.08 * (double) pieces);
        factor *= soulResist * magic;
        factor *= (double) SoulArmorEvents.adaptationFactor(player, now, family);
        return (float) (amount * factor);
    }

    /**
     * <b>通用承伤管道（不依赖任何事件）</b>。
     *
     * <p>OP 级改血攻击几乎都不走 {@code LivingHurtEvent}，起步就是
     * {@code setHealth()} 或直接写血量字段。因此所有防御都必须能在写入层独立完成，
     * 不能挂在事件上。本方法就是那条统一管道：
     * <ol>
     *   <li>套装抗性 + 改血适应（与 hurt() 路径同口径）；</li>
     *   <li>限伤夹紧（普通 20 / 灵魂 100）；</li>
     *   <li>护盾吸收（含每 tick 预算）。</li>
     * </ol>
     *
     * @param player 受击玩家
     * @param raw    原始伤害
     * @param soul   是否灵魂档（决定限伤上限）
     * @return 需要真正落到血量上的剩余伤害（0 表示全部被吸收）
     */
    public static float absorbIncoming(Player player, float raw, boolean soul) {
        return absorbIncoming(player, raw, soul, soul ? FAMILY_SOUL : FAMILY_PHYSICAL);
    }

    /**
     * @param family 伤害家族（决定适应独立累计的那一维）
     */
    public static float absorbIncoming(Player player, float raw, boolean soul, String family) {
        if (player == null || !Float.isFinite(raw) || raw <= 0.0F) return 0.0F;

        // ① 抗性 + 改血适应（直写路径同样生效）
        float afterResist = SoulArmorEvents.applyArmorResistances(player, raw, family);

        // ② 限伤
        float capped = Math.min(afterResist, SoulArmorEvents.capForWrite(soul));

        // ③ 护盾
        ShieldState state = SoulArmorEvents.shieldState(player);
        if (state.value <= 0.0F) {
            // 护盾已破：护盾不再承伤，但<b>适应仍然生效</b>。
            // capped 已经包含抗性 + 适应 + 限伤；这里就是最终要落到血量的量。
            return capped;
        }

        // 本 tick 预算用尽 ≠ 护盾不够。
        // 现有写入闸门在本 tick 预算用尽且仍有盾时抑制本次剩余伤害。
        long now = player.level() == null ? 0L : player.level().getGameTime();
        Long budgetTick = SHIELD_BUDGET_TICK.get(player.getUUID());
        boolean budgetExhausted = budgetTick != null && budgetTick == now
                && SHIELD_BUDGET_USED.getOrDefault(player.getUUID(), 0.0F) >= SHIELD_TICK_BUDGET;

        float absorbed = SoulArmorEvents.absorbWithShield(player, capped);
        if (absorbed > 0.0F) {
            return Math.max(0.0F, capped - absorbed);
        }
        if (budgetExhausted && state.value > 0.0F) {
            // 预算耗尽但护盾还有余量：这一击暂缓，不落到血量。
            // 代价是护盾消耗被摊到后续 tick，而不是同 tick 一次性清空。
            return 0.0F;
        }
        return capped;
    }

    public static float capForWrite(boolean soul) {
        return soul ? SOUL_DAMAGE_CAP : DAMAGE_CAP;
    }

    /**
     * 临时诊断：把闸门决策写进日志，便于定位「护盾有值但血仍被秒」的漏点。
     * 调试完成后应删除或降级为 debug。
     */
    /** 玩家当前是否有可用护盾（四件套 + 护盾值大于 0）。供凋灵限伤探测使用。 */
    public static boolean hasShield(Player player) {
        if (player == null) return false;
        if (!SoulArmorEvents.shieldGateActive(player)) return false;
        return SoulArmorEvents.currentShield(player) > 0.0F;
    }

    /** 临时诊断：只在较大伤害时抓调用栈，定位绕过护盾的真实写入者。 */
    public static void logCaller(String tag) {
        if (!DEBUG_GATE) return;
        try {
            StackTraceElement[] st = new Throwable().getStackTrace();
            StringBuilder sb = new StringBuilder();
            int kept = 0;
            for (StackTraceElement e : st) {
                String cn = e.getClassName();
                if (cn.startsWith("java.lang.Thread")) continue;
                if (cn.equals(SoulArmorEvents.class.getName())) continue;
                sb.append(cn).append('#').append(e.getMethodName()).append(":").append(e.getLineNumber()).append(" <- ");
                if (++kept >= 12) break;
            }
            LOGGER.info("[ShieldCaller] {}: {}", tag, sb);
        } catch (Throwable ignored) {
        }
    }

    /** 临时诊断：Gate1 被调用时无条件记录一次，用于确认 mixin 是否真的跑起来。 */
    public static void traceGate1(Object accessor, Object value) {
        if (!DEBUG_GATE) return;
        try {
            LOGGER.info("[ShieldGate] Gate1 HIT accessor={} value={}", accessor, value);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 临时诊断：抓取「谁写了血量」的调用栈。
     * 只保留与血量写入相关的帧，便于一眼看出是哪个 mod / 哪条路径。
     */
    public static String callerTrace() {
        try {
            StackTraceElement[] st = new Throwable().getStackTrace();
            StringBuilder sb = new StringBuilder();
            int kept = 0;
            for (StackTraceElement e : st) {
                String cn = e.getClassName();
                if (cn.startsWith("java.lang.Thread")) continue;
                if (cn.equals(SoulArmorEvents.class.getName()) && e.getMethodName().equals("callerTrace")) continue;
                sb.append(cn).append('#').append(e.getMethodName()).append(':').append(e.getLineNumber()).append(" <- ");
                if (++kept >= 10) break;
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return "?";
        }
    }

    public static void debugGate(String tag, Player player, float current, float target,
                                 float raw, float capped, float absorbed, float remaining) {
        if (!DEBUG_GATE) return;
        LOGGER.info("[ShieldGate] {} hp {}->{} raw={} cap={} absorbed={} remain={} shield={} soul={}",
                tag, String.format("%.2f", current), String.format("%.2f", target),
                String.format("%.3f", raw), String.format("%.3f", capped),
                String.format("%.3f", absorbed), String.format("%.3f", remaining),
                String.format("%.1f", currentShield(player)), isSoulWriteInProgress());
    }

    /**
     * 从护盾吸收伤害，返回实际吸收量。
     *
     * <p>闸门调用顺序：先按 {@link #capForWrite} 夹紧，再调用本方法。
     * 返回值可能小于 damage（盾不够）。
     */
    /**
     * 单 tick 护盾的最大扣减量。
     */
    private static final float SHIELD_TICK_BUDGET = 200.0f;

    public static float absorbWithShield(Player player, float damage) {
        if (player == null || !Float.isFinite(damage) || damage <= 0.0F) return 0.0F;
        ShieldState state = shieldState(player);
        long now = player.level().getGameTime();
        float used = shieldBudgetUsed(player, now);
        float absorbed = Math.min(damage, availableShield(state, used));
        if (absorbed <= 0.0F) return 0.0F;

        state.value -= absorbed;
        SHIELD_BUDGET_TICK.put(player.getUUID(), now);
        SHIELD_BUDGET_USED.put(player.getUUID(), used + absorbed);
        spawnAbsorbFx(player);
        return absorbed;
    }

    private static float availableShield(ShieldState state, float used) {
        return Math.max(0.0F, Math.min(state.value, SHIELD_TICK_BUDGET - used));
    }

    private static float shieldBudgetUsed(Player player, long now) {
        Long lastTick = SHIELD_BUDGET_TICK.get(player.getUUID());
        return lastTick != null && lastTick == now
                ? SHIELD_BUDGET_USED.getOrDefault(player.getUUID(), 0.0F) : 0.0F;
    }

    private static void clearShieldBudget(UUID id) {
        SHIELD_BUDGET_TICK.remove(id);
        SHIELD_BUDGET_USED.remove(id);
    }

    public static boolean absorbInvalidHealthWrite(Player player) {
        if (player.isRemoved() || player.deathTime > 0 || player.dead || isSoulWriteInProgress()) return false;
        ShieldState state = shieldState(player);
        long now = player.level().getGameTime();
        // 同一 tick 的异常值可能被反复写入基础血量和额外扣血项，只扣一次盾、记一次适应。
        if (state.invalidWriteTick == now) return true;
        float cost = capForWrite(true) * adaptationFactor(player, now, FAMILY_SOUL);
        if (state.value <= 0.0F || availableShield(state, shieldBudgetUsed(player, now)) < cost) return false;
        state.invalidWriteTick = now;
        absorbWithShield(player, cost);
        noteIncomingHit(player);
        LOGGER.debug("Shield absorbed invalid health write cost={} shield={}", cost, state.value);
        return true;
    }

    /** 护盾吸收特效的节流间隔（tick）。持续受击时避免满屏粒子挡住视线。 */
    private static final long ABSORB_FX_INTERVAL = 10L;

    /** 上次发射吸收特效的 gameTime（按玩家）。 */
    private static final java.util.Map<UUID, Long> ABSORB_FX_LAST = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 护盾吸收特效（节流版）。
     *
     * <p>多段伤害可能在短时间内触发多次护盾结算，
     * 如果每次结算都发粒子，玩家身上会持续爆出大量灵魂粒子并挡住视线。
     * 这里限制为每 {@link #ABSORB_FX_INTERVAL} tick 最多一次。
     */
    private static void spawnAbsorbFx(Player player) {
        if (player == null || player.level() == null) return;
        if (!(player.level() instanceof ServerLevel serverLevel)) return;
        long now = player.level().getGameTime();
        Long last = ABSORB_FX_LAST.get(player.getUUID());
        if (last != null && now - last < ABSORB_FX_INTERVAL) return;
        ABSORB_FX_LAST.put(player.getUUID(), now);
        serverLevel.sendParticles(ParticleTypes.SOUL_FIRE_FLAME,
                player.getX(), player.getY() + 1.0, player.getZ(),
                3, 0.3, 0.5, 0.3, 0.01);
    }

    /** HUD/同步用：当前护盾值。 */
    public static float currentShield(Player player) {
        return player == null ? 0.0F : SoulArmorEvents.shieldOf(player);
    }

    // ──────────────────────────────────────────────────────────────────────────────

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void onKnockBack(LivingKnockBackEvent event) {
        Player player;
        LivingEntity livingEntity = event.getEntity();
        if (livingEntity instanceof Player && SoulArmorEvents.pieces(player = (Player)livingEntity) > 0) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onUseStart(LivingEntityUseItemEvent.Start event) {
        LivingEntity livingEntity = event.getEntity();
        if (livingEntity instanceof Player) {
            Player player = (Player)livingEntity;
            if (event.getItem().getItem() instanceof BowItem) {
                BOW_TICKS.put(player.getUUID(), 0);
            }
        }
    }

    @SubscribeEvent
    public static void onUseTick(LivingEntityUseItemEvent.Tick event) {
        LivingEntity livingEntity = event.getEntity();
        if (!(livingEntity instanceof Player)) {
            return;
        }
        Player player = (Player)livingEntity;
        if (!(event.getItem().getItem() instanceof BowItem) || SoulArmorEvents.pieces(player) < 4) {
            return;
        }
        int ticks = BOW_TICKS.merge(player.getUUID(), 1, Integer::sum);
        if (ticks % 5 == 0) {
            event.setDuration(Math.max(0, event.getDuration() - 1));
        }
    }

    @SubscribeEvent
    public static void onUseStop(LivingEntityUseItemEvent.Stop event) {
        LivingEntity livingEntity = event.getEntity();
        if (livingEntity instanceof Player) {
            Player player = (Player)livingEntity;
            BOW_TICKS.remove(player.getUUID());
        }
    }

    @SubscribeEvent
    public static void onArrowLoose(ArrowLooseEvent event) {
        BOW_TICKS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        LAST_SYNCED.remove(id);
        SHIELDS.remove(id);
        ADAPTATION.remove(id);
        LAST_HURT.remove(id);
        HURT_TICK.remove(id);
        clearShieldBudget(id);
        BOW_TICKS.remove(id);
        FLIGHT_GRANTED.remove(id);
    }

    @SubscribeEvent
    public static void onDrops(LivingDropsEvent event) {
        LivingEntity livingEntity = event.getEntity();
        if (!(livingEntity instanceof Player)) {
            return;
        }
        Player player = (Player)livingEntity;
        if (player.level().getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY)) {
            return;
        }
        event.getDrops().removeIf(drop -> drop.getItem().getItem() instanceof SoulArmorItem);
    }

    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        Player original = event.getOriginal();
        Player player = event.getEntity();
        ShieldState state = SHIELDS.get(original.getUUID());
        if (state != null) state.clearHealthObservation();
        clearShieldBudget(original.getUUID());
        if (original.level().getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY)) {
            return;
        }
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            ItemStack stack = original.getItemBySlot(slot);
            if (!(stack.getItem() instanceof SoulArmorItem) || !player.getItemBySlot(slot).isEmpty()) continue;
            player.setItemSlot(slot, stack.copy());
        }
    }

    private static ShieldState shieldState(Player player) {
        return SHIELDS.computeIfAbsent(player.getUUID(), key -> new ShieldState());
    }

    private static boolean isInCombat(Player player, long now) {
        Long last = LAST_HURT.get(player.getUUID());
        if (last != null && now - last <= 200L) {
            return true;
        }
        for (LivingEntity nearby : player.level().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(16.0), entity -> entity instanceof Mob && entity.isAlive())) {
            Mob mob;
            if (!(nearby instanceof Mob) || (mob = (Mob)nearby).getTarget() != player) continue;
            return true;
        }
        return false;
    }

    /** 当前改血适应层数（诊断用）。 */
    public static int adaptStage(Player player) {
        return adaptStage(player, FAMILY_SOUL);
    }

    public static int adaptStage(Player player, String family) {
        if (player == null) return 0;
        Map<String, AdaptState> perPlayer = ADAPTATION.get(player.getUUID());
        if (perPlayer == null) return 0;
        AdaptState state = perPlayer.get(family);
        return state == null ? 0 : state.stage;
    }

    /**
     * 取某伤害家族的当前适应系数（1.0 = 无减伤，0.0 = 完全免疫）。
     *
     * <p>超过 {@link #ADAPT_MEMORY_TICKS}（30 秒）未受同类伤害时整层清零 ——
     * 这既是「记忆遗忘」，也避免玩家挂机半小时后仍带着满层免疫。
     */
    private static float adaptationFactor(Player player, long now, String family) {
        if (player == null) return 1.0f;
        Map<String, AdaptState> perPlayer = ADAPTATION.get(player.getUUID());
        if (perPlayer == null) return 1.0f;
        AdaptState state = perPlayer.get(family);
        if (state == null) return 1.0f;

        if (now - state.lastHitTick > ADAPT_MEMORY_TICKS) {
            // 记忆过期：整层清零，重新开始适应
            state.stage = 0;
            state.hits = 0;
            return 1.0f;
        }
        return Math.max(0.0f, 1.0f - 0.2f * (float) state.stage);
    }

    /** 兼容旧签名：按灵魂家族取系数。 */
    private static float adaptationFactor(Player player, long now) {
        return adaptationFactor(player, now, FAMILY_SOUL);
    }

    /**
     * 供外部直写路径调用：记录一次受击，推进改血适应。
     *
     * <p>OP 级改血攻击不走 {@code LivingHurtEvent}，适应必须由写入层主动推进，
     * 否则永远不会叠层 —— 表现为「尾杀打穿、适应无效」。
     */
    public static void noteIncomingHit(Player player) {
        noteIncomingHit(player, FAMILY_SOUL);
    }

    /**
     * 按指定伤害家族记录一次受击。
     *
     * @param family 伤害家族（灵魂/物理），各家族独立累计与超时
     */
    public static void noteIncomingHit(Player player, String family) {
        if (player == null || player.level() == null) return;
        if (player.level().isClientSide) return;
        LAST_HURT.put(player.getUUID(), player.level().getGameTime());
        SoulArmorEvents.noteAdaptation(player, player.level().getGameTime(), family);
    }

    /**
     * 记录一次受击：<b>按次数</b>推进该伤害家族的适应层数。
     *
     * <p>三条规则：
     * <ol>
     *   <li><b>按受击次数</b>累加，不按 tick 限速 —— OP 级改血攻击会在同一 tick
     *       连写 10~20 次，按 tick 限速永远追不上；</li>
     *   <li><b>按伤害家族</b>分别累计 —— 灵魂伤害与物理伤害互不占层；</li>
     *   <li><b>30 秒记忆窗口</b> —— 超时未受同族伤害则整层清零重新开始。</li>
     * </ol>
     */
    private static void noteAdaptation(Player player, long now, String family) {
        if (player == null) return;
        Map<String, AdaptState> perPlayer = ADAPTATION
                .computeIfAbsent(player.getUUID(), k -> new java.util.concurrent.ConcurrentHashMap<>());
        AdaptState state = perPlayer.computeIfAbsent(family, k -> new AdaptState());

        if (now - state.lastHitTick > ADAPT_MEMORY_TICKS) {
            // 记忆过期：重新开始
            state.stage = 0;
            state.hits = 0;
        }
        state.stage = Math.min(ADAPT_MAX_STAGE, state.stage + 1);
        state.hits++;
        state.lastHitTick = now;
    }

    /** 兼容旧签名：按灵魂家族记录。 */
    private static void noteAdaptation(Player player, long now) {
        noteAdaptation(player, now, FAMILY_SOUL);
    }

    private static boolean isEnvironmentDamage(DamageSource source) {
        return source.is(DamageTypes.STARVE) || source.is(DamageTypes.CRAMMING) || source.is(DamageTypes.IN_WALL) || source.is(DamageTypes.DROWN) || source.is(DamageTypes.FREEZE);
    }

    private static boolean isNormalProjectile(DamageSource source) {
        return source.is(DamageTypeTags.IS_PROJECTILE) || source.getDirectEntity() instanceof Projectile;
    }

    private static boolean isSoul(DamageSource source) {
        return source.is(SOUL_DAMAGE);
    }

    private static boolean isMagic(DamageSource source) {
        if (source.is(DamageTypes.MAGIC) || source.is(DamageTypes.INDIRECT_MAGIC)) {
            return true;
        }
        try {
            ResourceLocation id = source.typeHolder().unwrapKey().map(key -> key.location()).orElse(null);
            if (id == null) {
                return false;
            }
            String path = id.getPath();
            return path.contains("magic") || path.contains("spell");
        }
        catch (Throwable ignored) {
            return false;
        }
    }

    /** A write already handled by the vanilla health gate must not be billed at the observer. */
    public static void acceptBaseHealthWrite(Player player, float value) {
        shieldState(player).baseHealth = value;
    }

    public static void restoreAfterWrite(Player player) {
        restoreAfterWrite(player, null);
    }

    public static void restoreAfterWrite(Player player, EntityDataAccessor<?> changed) {
        if (!isShieldRewriting() && shieldGateActive(player)) {
            settleHealth(player, false, changed);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof Player player) || !shieldGateActive(player)) return;
        float before = player.getHealth();
        if (Float.isFinite(before) && before > 0.0F) return;
        settleHealth(player, false, null);
        float after = player.getHealth();
        LOGGER.debug("Shield lethal health check before={} after={} base={} shield={}",
                before, after, baseHealth(player), shieldOf(player));
        if (Float.isFinite(after) && after > 0.0F) event.setCanceled(true);
    }

    public static float applyHealthCompensation(Player player, float value) {
        if (UNPROTECTED_HEALTH_READ.get() == player) return value;
        if (player.level().isClientSide) {
            float authority = SoulShieldClientState.effectiveHealth(player);
            if (!Float.isFinite(authority) || !hasSet4(player)) return value;
            float observed = unprotectedHealth(player);
            return Float.isFinite(observed) ? value + (authority - observed) : value;
        }
        ShieldState state = SHIELDS.get(player.getUUID());
        if (state == null || state.compensatedDeficit <= 0.0F || !shieldGateActive(player)) return value;
        float base = baseHealth(player);
        float observed = unprotectedHealth(player);
        if (!Float.isFinite(base) || !Float.isFinite(observed)) return value;
        float deficit = Math.max(0.0F, base - observed);
        return value + Math.min(deficit, state.compensatedDeficit);
    }

    private static float baseHealth(Player player) {
        return player.getEntityData().get(LivingEntityAccessor.shatter$getDataHealthId());
    }

    private static float unprotectedHealth(Player player) {
        Player previous = UNPROTECTED_HEALTH_READ.get();
        UNPROTECTED_HEALTH_READ.set(player);
        try {
            return player.getHealth();
        } finally {
            if (previous == null) {
                UNPROTECTED_HEALTH_READ.remove();
            } else {
                UNPROTECTED_HEALTH_READ.set(previous);
            }
        }
    }

    private static void settleHealth(Player player, boolean endOfTick, EntityDataAccessor<?> changed) {
        // 有效血量可能在本次扣盾前已经降到零。只用已进入死亡流程的标记阻止重复结算。
        if (player.isRemoved() || player.deathTime > 0 || player.dead) return;
        ShieldState state = shieldState(player);
        float base = baseHealth(player);
        if (!Float.isFinite(base)) {
            // 绕过 SynchedEntityData.set 的写入仍可能触发同步回调。只允许回到上次有效值。
            float saved = Math.min(state.baseHealth, player.getMaxHealth());
            if (base == Float.POSITIVE_INFINITY || !Float.isFinite(saved) || saved <= 0.0F
                    || !absorbInvalidHealthWrite(player)) return;
            base = rewriteBaseHealth(player, saved);
            if (!Float.isFinite(base)) return;
        } else if (base < state.baseHealth && !isSoulWriteInProgress()) {
            // A direct write may store a negative number. Only existing base health can be lost.
            float drop = state.baseHealth - Math.max(0.0F, base);
            float remain = absorbIncoming(player, drop, true);
            noteIncomingHit(player);
            float restored = Math.max(0.0F, Math.min(player.getMaxHealth(), state.baseHealth - remain));
            if (restored > base) base = rewriteBaseHealth(player, restored);
        }
        state.baseHealth = base;
        settleEffectiveHealth(player, state, base, unprotectedHealth(player), endOfTick, changed);
    }

    private static float rewriteBaseHealth(Player player, float value) {
        beginShieldRewrite();
        try {
            player.getEntityData().set(LivingEntityAccessor.shatter$getDataHealthId(), value);
            return baseHealth(player);
        } finally {
            endShieldRewrite();
        }
    }

    private static void settleEffectiveHealth(Player player, ShieldState state, float base,
                                              float effective, boolean endOfTick, EntityDataAccessor<?> changed) {
        if ((effective <= 0.0F || Float.isNaN(effective)) && restoreInvalidOffset(player, state, changed)) return;
        if (!Float.isFinite(effective)) return;
        float deficit = Math.max(0.0F, base - effective);
        if (Float.isNaN(state.effectiveDeficit)) state.effectiveDeficit = deficit;
        float additional = deficit - state.effectiveDeficit;
        if (additional > 0.0F) {
            state.effectiveDeficit = deficit;
            state.recoveringSince = Long.MIN_VALUE;
            if (!isSoulWriteInProgress()) {
                compensateEffectiveLoss(player, state, effective, deficit, additional, changed);
                noteIncomingHit(player);
            }
        } else if (additional == 0.0F) {
            state.recoveringSince = Long.MIN_VALUE;
        } else if (endOfTick) {
            long now = player.level().getGameTime();
            // Retain settled loss through temporary resets. A sustained recovery retires it.
            if (state.recoveringSince == now - 1L) {
                state.effectiveDeficit = deficit;
                state.compensatedDeficit = Math.min(state.compensatedDeficit, deficit);
                state.recoveringSince = Long.MIN_VALUE;
            } else {
                state.recoveringSince = now;
            }
        }
    }

    private static void compensateEffectiveLoss(Player player, ShieldState state, float effective,
                                                float deficit, float loss, EntityDataAccessor<?> changed) {
        float mitigated = Math.min(capForWrite(true), applyArmorResistances(player, loss, FAMILY_SOUL));
        float paid = Math.min(mitigated, availableShield(state, shieldBudgetUsed(player, player.level().getGameTime())));
        float prevented = loss - (mitigated - paid);
        if (prevented <= 0.0F) return;

        float previous = state.compensatedDeficit;
        state.compensatedDeficit = Math.min(deficit, previous + prevented);
        float expected = state.baseHealth - (deficit - state.compensatedDeficit);
        float verified = player.getHealth();
        if (!Float.isFinite(verified) || verified <= effective + previous
                || Math.abs(verified - expected) > 0.001F) {
            state.compensatedDeficit = previous;
            // 外层读数可能又被最大生命值截断。只校正本次发生变化且经回读证实的负偏移。
            if (!settleSyncedOffset(player, state, changed, effective, expected)) {
                if (effective <= 0.0F) LOGGER.debug("Shield settlement rejected observed={} expected={}", effective, expected);
                return;
            }
        }
        float charged = absorbWithShield(player, paid);
        if (effective <= 0.0F) {
            LOGGER.debug("Shield health settlement observed={} loss={} afterAdaptation={} paid={} actual={}",
                    effective, loss, mitigated, charged, player.getHealth());
        }
    }

    /** 仅取当前回调的浮点项。原写入方负责标脏与同步，避免再次触发 set 的回调。 */
    @SuppressWarnings("unchecked")
    private static SynchedEntityData.DataItem<Float> changedFloat(Player player, EntityDataAccessor<?> changed) {
        if (changed == null || changed.equals(LivingEntityAccessor.shatter$getDataHealthId())
                || changed.getSerializer() != EntityDataSerializers.FLOAT
                || !(player.level() instanceof ServerLevel level) || !level.getServer().isSameThread()) return null;
        SynchedEntityDataAccessor data = (SynchedEntityDataAccessor) player.getEntityData();
        return data.shatter$getItem((EntityDataAccessor<Float>) changed);
    }

    private static boolean restoreInvalidOffset(Player player, ShieldState state, EntityDataAccessor<?> changed) {
        SynchedEntityData.DataItem<Float> item = changedFloat(player, changed);
        if (item == null) return false;
        float original = item.getValue();
        if (Float.isFinite(original) || original == Float.POSITIVE_INFINITY) return false;
        float expected = state.baseHealth - state.effectiveDeficit;
        if (!Float.isFinite(expected) || expected <= 0.0F) return false;

        // 异常值无法按比例折算。仅当恢复默认值能准确还原受击前的血量时，才允许扣盾。
        boolean committed = false;
        try {
            item.setValue(0.0F);
            if (!item.isSetToDefault()) return false;
            float actual = unprotectedHealth(player);
            if (!Float.isFinite(actual) || Math.abs(actual - expected) > 0.001F
                    || baseHealth(player) != state.baseHealth) return false;
            committed = absorbInvalidHealthWrite(player);
            return committed;
        } finally {
            if (!committed) item.setValue(original);
        }
    }

    private static boolean settleSyncedOffset(Player player, ShieldState state, EntityDataAccessor<?> changed,
                                              float effective, float expected) {
        if (!Float.isFinite(expected) || expected <= effective + state.compensatedDeficit) return false;
        SynchedEntityData.DataItem<Float> item = changedFloat(player, changed);
        if (item == null) return false;
        float original = item.getValue();
        if (!Float.isFinite(original) || original >= 0.0F) return false;

        boolean committed = false;
        try {
            item.setValue(0.0F);
            if (!item.isSetToDefault()) return false;
            float neutral = unprotectedHealth(player);
            if (!Float.isFinite(neutral) || neutral < expected || neutral > state.baseHealth) return false;
            // 保留破盾后应落到血量上的部分。用实测变化计算比例，兼容多层读数。
            float fraction = (neutral - expected) / (neutral - effective);
            if (fraction > 0.0F) item.setValue(original * fraction);
            float actual = unprotectedHealth(player);
            if (!Float.isFinite(actual) || Math.abs(actual - expected) > 0.001F
                    || baseHealth(player) != state.baseHealth) return false;

            state.effectiveDeficit = Math.max(0.0F, state.baseHealth - actual);
            state.compensatedDeficit = 0.0F;
            committed = true;
            return true;
        } finally {
            if (!committed) item.setValue(original);
        }
    }

    /** 护盾每 tick 承伤预算的记账（tick, 已用量）。 */
    private static final java.util.Map<UUID, Long> SHIELD_BUDGET_TICK = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<UUID, Float> SHIELD_BUDGET_USED = new java.util.concurrent.ConcurrentHashMap<>();

    private record ShieldSync(float shield, float health) {}

    private static final class ShieldState {
        float value;
        float baseHealth = Float.NaN;
        float effectiveDeficit = Float.NaN;
        float compensatedDeficit;
        long recoveringSince = Long.MIN_VALUE;
        long invalidWriteTick = Long.MIN_VALUE;

        void clearHealthObservation() {
            baseHealth = Float.NaN;
            effectiveDeficit = Float.NaN;
            compensatedDeficit = 0.0F;
            recoveringSince = Long.MIN_VALUE;
            invalidWriteTick = Long.MIN_VALUE;
        }
    }

    /**
     * 某一「伤害家族」的适应状态。
     *
     * <p>按家族分键是关键：灵魂伤害和普通物理伤害的适应互不相干，
     * 不能共用一个层数，否则打几下小怪就把改血适应的层数用掉了。
     */
    private static final class AdaptState {
        int stage;
        /** 该家族最近一次受击的 tick。 */
        long lastHitTick;
        /** 该家族累计受击次数（诊断用）。 */
        long hits;
    }
}

