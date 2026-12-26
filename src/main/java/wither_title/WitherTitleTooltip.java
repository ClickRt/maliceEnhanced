package wither_title;

import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import weapon.starcrystal.StarCoronaCurios;
import weapon.starcrystal.StarCoronaCrystalItem;
import weapon.starcrystal.StarCoronaInventory;
import weapon.starcrystal.StarCrystalSlots;

import java.util.List;

/** Tooltip rendering for title stars and the Star Corona crystal. */
final class WitherTitleTooltip {
    private WitherTitleTooltip() {
    }

    static void appendTooltip(ItemTooltipEvent event) {

        ItemStack stack = event.getItemStack();
        if (stack.getItem() instanceof StarCoronaCrystalItem
                && StarCoronaCurios.isEquippedStack(event.getEntity(), stack)) {
            List<Component> tooltip = event.getToolTip();
            // Keep the item name and replace the dozens of title-description lines with a compact summary.
            if (tooltip.size() > 1) tooltip.subList(1, tooltip.size()).clear();
            StarCoronaInventory inventory = StarCoronaInventory.of(stack);
            tooltip.add(Component.translatable("item.malice_enhanced.star_corona_crystal.compact",
                    inventory.titleCount(), StarCrystalSlots.TITLE_SLOTS).withStyle(ChatFormatting.GRAY));
            for (int i = 0; i < StarCrystalSlots.TITLE_SLOTS; i++) {
                int title = StarCrystalSlots.getTitleId(inventory.getStackInSlot(i));
                if (title <= 0) continue;
                tooltip.add(Component.translatable("item.malice_enhanced.star_corona_crystal.compact_line",
                                WitherTitleHelper.getTitleName(title),
                                Component.translatable("item.malice_enhanced.star_corona_crystal.compact_effect." + title))
                        .withStyle(ChatFormatting.GRAY));
            }
            if (inventory.hasAllTitles()) {
                tooltip.add(Component.translatable("item.malice_enhanced.star_corona_crystal.ascension")
                        .withStyle(ChatFormatting.LIGHT_PURPLE));
            }
            if (inventory.hasSoulHeart()) {
                tooltip.add(Component.translatable("item.malice_enhanced.star_corona_crystal.compact_soul_heart")
                        .withStyle(ChatFormatting.AQUA));
            }
            return;
        }
        if (!stack.is(Items.NETHER_STAR) || !stack.hasTag()) return;
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains(WitherTitleHelper.STAR_NBT_KEY)) return;
        int id = tag.getInt(WitherTitleHelper.STAR_NBT_KEY);
        if (id < WitherTitleHelper.MIN_TITLE || id > WitherTitleHelper.MAX_TITLE) return;
        event.getToolTip().add(1, Component.translatable("wither_title.malice_enhanced.star_tooltip",
                        WitherTitleHelper.getTitleName(id))
                .withStyle(ChatFormatting.DARK_PURPLE));
        event.getToolTip().add(2, Component.translatable("wither_title.malice_enhanced." + id + ".desc")
                .withStyle(ChatFormatting.GRAY));
    
    }
}
