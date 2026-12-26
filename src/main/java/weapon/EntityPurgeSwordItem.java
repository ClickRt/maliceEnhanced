package weapon;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.Tier;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import weapon.starcrystal.StarCoronaServantAllay;
import wither_title.WitherTitleEventHandler;
import wither_title.WitherTitleHelper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/**
 * 荡魔之刃（{@code entity_purge_sword}）。
 *
 * <p>准星指到谁就抹掉谁，连坐骑/乘客整条链路一起清；对「无从认知」凋灵走
 * {@link WitherTitleEventHandler#purgeUndefinedWither} 的深度清除路径。
 * 玩家、已驯服的宠物、星冕仆从悦灵属于保护区，不会被清掉。
 */
public class EntityPurgeSwordItem extends SwordItem {

    private static final double RANGE = 128.0;

    /** 面板数值高得离谱，但真正生效的是 deepPurge，不走常规伤害流程。 */
    private static final Tier PURGE_TIER = new Tier() {
        @Override
        public int getUses() {
            return -1;
        }

        @Override
        public float getSpeed() {
            return 7.0F;
        }

        @Override
        public float getAttackDamageBonus() {
            return 30.0F;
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

    public EntityPurgeSwordItem() {
        super(PURGE_TIER, 5, -2.4F, new Item.Properties().fireResistant().durability(-1));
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
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.success(stack);
        if (!(player instanceof ServerPlayer sp)) return InteractionResultHolder.pass(stack);

        Entity target = pickTarget(sp);
        if (target == null) {
            sp.displayClientMessage(Component.translatable("purge.malice_enhanced.no_target"), true);
            return InteractionResultHolder.fail(stack);
        }

        Vec3 beamEnd = target.getBoundingBox().getCenter();
        if (!(sp.level() instanceof ServerLevel serverLevel)) return InteractionResultHolder.fail(stack);

        if (target instanceof WitherBoss wither && WitherTitleHelper.isUndefinedWither(wither)) {
            if (WitherTitleEventHandler.purgeUndefinedWither(wither, serverLevel)) {
                fireBeam(sp, beamEnd);
                sp.displayClientMessage(
                        Component.translatable("purge.malice_enhanced.boss").withStyle(s -> s.withColor(12183787)),
                        false);
                return InteractionResultHolder.success(stack);
            }
            sp.displayClientMessage(Component.translatable("purge.malice_enhanced.failed"), true);
            return InteractionResultHolder.fail(stack);
        }

        List<Entity> stackEnts = ridingStack(target);
        List<Entity> purgeable = new ArrayList<>();
        for (Entity entity : stackEnts) {
            if (isProtected(entity)) continue;
            purgeable.add(entity);
        }
        if (purgeable.isEmpty()) {
            sp.displayClientMessage(
                    Component.translatable("purge.malice_enhanced.protected", target.getDisplayName())
                            .withStyle(s -> s.withColor(0xFFA0A0)),
                    true);
            return InteractionResultHolder.fail(stack);
        }

        int erased = 0;
        for (Entity entity : purgeable) {
            if (deepPurge(entity, serverLevel)) erased++;
        }
        if (erased <= 0) {
            sp.displayClientMessage(Component.translatable("purge.malice_enhanced.failed"), true);
            return InteractionResultHolder.fail(stack);
        }

        fireBeam(sp, beamEnd);
        MutableComponent message = erased == 1
                ? Component.translatable("purge.malice_enhanced.done", target.getDisplayName())
                : Component.translatable("purge.malice_enhanced.done_stack", target.getDisplayName(), erased);
        sp.displayClientMessage(message.withStyle(s -> s.withColor(10217632)), true);
        return InteractionResultHolder.success(stack);
    }

    @Nullable
    private static Entity pickTarget(ServerPlayer player) {
        Level level = player.level();
        Vec3 eye = player.getEyePosition(1.0F);
        Vec3 look = player.getViewVector(1.0F);
        Vec3 far = eye.add(look.x * RANGE, look.y * RANGE, look.z * RANGE);
        BlockHitResult blockHit = level.clip(new ClipContext(
                eye, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        Vec3 end = blockHit.getType() == HitResult.Type.BLOCK ? blockHit.getLocation() : far;

        AABB searchBox = player.getBoundingBox()
                .expandTowards(look.x * RANGE, look.y * RANGE, look.z * RANGE)
                .inflate(2.0);
        Entity best = null;
        double bestDist = Double.MAX_VALUE;
        for (Entity candidate : level.getEntities(player, searchBox,
                e -> e != player && !(e instanceof Player) && e.isPickable())) {
            Entity hit = candidate.isPassenger() ? candidate.getRootVehicle() : candidate;
            if (hit == null) continue;
            Optional<Vec3> clip = hit.getBoundingBox()
                    .inflate(Math.max(0.3, hit.getPickRadius()))
                    .clip(eye, end);
            if (clip.isEmpty()) continue;
            double dist = clip.get().distanceToSqr(eye);
            if (dist < bestDist) {
                bestDist = dist;
                best = candidate;
            }
        }
        return best;
    }

    /** 目标 + 它上面坐的、它坐着的，整条链路。 */
    private static List<Entity> ridingStack(Entity e) {
        List<Entity> out = new ArrayList<>();
        LinkedHashSet<Entity> seen = new LinkedHashSet<>();
        Entity root = e.isPassenger() ? e.getRootVehicle() : e;
        collectPassengers(root, out, seen);
        return out;
    }

    private static void collectPassengers(Entity e, List<Entity> out, LinkedHashSet<Entity> seen) {
        if (e == null || !seen.add(e)) return;
        out.add(e);
        for (Entity p : e.getPassengers()) {
            collectPassengers(p, out, seen);
        }
    }

    @Override
    public boolean hurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        if (!target.level().isClientSide && attacker instanceof ServerPlayer sp
                && target.level() instanceof ServerLevel serverLevel) {
            if (target instanceof WitherBoss wither && WitherTitleHelper.isUndefinedWither(wither)) {
                if (WitherTitleEventHandler.purgeUndefinedWither(wither, serverLevel)) {
                    sp.displayClientMessage(
                            Component.translatable("purge.malice_enhanced.boss").withStyle(s -> s.withColor(12183787)),
                            false);
                } else {
                    sp.displayClientMessage(Component.translatable("purge.malice_enhanced.failed"), true);
                }
            } else if (!isProtected(target)) {
                for (Entity e : ridingStack(target)) {
                    if (isProtected(e)) continue;
                    deepPurge(e, serverLevel);
                }
            }
        }
        return super.hurtEnemy(stack, target, attacker);
    }

    private static boolean isProtected(Entity e) {
        if (e instanceof Player) return true;
        if (e instanceof TamableAnimal tamable && tamable.isTame()) return true;
        return e instanceof StarCoronaServantAllay;
    }

    /**
     * 抹除一条实体：先 discard，失败再退到 setRemoved / remove，
     * 最后从区块实体表里硬摘，保证「真的没了」。
     */
    private static boolean deepPurge(Entity target, ServerLevel level) {
        if (target == null || target.isRemoved()) return false;
        // 非有限血量代理（本体为非 Entity 控制器）：先走泛化消亡通道，连本体一起清。
        if (target instanceof LivingEntity living && !Float.isFinite(living.getHealth())) {
            if (com.enchantmentSkill.health.ProxyControllerProbe.tryBanish(living, null)) {
                com.enchantmentSkill.health.ProxyControllerProbe.forceFinish(living.getId());
                Vec3 c = target.getBoundingBox().getCenter();
                level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, c.x, c.y, c.z, 40, 0.35, 0.45, 0.35, 0.12);
                level.playSound(null, c.x, c.y, c.z, SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 1.0F, 0.7F);
                return true;
            }
        }
        Vec3 p = target.getBoundingBox().getCenter();
        level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, p.x, p.y, p.z, 40, 0.35, 0.45, 0.35, 0.12);
        level.sendParticles(ParticleTypes.SOUL, p.x, p.y, p.z, 25, 0.3, 0.4, 0.3, 0.02);
        level.playSound(null, p.x, p.y, p.z, SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 1.0F, 0.7F);

        WitherTitleHelper.beginSelfRemoval();
        try {
            try {
                target.discard();
            } catch (Throwable ignored) {
            }
            if (!target.isRemoved()) {
                try {
                    target.setRemoved(Entity.RemovalReason.DISCARDED);
                } catch (Throwable ignored) {
                }
            }
            if (!target.isRemoved()) {
                try {
                    target.remove(Entity.RemovalReason.DISCARDED);
                } catch (Throwable ignored) {
                }
            }
        } finally {
            WitherTitleHelper.endSelfRemoval();
        }
        if (!target.isRemoved()) {
            try {
                level.getChunkSource().removeEntity(target);
            } catch (Throwable ignored) {
            }
        }
        return target.isRemoved();
    }

    /** 从眼睛到目标画一条灵魂粒子束 + 收尾音效。 */
    private static void fireBeam(ServerPlayer sp, Vec3 targetPos) {
        if (!(sp.level() instanceof ServerLevel level)) return;
        Vec3 eye = sp.getEyePosition(1.0F);
        Vec3 dir = targetPos.subtract(eye);
        double len = dir.length();
        if (len <= 1.0 || !Double.isFinite(len)) return;
        Vec3 step = dir.scale(1.0 / len);
        int samples = (int) Math.min(96.0, len);
        for (int i = 1; i <= samples; i++) {
            Vec3 p = eye.add(step.scale(i * len / samples));
            level.sendParticles(ParticleTypes.SOUL, p.x, p.y, p.z, 1, 0.0, 0.0, 0.0, 0.0);
        }
        level.playSound(null, targetPos.x, targetPos.y, targetPos.z,
                SoundEvents.ILLUSIONER_CAST_SPELL, SoundSource.MASTER, 0.8F, 1.6F);
    }

    @Override
    public Component getName(ItemStack stack) {
        if (stack.hasCustomHoverName()) return super.getName(stack);
        String text = Language.getInstance().getOrDefault(this.getDescriptionId());
        return WitherTitleHelper.gradientTextAnimated(text, 0xFF6B6B, 16767293, 7064439, 5084927,
                Style.EMPTY.withBold(true));
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.malice_enhanced.entity_purge_sword.desc.1")
                .withStyle(s -> s.withColor(9427186)));
        tooltip.add(Component.translatable("item.malice_enhanced.entity_purge_sword.desc.2")
                .withStyle(s -> s.withColor(10217632)));
        tooltip.add(Component.translatable("item.malice_enhanced.entity_purge_sword.desc.3")
                .withStyle(s -> s.withColor(13148392)));
        tooltip.add(Component.translatable("item.malice_enhanced.entity_purge_sword.desc.4")
                .withStyle(s -> s.withColor(0xB0B0B0)));
    }
}
