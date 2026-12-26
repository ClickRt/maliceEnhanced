package weapon.spell;

import io.redspace.ironsspellbooks.api.registry.AttributeRegistry;
import io.redspace.ironsspellbooks.api.registry.SchoolRegistry;
import io.redspace.ironsspellbooks.api.registry.SpellRegistry;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import io.redspace.ironsspellbooks.api.spells.SchoolType;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.TagKey;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

/** Registers this mod's school and spell through the optional Iron's Spellbooks API. */
public final class SoulSpells {
    public static final ResourceLocation SOUL_SCHOOL = ResourceLocation.fromNamespaceAndPath("malice_enhanced", "soul");
    private static final DeferredRegister<SchoolType> SCHOOLS =
            DeferredRegister.create(SchoolRegistry.SCHOOL_REGISTRY_KEY, "malice_enhanced");
    private static final DeferredRegister<AbstractSpell> SPELLS =
            DeferredRegister.create(SpellRegistry.SPELL_REGISTRY_KEY, "malice_enhanced");

    public static final RegistryObject<SchoolType> SOUL = SCHOOLS.register("soul", () -> new SchoolType(
            SOUL_SCHOOL,
            TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("malice_enhanced", "soul_focus")),
            Component.translatable("school.malice_enhanced.soul").withStyle(ChatFormatting.DARK_PURPLE),
            LazyOptional.of(AttributeRegistry.SPELL_POWER::get),
            LazyOptional.of(AttributeRegistry.SPELL_RESIST::get),
            LazyOptional.of(() -> SoundEvents.SOUL_ESCAPE),
            ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath("malice_enhanced", "damage_soul"))));

    public static final RegistryObject<AbstractSpell> SOUL_BLACK_HOLE =
            SPELLS.register("soul_black_hole", SoulBlackHoleSpell::new);

    private SoulSpells() {}

    public static void register(IEventBus bus) {
        SCHOOLS.register(bus);
        SPELLS.register(bus);
    }
}
