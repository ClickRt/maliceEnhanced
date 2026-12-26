package weapon.armor;

import java.util.List;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import weapon.armor.SoulArmorItem;

@Mod.EventBusSubscriber(modid="malice_enhanced", bus=Mod.EventBusSubscriber.Bus.FORGE, value={Dist.CLIENT})
public final class SoulArmorTooltipEvents {
    private SoulArmorTooltipEvents() {
    }

    @SubscribeEvent
    public static void onItemTooltip(ItemTooltipEvent event) {
        if (!(event.getItemStack().getItem() instanceof SoulArmorItem)) {
            return;
        }
        List<Component> tooltip = event.getToolTip();
        tooltip.removeIf(line -> "item.unbreakable".equals(SoulArmorTooltipEvents.keyOf(line)));
        if (Screen.hasShiftDown() || Screen.hasAltDown()) {
            SoulArmorTooltipEvents.stripVanillaModifiers(tooltip);
        }
    }

    private static void stripVanillaModifiers(List<Component> tooltip) {
        for (int i = tooltip.size() - 1; i >= 0; --i) {
            String next;
            int end;
            String key = SoulArmorTooltipEvents.keyOf(tooltip.get(i));
            if (key == null || !key.startsWith("item.modifiers.")) continue;
            for (end = i + 1; end < tooltip.size() && (next = SoulArmorTooltipEvents.keyOf(tooltip.get(end))) != null && next.startsWith("attribute.modifier."); ++end) {
            }
            int start = i;
            if (start > 0 && tooltip.get(start - 1).getString().isEmpty()) {
                --start;
            }
            tooltip.subList(start, end).clear();
            i = start;
        }
    }

    private static String keyOf(Component component) {
        String string;
        ComponentContents componentContents = component.getContents();
        if (componentContents instanceof TranslatableContents) {
            TranslatableContents contents = (TranslatableContents)componentContents;
            string = contents.getKey();
        } else {
            string = null;
        }
        return string;
    }
}

