package weapon.material;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.Item.Properties;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 灵魂金属锭（Soul Metal Ingot）。
 *
 * <p>由「锻造仪式」以 12 枚诅咒金属锭 + 灵魂之心煅出，是灵魂法杖与后续装备的基础材料。
 * 本身没有功能，只是一个带稀有度与提示框的素材物品。
 */
public class SoulMetalIngotItem
extends Item {

    public SoulMetalIngotItem() {
        super(new Properties().rarity(Rarity.UNCOMMON));
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, level, tooltip, flag);
        tooltip.add(Component.translatable("tooltip.malice_enhanced.soul_metal_ingot").withStyle(ChatFormatting.DARK_AQUA));
    }
}
