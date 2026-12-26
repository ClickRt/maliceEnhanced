package weapon.spell;

import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkHooks;
import weapon.SoulHit;
import weapon.SoulSwordEventHandler;
import weapon.SoulSwordItem;
import weapon.WeaponEntities;

/** Stationary soul spell with its own radius, lifetime, pull and damage. */
public class SoulBlackHoleEntity extends Projectile {
    public static final int DURATION_TICKS = 900;
    private static final int SHRINK_TICKS = 50;
    private static final float DEFAULT_RADIUS = 16.0F;
    private static final float DEFAULT_DAMAGE = 12.0F;
    private static final float MIN_RADIUS = 0.25F;
    private static final float MAX_RADIUS = 64.0F;
    private static final EntityDataAccessor<Float> DATA_RADIUS =
            SynchedEntityData.defineId(SoulBlackHoleEntity.class, EntityDataSerializers.FLOAT);

    private int soulAge;
    private float startRadius = DEFAULT_RADIUS;
    private float damage = DEFAULT_DAMAGE;

    public SoulBlackHoleEntity(EntityType<? extends SoulBlackHoleEntity> type, Level level) {
        super(type, level);
        noPhysics = true;
    }

    public static boolean spawn(ServerLevel level, Vec3 pos, LivingEntity owner, float radius, float damage) {
        if (!(damage > 0.0F) || !Float.isFinite(damage)) return false;
        SoulBlackHoleEntity blackHole = WeaponEntities.SOUL_BLACK_HOLE.get().create(level);
        if (blackHole == null) return false;
        blackHole.startRadius = clampRadius(radius);
        blackHole.entityData.set(DATA_RADIUS, blackHole.startRadius);
        blackHole.damage = damage;
        blackHole.setPos(pos.x, pos.y, pos.z);
        blackHole.setOwner(owner);
        return level.addFreshEntity(blackHole);
    }

    static float clampRadius(float radius) {
        return Float.isFinite(radius) ? Math.max(MIN_RADIUS, Math.min(radius, MAX_RADIUS)) : DEFAULT_RADIUS;
    }

    @Override
    protected void defineSynchedData() {
        entityData.define(DATA_RADIUS, DEFAULT_RADIUS);
    }

    public float getRadius() {
        return entityData.get(DATA_RADIUS);
    }

    @Override
    public boolean isPickable() {
        return false;
    }

    @Override
    public void tick() {
        super.tick();
        if (!(level() instanceof ServerLevel level) || isRemoved()) return;

        soulAge++;
        if (soulAge >= DURATION_TICKS) {
            soulExplode();
            discard();
            return;
        }
        updateRadius();
        Vec3 center = position().add(0.0, getBbHeight() * 0.5, 0.0);
        Entity owner = getOwner();
        float radius = getRadius();
        boolean damageTick = soulAge % 10 == 0;
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class,
                getBoundingBox().inflate(radius), living -> canAffect(living, owner))) {
            Vec3 towardsCenter = center.subtract(target.position().add(0, target.getBbHeight() * 0.5, 0));
            double distance = towardsCenter.length();
            if (distance > radius) continue;
            Vec3 motion = target.getDeltaMovement();
            if (distance < 0.75) {
                target.setDeltaMovement(motion.scale(0.5));
            } else {
                double strength = 0.18 * (1.0 - distance / radius);
                target.setDeltaMovement(motion.add(towardsCenter.normalize().scale(strength)));
            }
            target.fallDistance = 0;
            if (target instanceof ServerPlayer player && player.connection != null) {
                player.connection.send(new ClientboundSetEntityMotionPacket(player));
            }
            if (damageTick) {
                var source = SoulSwordEventHandler.soulSwordVoidSource(level, this, owner);
                if (SoulHit.apply(level, owner, source, target, damage, 0.0F)) {
                    SoulSwordEventHandler.markSoulSwordHealSuppression(target);
                }
            }
        }
    }

    private boolean canAffect(LivingEntity target, Entity owner) {
        if (!target.isAlive() || target.isSpectator() || target == owner) return false;
        if (target instanceof Player player && player.isCreative()) return false;
        if (owner != null && (owner.isAlliedTo(target) || target.isAlliedTo(owner))) return false;
        if (target instanceof TamableAnimal animal && animal.isTame()
                && owner != null && owner.getUUID().equals(animal.getOwnerUUID())) return false;
        return !SoulSwordItem.isPlayerServant(target);
    }

    private void updateRadius() {
        int shrinkStart = DURATION_TICKS - SHRINK_TICKS;
        if (soulAge < shrinkStart) return;
        float progress = (float) (soulAge - shrinkStart + 1) / SHRINK_TICKS;
        entityData.set(DATA_RADIUS, Math.max(MIN_RADIUS, startRadius * (1.0F - progress * progress)));
        if (soulAge % 3 == 0) spawnImplosionParticles();
    }

    @Override
    public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }

    private void spawnImplosionParticles() {
        Level level = this.level();
        if (!(level instanceof ServerLevel)) {
            return;
        }
        ServerLevel level2 = (ServerLevel)level;
        Vec3 center = this.position();
        float shell = Math.max(1.0f, this.getRadius()) * 1.25f;
        for (int i = 0; i < 6; ++i) {
            double theta = level2.random.nextDouble() * Math.PI * 2.0;
            double phi = Math.acos(2.0 * level2.random.nextDouble() - 1.0);
            double x = center.x + Math.sin(phi) * Math.cos(theta) * (double)shell;
            double y = center.y + Math.cos(phi) * (double)shell * 0.65;
            double z = center.z + Math.sin(phi) * Math.sin(theta) * (double)shell;
            level2.sendParticles((ParticleOptions)ParticleTypes.END_ROD, x, y, z, 1, 0.0, 0.0, 0.0, 0.0);
            if (i % 3 != 0) continue;
            level2.sendParticles((ParticleOptions)ParticleTypes.SOUL_FIRE_FLAME, x, y, z, 1, 0.0, 0.0, 0.0, 0.0);
        }
    }

    private void soulExplode() {
        Level level = this.level();
        if (!(level instanceof ServerLevel)) {
            return;
        }
        ServerLevel level2 = (ServerLevel)level;
        Vec3 pos = this.position();
        float spread = Math.max(1.5f, this.startRadius);
        for (int i = 0; i < 3; ++i) {
            level2.sendParticles((ParticleOptions)ParticleTypes.FLASH, pos.x, pos.y + (double)i * 0.6, pos.z, 2, 0.0, 0.0, 0.0, 0.0);
        }
        level2.sendParticles((ParticleOptions)ParticleTypes.END_ROD, pos.x, pos.y, pos.z, 360, (double)spread * 0.35, (double)spread * 0.35, (double)spread * 0.35, 0.55);
        level2.sendParticles((ParticleOptions)ParticleTypes.FIREWORK, pos.x, pos.y, pos.z, 220, (double)spread * 0.3, (double)spread * 0.3, (double)spread * 0.3, 0.5);
        level2.sendParticles((ParticleOptions)ParticleTypes.WHITE_ASH, pos.x, pos.y, pos.z, 240, (double)spread * 0.4, (double)spread * 0.4, (double)spread * 0.4, 0.18);
        level2.sendParticles((ParticleOptions)ParticleTypes.ELECTRIC_SPARK, pos.x, pos.y, pos.z, 140, (double)spread * 0.3, (double)spread * 0.3, (double)spread * 0.3, 0.45);
        level2.sendParticles((ParticleOptions)ParticleTypes.SOUL_FIRE_FLAME, pos.x, pos.y, pos.z, 90, (double)spread * 0.25, (double)spread * 0.25, (double)spread * 0.25, 0.2);
        level2.sendParticles((ParticleOptions)ParticleTypes.END_ROD, pos.x, pos.y, pos.z, 80, 0.2, (double)spread, 0.2, 0.02);
        level2.playSound(null, pos.x, pos.y, pos.z, SoundEvents.GENERIC_EXPLODE, SoundSource.BLOCKS, 6.0f, 1.25f);
        level2.playSound(null, pos.x, pos.y, pos.z, SoundEvents.BEACON_ACTIVATE, SoundSource.AMBIENT, 4.0f, 1.8f);
        level2.playSound(null, pos.x, pos.y, pos.z, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.AMBIENT, 3.0f, 1.4f);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("SoulAge", soulAge);
        tag.putFloat("SoulRadius", startRadius);
        tag.putFloat("SoulDamage", damage);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        soulAge = Math.max(0, Math.min(DURATION_TICKS, tag.getInt("SoulAge")));
        float radius = tag.getFloat("SoulRadius");
        if (Float.isFinite(radius) && radius >= MIN_RADIUS) startRadius = Math.min(radius, MAX_RADIUS);
        float savedDamage = tag.getFloat("SoulDamage");
        if (Float.isFinite(savedDamage) && savedDamage > 0.0F) damage = savedDamage;
        entityData.set(DATA_RADIUS, startRadius);
    }
}
