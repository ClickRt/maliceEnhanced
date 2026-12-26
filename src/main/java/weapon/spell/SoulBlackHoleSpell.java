package weapon.spell;

import io.redspace.ironsspellbooks.api.config.DefaultConfig;
import io.redspace.ironsspellbooks.api.magic.MagicData;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import io.redspace.ironsspellbooks.api.spells.AutoSpellConfig;
import io.redspace.ironsspellbooks.api.spells.CastSource;
import io.redspace.ironsspellbooks.api.spells.CastType;
import io.redspace.ironsspellbooks.api.spells.SpellRarity;
import io.redspace.ironsspellbooks.registries.SoundRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import weapon.WeaponItems;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Iron's Spellbooks handles mana, casting, cooldown and spell selection. */
@AutoSpellConfig
public final class SoulBlackHoleSpell extends AbstractSpell {
    public static final int SWORD_SPELL_LEVEL = 6;
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("malice_enhanced", "soul_black_hole");
    private static final DefaultConfig CONFIG = new DefaultConfig()
            .setSchoolResource(SoulSpells.SOUL_SCHOOL)
            .setMinRarity(SpellRarity.LEGENDARY)
            .setMaxLevel(SWORD_SPELL_LEVEL)
            .setCooldownSeconds(10.0)
            .build();

    public SoulBlackHoleSpell() {
        baseManaCost = 777;
        manaCostPerLevel = 0;
        baseSpellPower = 1;
        spellPowerPerLevel = 0;
        castTime = 80;
    }

    @Override public ResourceLocation getSpellResource() { return ID; }
    @Override public DefaultConfig getDefaultConfig() { return CONFIG; }
    @Override public CastType getCastType() { return CastType.LONG; }

    @Override
    public Optional<SoundEvent> getCastStartSound() {
        return Optional.of(SoundRegistry.BLACK_HOLE_CHARGE.get());
    }

    @Override
    public Optional<SoundEvent> getCastFinishSound() {
        return Optional.of(SoundRegistry.BLACK_HOLE_CAST.get());
    }

    @Override
    public List<MutableComponent> getUniqueInfo(int spellLevel, LivingEntity caster) {
        float power = getSpellPower(spellLevel, caster);
        return List.of(
                Component.translatable("ui.irons_spellbooks.aoe_damage", format(power * 2.0F)),
                Component.translatable("ui.irons_spellbooks.radius", format(radius(spellLevel, power))),
                Component.translatable("ui.malice_enhanced.soul_black_hole.duration", SoulBlackHoleEntity.DURATION_TICKS / 20),
                Component.translatable("ui.malice_enhanced.soul_black_hole.requires_sword").withStyle(ChatFormatting.GRAY));
    }

    @Override
    public boolean checkPreCastConditions(Level level, int spellLevel, LivingEntity caster, MagicData magicData) {
        return level.isClientSide || hasCastingWeapon(caster);
    }

    @Override
    public void onCast(Level level, int spellLevel, LivingEntity caster, CastSource source, MagicData magicData) {
        if (!(level instanceof ServerLevel server) || !hasCastingWeapon(caster)) return;
        float power = getSpellPower(spellLevel, caster);
        float radius = radius(spellLevel, power);
        SoulBlackHoleEntity.spawn(server, findCenter(server, caster, radius), caster, radius, power * 2.0F);
        super.onCast(level, spellLevel, caster, source, magicData);
    }

    private static boolean hasCastingWeapon(LivingEntity caster) {
        if (!(caster instanceof Player player) || player.getMainHandItem().is(WeaponItems.SOUL_SWORD.get())) return true;
        player.displayClientMessage(Component.translatable("spell.malice_enhanced.soul_black_hole.requires_sword")
                .withStyle(ChatFormatting.RED), true);
        return false;
    }

    private static Vec3 findCenter(ServerLevel level, LivingEntity caster, float radius) {
        Vec3 eye = caster.getEyePosition();
        Vec3 end = eye.add(caster.getLookAngle().scale(16.0 + radius * 1.5));
        var hit = level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster));
        Vec3 center = hit.getLocation();
        if (hit.getType() == HitResult.Type.BLOCK) {
            if (hit.getDirection().getAxis().isHorizontal()) {
                center = center.subtract(0.0, radius, 0.0);
            } else if (hit.getDirection() == net.minecraft.core.Direction.DOWN) {
                center = center.subtract(0.0, radius * 2.0, 0.0);
            }
        }
        return new Vec3(center.x, Math.max(level.getMinBuildHeight() + 1.0, center.y), center.z);
    }

    private static float radius(int level, float power) {
        return SoulBlackHoleEntity.clampRadius(Math.max(6.0F,
                (2 * level + 4) + 3.0F * ((float) Math.floor(power / 2.0) - 3.0F)));
    }

    private static String format(float value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
