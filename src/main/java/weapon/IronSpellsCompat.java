package weapon;

import com.google.common.collect.Multimap;
import io.redspace.ironsspellbooks.api.magic.MagicData;
import io.redspace.ironsspellbooks.api.registry.AttributeRegistry;
import io.redspace.ironsspellbooks.api.registry.SpellRegistry;
import io.redspace.ironsspellbooks.api.spells.ISpellContainer;
import io.redspace.ironsspellbooks.registries.ItemRegistry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;
import weapon.spell.SoulBlackHoleSpell;
import weapon.spell.SoulSpells;

import java.util.UUID;

/** Adds our content to the optional spell API without modifying its classes. */
public final class IronSpellsCompat {
    public static final String MOD_ID = "irons_spellbooks";

    private static final UUID MAX_MANA = UUID.fromString("a1b2c3d4-e5f6-7890-abcd-ef1234567891");
    private static final UUID COOLDOWN = UUID.fromString("a1b2c3d4-e5f6-7890-abcd-ef1234567892");
    private static final UUID SPELL_POWER = UUID.fromString("a1b2c3d4-e5f6-7890-abcd-ef1234567893");
    private static final UUID CAST_TIME = UUID.fromString("a1b2c3d4-e5f6-7890-abcd-ef1234567894");
    private static final UUID MANA_REGEN = UUID.fromString("a1b2c3d4-e5f6-7890-abcd-ef1234567895");

    private IronSpellsCompat() {}

    public static boolean isLoaded() {
        ModList mods = ModList.get();
        return mods != null && mods.isLoaded(MOD_ID);
    }

    public static void register(IEventBus bus) {
        if (isLoaded()) SoulSpells.register(bus);
    }

    public static void prepareSword(ItemStack stack) {
        if (isLoaded() && stack.getItem() instanceof SoulSwordItem) Loaded.prepareSword(stack);
    }

    public static ItemStack createSoulScroll() {
        return isLoaded() ? Loaded.createSoulScroll() : ItemStack.EMPTY;
    }

    public static void addSwordAttributes(Multimap<Attribute, AttributeModifier> modifiers, boolean nidus) {
        if (isLoaded()) Loaded.addSwordAttributes(modifiers, nidus);
    }

    public static Attribute attribute(String path) {
        return isLoaded() ? ForgeRegistries.ATTRIBUTES.getValue(ResourceLocation.fromNamespaceAndPath(MOD_ID, path)) : null;
    }

    public static boolean isCasting(Player player) {
        return isLoaded() && Loaded.isCasting(player);
    }

    /** A separate class prevents optional types from linking when Iron's Spellbooks is absent. */
    private static final class Loaded {
        private static void prepareSword(ItemStack stack) {
            if (!SoulSpells.SOUL_BLACK_HOLE.isPresent()) return;
            var soulSpell = SoulSpells.SOUL_BLACK_HOLE.get();
            boolean nidus = stack.getItem() instanceof SoulSwordNidusItem;
            if (!ISpellContainer.isSpellContainer(stack)) {
                if (nidus) {
                    ISpellContainer.create(1, true, false).save(stack);
                } else {
                    ISpellContainer.createImbuedContainer(soulSpell, SoulBlackHoleSpell.SWORD_SPELL_LEVEL, stack);
                }
                return;
            }

            ISpellContainer container = ISpellContainer.get(stack);
            int soulIndex = container.getIndexForSpell(soulSpell);
            if (nidus) {
                if (soulIndex < 0) return;
                var updated = container.mutableCopy();
                if (updated.removeSpellAtIndex(soulIndex)) ISpellContainer.set(stack, updated.toImmutable());
                return;
            }
            if (soulIndex >= 0) return;
            // Early versions shipped the base black hole as the only locked spell on our sword.
            var first = container.getSpellAtIndex(0);
            boolean oldImbue = container.getMaxSpellCount() == 1 && first != null && first.isLocked()
                    && first.getSpell() == SpellRegistry.BLACK_HOLE_SPELL.get();
            if (container.isEmpty() || oldImbue) {
                ISpellContainer.createImbuedContainer(soulSpell, SoulBlackHoleSpell.SWORD_SPELL_LEVEL, stack);
            }
        }

        private static ItemStack createSoulScroll() {
            if (!SoulSpells.SOUL_BLACK_HOLE.isPresent()) return ItemStack.EMPTY;
            ItemStack scroll = new ItemStack(ItemRegistry.SCROLL.get());
            ISpellContainer.createScrollContainer(SoulSpells.SOUL_BLACK_HOLE.get(), SoulBlackHoleSpell.SWORD_SPELL_LEVEL, scroll);
            return scroll;
        }

        private static boolean isCasting(Player player) {
            return MagicData.getPlayerMagicData(player).isCasting();
        }

        private static void addSwordAttributes(Multimap<Attribute, AttributeModifier> modifiers, boolean nidus) {
            modifiers.put(AttributeRegistry.MAX_MANA.get(), new AttributeModifier(MAX_MANA, "Soul sword max mana",
                    nidus ? 200.0 : 1000.0, AttributeModifier.Operation.ADDITION));
            modifiers.put(AttributeRegistry.COOLDOWN_REDUCTION.get(), new AttributeModifier(COOLDOWN, "Soul sword cooldown",
                    nidus ? 0.5 : 0.8, AttributeModifier.Operation.MULTIPLY_BASE));
            modifiers.put(AttributeRegistry.SPELL_POWER.get(), new AttributeModifier(SPELL_POWER, "Soul sword spell power",
                    nidus ? 1.0 : 10.0, AttributeModifier.Operation.MULTIPLY_BASE));
            if (nidus) return;
            modifiers.put(AttributeRegistry.CAST_TIME_REDUCTION.get(), new AttributeModifier(CAST_TIME,
                    "Soul sword cast time", 0.5, AttributeModifier.Operation.MULTIPLY_BASE));
            modifiers.put(AttributeRegistry.MANA_REGEN.get(), new AttributeModifier(MANA_REGEN,
                    "Soul sword mana regen", 1.0, AttributeModifier.Operation.MULTIPLY_BASE));
        }
    }
}
