package wither_title.maiden;

import java.util.WeakHashMap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import software.bernie.geckolib.animatable.GeoReplacedEntity;
import software.bernie.geckolib.constant.DataTickets;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.core.animation.AnimationController;
import software.bernie.geckolib.core.animation.AnimationState;
import software.bernie.geckolib.core.animation.RawAnimation;
import software.bernie.geckolib.core.object.PlayState;
import software.bernie.geckolib.util.GeckoLibUtil;
import wither_title.WitherTitleHelper;

/**
 * 未定义凋灵娘化模型的 GeckoLib 动画状态机。
 * 单例替换原版凋灵实体类型，具体动作按每只 Boss 自己的运动/受击记录切换。
 */
@Mod.EventBusSubscriber(modid = "malice_enhanced", value = Dist.CLIENT)
public final class MaidenAnimations implements GeoReplacedEntity {
    private static final RawAnimation IDLE = RawAnimation.begin().thenLoop("idle");
    private static final RawAnimation WALK = RawAnimation.begin().thenLoop("walk");
    private static final RawAnimation RUN = RawAnimation.begin().thenLoop("run");
    private static final RawAnimation FLY = RawAnimation.begin().thenLoop("fly");
    private static final RawAnimation ARRIVAL = RawAnimation.begin().thenPlay("Coronation");
    private static final RawAnimation NOVA = RawAnimation.begin().thenPlay("WitherNova");
    private static final RawAnimation BARRAGE = RawAnimation.begin().thenPlay("WitherBarrage");
    private static final RawAnimation SWING = RawAnimation.begin().thenPlay("swing_hand");
    private static final RawAnimation HURT = RawAnimation.begin().thenPlay("attacked");
    private static final RawAnimation DEATH = RawAnimation.begin().thenPlayAndHold("death");

    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    private static final WeakHashMap<WitherBoss, Motion> MOTIONS = new WeakHashMap<>();

    @SubscribeEvent
    public static void onSkull(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide() || !(event.getEntity() instanceof WitherSkull skull)) {
            return;
        }
        Entity owner = skull.getOwner();
        if (owner instanceof WitherBoss boss && WitherTitleHelper.isUndefinedWither(boss)) {
            MOTIONS.computeIfAbsent(boss, key -> new Motion()).lastShot = boss.tickCount;
        }
    }

    @Override
    public EntityType<?> getReplacingEntityType() {
        return EntityType.WITHER;
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return this.cache;
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(this, "body", 3, this::animate));
    }

    private PlayState animate(AnimationState<MaidenAnimations> state) {
        Object data = state.getData(DataTickets.ENTITY);
        if (!(data instanceof WitherBoss boss)) {
            return PlayState.STOP;
        }
        if (WitherTitleHelper.isFinalSkill(boss)) {
            return state.setAndContinue(DEATH);
        }
        Motion motion = MOTIONS.computeIfAbsent(boss, key -> new Motion());
        int tick = boss.tickCount;
        boolean nova = WitherTitleHelper.getPhaseTicks(boss) > 0 || boss.isNoGravity();
        boolean hurt = boss.getHealth() < motion.lastHealth;
        boolean swing = boss.swinging && !motion.swinging;
        motion.lastHealth = boss.getHealth();
        motion.swinging = boss.swinging;
        if (nova && !motion.nova) {
            motion.play(NOVA, tick, 64);
        }
        motion.nova = nova;
        if (motion.action == NOVA && tick < motion.actionUntil) {
            return state.setAndContinue(NOVA);
        }
        if (WitherTitleHelper.isDiveGhost(boss) || nova) {
            motion.actionUntil = 0;
            return state.setAndContinue(FLY);
        }
        if (tick < 72 && motion.action == null) {
            motion.play(ARRIVAL, tick, 72);
        }
        if (motion.action == ARRIVAL && tick < motion.actionUntil) {
            return state.setAndContinue(ARRIVAL);
        }
        if (tick - motion.lastShot <= 5 && (motion.action != BARRAGE || tick >= motion.actionUntil)) {
            motion.play(BARRAGE, tick, 56);
            motion.lastShot = -100;
        } else if (motion.action != BARRAGE || tick >= motion.actionUntil) {
            if (swing) {
                motion.play(SWING, tick, 8);
            } else if (hurt) {
                motion.play(HURT, tick, 8);
            }
        }
        if (tick < motion.actionUntil) {
            return state.setAndContinue(motion.action);
        }
        double speed = boss.position().distanceToSqr(boss.xo, boss.yo, boss.zo);
        if (speed < 4.0E-4) {
            return state.setAndContinue(IDLE);
        }
        if (!boss.onGround()) {
            return state.setAndContinue(FLY);
        }
        return state.setAndContinue(speed > 0.04 ? RUN : WALK);
    }

    private static final class Motion {
        int lastShot = -100;
        int actionUntil;
        float lastHealth = Float.NaN;
        boolean nova;
        boolean swinging;
        RawAnimation action;

        void play(RawAnimation clip, int tick, int duration) {
            this.action = clip;
            this.actionUntil = tick + duration;
        }
    }
}
