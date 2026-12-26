package wither_title;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;
import java.util.UUID;

/**
 * 凋灵演出用的纯视觉实体（只存在于服务端逻辑 + 客户端自绘，无碰撞、不可选中、不存档）。
 * <p>
 * 用实体而不是纯粒子，是为了让客户端能拿到"生命周期进度 p"，
 * 从而按一条时间轴做缩放/淡出/旋转（粒子做不到这种可控曲线）。
 * 4 种形态见 {@code KIND_*}，绘制见 {@code wither_title.client.WitherShowEffectRenderer}。
 */
public class WitherShowEffectEntity extends Entity {
    /** 余烬环 + 火柱（橙色爆燃） */
    public static final int KIND_EMBER_RING = 0;
    /** 霜环（蓝色扩散） */
    public static final int KIND_FROST_RING = 1;
    /** 落雷预警圈（金色闪烁） */
    public static final int KIND_ZAP_MARK = 2;
    /** 半血阶段护壳（跟随本体） */
    public static final int KIND_PHASE_SHELL = 3;
    /** 灵魂巨剑（6 帧动画，从天上砸下来） */
    public static final int KIND_SOUL_SWORD = 4;
    /** 灵魂新星（落地冲击的地面扩散环） */
    public static final int KIND_SOUL_NOVA = 5;

    private static final EntityDataAccessor<Integer> KIND =
            SynchedEntityData.defineId(WitherShowEffectEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> SIZE =
            SynchedEntityData.defineId(WitherShowEffectEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> LIFE =
            SynchedEntityData.defineId(WitherShowEffectEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Optional<UUID>> ATTACH_TO =
            SynchedEntityData.defineId(WitherShowEffectEntity.class, EntityDataSerializers.OPTIONAL_UUID);

    public WitherShowEffectEntity(EntityType<? extends WitherShowEffectEntity> type, Level level) {
        super(type, level);
        this.noPhysics = true;
        this.setNoGravity(true);
        this.setInvisible(false);
    }

    /** 在固定坐标生成一发视觉特效（只走服务端，客户端由同步数据驱动）。返回实体以便后续移动。 */
    public static WitherShowEffectEntity spawn(Level level, Vec3 pos, int kind, float size, int lifeTicks) {
        if (level.isClientSide) return null;
        WitherShowEffectEntity effect = new WitherShowEffectEntity(WitherTitleEntities.WITHER_SHOW_EFFECT.get(), level);
        effect.moveTo(pos.x, pos.y, pos.z);
        effect.init(kind, size, lifeTicks, null);
        level.addFreshEntity(effect);
        return effect;
    }

    /** 生成并绑定到某个实体（护壳跟随凋灵本体所在位置）。 */
    public static void attach(Level level, Vec3 pos, int kind, float size, int lifeTicks, UUID attachTo) {
        if (level.isClientSide) return;
        WitherShowEffectEntity effect = new WitherShowEffectEntity(WitherTitleEntities.WITHER_SHOW_EFFECT.get(), level);
        effect.moveTo(pos.x, pos.y, pos.z);
        effect.init(kind, size, lifeTicks, attachTo);
        level.addFreshEntity(effect);
    }

    private void init(int kind, float size, int lifeTicks, UUID attachTo) {
        this.entityData.set(KIND, kind);
        this.entityData.set(SIZE, size);
        this.entityData.set(LIFE, lifeTicks);
        if (attachTo != null) this.entityData.set(ATTACH_TO, Optional.of(attachTo));
    }

    public int kind() {
        return this.entityData.get(KIND);
    }

    public float size() {
        return this.entityData.get(SIZE);
    }

    public int life() {
        return this.entityData.get(LIFE);
    }

    /** 被跟随实体的 UUID；没有则为 null。 */
    public UUID attachTo() {
        return this.entityData.get(ATTACH_TO).orElse(null);
    }

    /** 生命周期进度：0 = 刚生成，1 = 即将消失。 */
    public float progress(float partialTick) {
        int life = Math.max(1, this.life());
        return Math.min(1.0F, (this.tickCount + partialTick) / (float) life);
    }

    @Override
    protected void defineSynchedData() {
        this.entityData.define(KIND, 0);
        this.entityData.define(SIZE, 3.0F);
        this.entityData.define(LIFE, 30);
        this.entityData.define(ATTACH_TO, Optional.empty());
    }

    @Override
    public void tick() {
        super.tick();
        if (this.level().isClientSide) return;
        if (this.tickCount >= this.life()) this.discard();
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        // 纯演出实体不存档
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        // 纯演出实体不存档
    }

    @Override
    public boolean shouldBeSaved() {
        return false;
    }

    @Override
    public boolean isPickable() {
        return false;
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distanceSqr) {
        return true;
    }
}
