package weapon.entity;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkHooks;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.core.animatable.GeoAnimatable;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.core.animation.AnimationController;
import software.bernie.geckolib.core.animation.RawAnimation;
import software.bernie.geckolib.core.object.PlayState;
import software.bernie.geckolib.util.GeckoLibUtil;
import weapon.SoulBowItem;
import weapon.SoulHit;
import weapon.WeaponEntities;
import weapon.WeaponRegistries;

public class SingleHeadArrowEntity
extends Projectile
implements GeoEntity {
    public static final double BASE_SOUL_DAMAGE = 666.0;
    public static final double KILLS_PER_DAMAGE = 10.0;
    public static final float FULL_DRAW_VELOCITY = 8.0f;
    public static final int MAX_LIFE = 600;
    public static final int HITS_PER_TARGET = 10;
    public static final int HIT_INTERVAL = 2;
    public static final int STUCK_LIFE = 40;
    public static final double SWEEP_INFLATE = 1.2;
    public static final double TARGET_INFLATE = 0.6;
    public static final int FULL_DRAW_TICKS = 20;
    public static final int CHARGE_STEP_TICKS = 20;
    public static final int MAX_CHARGE_LEVEL = 9;
    public static final double JUDGE_PER_LEVEL = 0.3;
    public static final float SCALE_PER_LEVEL = 0.1f;
    public static final float BASE_RENDER_SCALE = 1.5f;
    public static final int LIFE_PER_LEVEL = 20;
    public static final double DAMAGE_PER_LEVEL = 5.0;
    public static final float VELOCITY_PER_LEVEL = 1.0f;
    public static final float FULL_CHARGE_EXPLOSION_RADIUS = 5.0f;
    public static final double FULL_CHARGE_EXPLOSION_DAMAGE = 1000.0;
    public static final int BLOCKADE_TICKS = 200;
    public static final String ANIM_STAR_SOUL_RELEASE = "star_soul_release";
    public static final String CONTROLLER_FLIGHT = "flight";
    private static final RawAnimation RELEASE = RawAnimation.begin().thenPlay("star_soul_release");
    private static final int ANIM_TICKS = 24;
    private static final EntityDataAccessor<Integer> DATA_CHARGE_LEVEL = SynchedEntityData.defineId(SingleHeadArrowEntity.class, (EntityDataSerializer)EntityDataSerializers.INT);
    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache((GeoAnimatable)this);
    private final Map<Integer, Integer> hits = new HashMap<Integer, Integer>();
    private final Set<UUID> countedKills = new HashSet<UUID>();
    private ItemStack sourceBow = ItemStack.EMPTY;
    private int bowKills;
    private boolean collapsing;
    private boolean stuck;
    private int stuckAge;

    public SingleHeadArrowEntity(EntityType<? extends SingleHeadArrowEntity> type, Level level) {
        super(type, level);
        this.setNoGravity(true);
    }

    public SingleHeadArrowEntity(Level level, LivingEntity shooter) {
        this(WeaponEntities.SINGLE_HEAD_ARROW.get(), level);
        this.setOwner(shooter);
        this.setPos(shooter.getX(), shooter.getEyeY() - 0.1, shooter.getZ());
    }

    public void setSourceBow(ItemStack bow) {
        this.sourceBow = bow == null ? ItemStack.EMPTY : bow;
        this.bowKills = SoulBowItem.getKills(this.sourceBow);
    }

    public static int chargeLevelForTicks(int useTicks) {
        if (useTicks < 20) {
            return 0;
        }
        return Mth.clamp((int)((useTicks - 20) / 20), (int)0, (int)9);
    }

    public void setChargeLevel(int level) {
        this.entityData.set(DATA_CHARGE_LEVEL, Mth.clamp((int)level, (int)0, (int)9));
    }

    public int getChargeLevel() {
        return (Integer)this.entityData.get(DATA_CHARGE_LEVEL);
    }

    public boolean isFullyCharged() {
        return this.getChargeLevel() >= 9;
    }

    protected void defineSynchedData() {
        this.entityData.define(DATA_CHARGE_LEVEL, 0);
    }

    public double getSoulDamage() {
        return 666.0 + (double)this.bowKills / 10.0 + 5.0 * (double)this.getChargeLevel();
    }

    public int getMaxLife() {
        return 600 + 20 * this.getChargeLevel();
    }

    public double getSweepInflate() {
        return 1.2 + 0.3 * (double)this.getChargeLevel();
    }

    public double getTargetInflate() {
        return 0.6 + 0.3 * (double)this.getChargeLevel();
    }

    public float getRenderScale() {
        return 1.5f + 0.1f * (float)this.getChargeLevel();
    }

    public boolean isStuck() {
        return this.stuck;
    }

    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController[]{new AnimationController((GeoAnimatable)this, CONTROLLER_FLIGHT, 0, state -> {
            if (this.tickCount <= 24) {
                return state.setAndContinue(RELEASE);
            }
            return PlayState.STOP;
        })});
    }

    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return this.cache;
    }

    public void tick() {
        boolean hitBlock;
        Vec3 motion;
        Vec3 to;
        super.tick();
        if (this.level().isClientSide) {
            this.clientTrail();
            return;
        }
        if (this.collapsing) {
            return;
        }
        this.continueCuts();
        if (this.stuck) {
            this.settleParticles();
            if (++this.stuckAge >= 40) {
                this.collapse(false);
            }
            return;
        }
        if (this.tickCount > this.getMaxLife()) {
            this.collapse(false);
            return;
        }
        Vec3 from = this.position();
        BlockHitResult blockHit = this.clipFullBlocks(from, to = from.add(motion = this.getDeltaMovement()));
        boolean bl = hitBlock = blockHit != null;
        if (hitBlock) {
            to = blockHit.getLocation();
        }
        this.pierceEntities(from, to);
        this.setPos(to.x, to.y, to.z);
        if (hitBlock) {
            if (this.isFullyCharged()) {
                this.explodeOnImpact(blockHit.getLocation());
                this.collapse(true);
            } else {
                this.stick();
            }
        }
    }

    private BlockHitResult clipFullBlocks(Vec3 from, Vec3 to) {
        Level level = this.level();
        return (BlockHitResult)BlockGetter.traverseBlocks((Vec3)from, (Vec3)to, level, (getter, pos) -> {
            BlockState state = getter.getBlockState(pos);
            if (!state.isCollisionShapeFullBlock(getter, pos)) {
                return null;
            }
            return state.getCollisionShape(getter, pos).clip(from, to, pos);
        }, getter -> null);
    }

    private void stick() {
        this.stuck = true;
        this.stuckAge = 0;
        this.setDeltaMovement(Vec3.ZERO);
        Level level = this.level();
        if (level instanceof ServerLevel) {
            ServerLevel server = (ServerLevel)level;
            server.sendParticles((ParticleOptions)ParticleTypes.END_ROD, this.getX(), this.getY(), this.getZ(), 26, 0.3, 0.3, 0.3, 0.06);
        }
    }

    private void pierceEntities(Vec3 from, Vec3 to) {
        AABB sweep = new AABB(from, to).inflate(this.getSweepInflate());
        for (LivingEntity target : this.level().getEntitiesOfClass(LivingEntity.class, sweep, this::canPierce)) {
            if (!target.getBoundingBox().inflate(this.getTargetInflate()).clip(from, to).isPresent() || this.hits.containsKey(target.getId())) continue;
            this.hits.put(target.getId(), 1);
            this.hitOnce(target, 1);
        }
    }

    /*
     * Enabled force condition propagation
     * Lifted jumps to return sites
     */
    private boolean canPierce(LivingEntity candidate) {
        if (candidate == this.getOwner()) return false;
        if (candidate.isSpectator()) {
            return false;
        }
        if (!candidate.isAlive()) return false;
        if (candidate.isRemoved()) {
            return false;
        }
        if (!(candidate instanceof Player)) return true;
        Player player = (Player)candidate;
        if (player.getAbilities().instabuild) return false;
        return true;
    }

    private void continueCuts() {
        if (this.hits.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<Integer, Integer>> it = this.hits.entrySet().iterator();
        while (it.hasNext()) {
            LivingEntity target;
            Map.Entry<Integer, Integer> entry = it.next();
            int done = entry.getValue();
            if (done >= 10) {
                it.remove();
                continue;
            }
            Entity entity = this.level().getEntity(entry.getKey().intValue());
            if (!(entity instanceof LivingEntity) || !(target = (LivingEntity)entity).isAlive() || target.isRemoved()) {
                it.remove();
                continue;
            }
            if (this.tickCount % 2 != 0) continue;
            entry.setValue(done + 1);
            this.hitOnce(target, done + 1);
        }
    }

    private void hitOnce(LivingEntity target, int hitIndex) {
        boolean applied = this.applySoulDamage(target, this.getSoulDamage());
        if (!applied) {
            return;
        }
        Level level = this.level();
        if (level instanceof ServerLevel) {
            ServerLevel server = (ServerLevel)level;
            double y = target.getY() + (double)target.getBbHeight() * 0.5;
            server.sendParticles((ParticleOptions)ParticleTypes.SOUL_FIRE_FLAME, target.getX(), y, target.getZ(), 26, 0.7, 0.7, 0.7, 0.03);
            server.sendParticles((ParticleOptions)ParticleTypes.END_ROD, target.getX(), y, target.getZ(), 14, 0.55, 0.55, 0.55, 0.12);
            server.sendParticles((ParticleOptions)ParticleTypes.FIREWORK, target.getX(), y, target.getZ(), 8, 0.45, 0.45, 0.45, 0.05);
        }
        if (hitIndex <= 1 || hitIndex >= 10) {
            this.playSound(SoundEvents.SOUL_ESCAPE, 0.7f, 1.6f);
        }
        this.recordKillIfDead(target);
    }

    private boolean applySoulDamage(LivingEntity target, double amount) {
        Entity owner = this.getOwner();
        DamageSource source;
        if (owner instanceof LivingEntity livingOwner) {
            source = this.damageSources().indirectMagic(this, livingOwner);
            livingOwner.setLastHurtMob(target);
        } else {
            source = this.damageSources().magic();
        }
        boolean applied;
        if (applied = SoulHit.apply(this.level(), owner, source, SoulHit.resolveTarget(target), (float)amount, 0.0f)) {
            target.addEffect(new MobEffectInstance((MobEffect)WeaponRegistries.RESISTANCE_BLOCKADE.get(), 200, 0));
        }
        return applied;
    }

    private void explodeOnImpact(Vec3 at) {
        Level level = this.level();
        if (!(level instanceof ServerLevel)) {
            return;
        }
        ServerLevel server = (ServerLevel)level;
        double x = at.x;
        double y = at.y;
        double z = at.z;
        server.explode((Entity)this, x, y, z, 5.0f, Level.ExplosionInteraction.NONE);
        AABB area = new AABB(x, y, z, x, y, z).inflate(5.0);
        double soulDamage = 1000.0 + (double)this.bowKills / 10.0;
        for (LivingEntity target : server.getEntitiesOfClass(LivingEntity.class, area, this::canPierce)) {
            if (!this.applySoulDamage(target, soulDamage)) continue;
            this.recordKillIfDead(target);
        }
        server.sendParticles((ParticleOptions)ParticleTypes.SOUL, x, y, z, 140, 1.6, 1.0, 1.6, 0.35);
        server.sendParticles((ParticleOptions)ParticleTypes.SOUL_FIRE_FLAME, x, y, z, 90, 1.4, 1.0, 1.4, 0.18);
        server.sendParticles((ParticleOptions)ParticleTypes.END_ROD, x, y, z, 70, 1.8, 1.2, 1.8, 0.55);
        server.playSound(null, x, y, z, SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 1.6f, 0.7f);
        server.playSound(null, x, y, z, SoundEvents.SOUL_ESCAPE, SoundSource.PLAYERS, 1.5f, 0.6f);
    }

    private void recordKillIfDead(LivingEntity target) {
        if (target.isAlive() && !target.isDeadOrDying() && target.getHealth() > 0.0f) {
            return;
        }
        if (this.sourceBow.isEmpty() || !(this.sourceBow.getItem() instanceof SoulBowItem)) {
            return;
        }
        if (!this.countedKills.add(target.getUUID())) {
            return;
        }
        SoulBowItem.addKill(this.sourceBow, this.getOwner());
    }

    private void settleParticles() {
        Level level = this.level();
        if (level instanceof ServerLevel) {
            ServerLevel server = (ServerLevel)level;
            server.sendParticles((ParticleOptions)ParticleTypes.END_ROD, this.getX(), this.getY(), this.getZ(), 2, 0.18, 0.18, 0.18, 0.01);
            if (this.stuckAge % 4 == 0) {
                server.sendParticles((ParticleOptions)ParticleTypes.SOUL_FIRE_FLAME, this.getX(), this.getY(), this.getZ(), 2, 0.2, 0.2, 0.2, 0.01);
            }
        }
    }

    private void collapse(boolean withSound) {
        if (this.collapsing) {
            return;
        }
        this.collapsing = true;
        Level level = this.level();
        if (level instanceof ServerLevel) {
            ServerLevel server = (ServerLevel)level;
            double x = this.getX();
            double y = this.getY();
            double z = this.getZ();
            server.sendParticles((ParticleOptions)ParticleTypes.SOUL_FIRE_FLAME, x, y, z, 48, 0.8, 0.8, 0.8, 0.08);
            server.sendParticles((ParticleOptions)ParticleTypes.END_ROD, x, y, z, 36, 0.95, 0.95, 0.95, 0.2);
            server.sendParticles((ParticleOptions)ParticleTypes.FIREWORK, x, y, z, 20, 0.7, 0.7, 0.7, 0.08);
            server.sendParticles((ParticleOptions)ParticleTypes.SOUL, x, y, z, 12, 0.5, 0.5, 0.5, 0.05);
            if (withSound) {
                server.playSound(null, x, y, z, SoundEvents.AMETHYST_BLOCK_BREAK, SoundSource.PLAYERS, 1.1f, 1.5f);
                server.playSound(null, x, y, z, SoundEvents.SOUL_ESCAPE, SoundSource.PLAYERS, 1.0f, 0.8f);
            }
        }
        this.discard();
    }

    private void clientTrail() {
        SimpleParticleType trail;
        Vec3 motion = this.getDeltaMovement();
        double speed = motion.length();
        double x = this.getX();
        double y = this.getY();
        double z = this.getZ();
        boolean soul = this.isFullyCharged();
        SimpleParticleType simpleParticleType = trail = soul ? ParticleTypes.SOUL : ParticleTypes.END_ROD;
        if (speed > 1.0E-4) {
            double back;
            int i;
            Vec3 dir = motion.scale(1.0 / speed);
            for (i = 1; i <= 8; ++i) {
                back = (double)i * 0.5;
                this.level().addParticle((ParticleOptions)trail, x - dir.x * back, y - dir.y * back, z - dir.z * back, 0.0, 0.0, 0.0);
            }
            if (this.tickCount % 2 == 0) {
                for (i = 0; i < 3; ++i) {
                    back = 0.35 + (double)i * 0.35;
                    this.level().addParticle((ParticleOptions)(soul ? ParticleTypes.SOUL : ParticleTypes.SOUL_FIRE_FLAME), x - dir.x * back + (this.random.nextDouble() - 0.5) * 0.35, y - dir.y * back + (this.random.nextDouble() - 0.5) * 0.35, z - dir.z * back + (this.random.nextDouble() - 0.5) * 0.35, 0.0, 0.01, 0.0);
                }
            }
        }
        this.level().addParticle((ParticleOptions)(soul ? ParticleTypes.SOUL : ParticleTypes.END_ROD), x + (this.random.nextDouble() - 0.5) * 0.6, y + (this.random.nextDouble() - 0.5) * 0.6, z + (this.random.nextDouble() - 0.5) * 0.6, 0.0, 0.0, 0.0);
    }

    public AABB getBoundingBoxForCulling() {
        return super.getBoundingBoxForCulling().inflate(5.0);
    }

    public boolean isPickable() {
        return false;
    }

    public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket((Entity)this);
    }

    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("ChargeLevel", this.getChargeLevel());
        tag.putInt("BowKills", this.bowKills);
        tag.putBoolean("Collapsing", this.collapsing);
        tag.putBoolean("Stuck", this.stuck);
        tag.putInt("StuckAge", this.stuckAge);
        if (!this.sourceBow.isEmpty()) {
            tag.put("SourceBow", (Tag)this.sourceBow.save(new CompoundTag()));
        }
    }

    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        this.setChargeLevel(tag.getInt("ChargeLevel"));
        this.bowKills = tag.getInt("BowKills");
        this.collapsing = tag.getBoolean("Collapsing");
        this.stuck = tag.getBoolean("Stuck");
        this.stuckAge = tag.getInt("StuckAge");
        if (tag.contains("SourceBow")) {
            this.sourceBow = ItemStack.of((CompoundTag)tag.getCompound("SourceBow"));
        }
    }
}

