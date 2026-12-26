package weapon.material;

import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.SmithingTemplateItem;

import java.util.List;

/**
 * 灵魂升级锻造模板（Soul Upgrade Smithing Template）。
 *
 * <p>原版「下界合金升级模板」的同结构复刻：同样继承 {@link SmithingTemplateItem}，
 * 在锻造台里作为模板槽材料，提示框自动显示「升级:」+「适用于:」+「材料:」四行。
 * 与原版唯一区别是模板自身的命名空间与翻译键，换成了本模组的
 * {@code malice_enhanced} 下的一套词条。
 *
 * <p>原版把 {@code DESCRIPTION_ID} 固定成了 {@code item.minecraft.smithing_template}，
 * 所以所有模板在背包里显示的通名都是「锻造模板」，区别只在升级描述那一行
 * （由 {@code upgrade.<ns>.<name>} 这个键决定）。这里照搬该约定：
 * 物品名由普通 {@code item.malice_enhanced.soul_upgrade_smithing_template} 给出，
 * 升级名由 {@code upgrade.malice_enhanced.soul_upgrade} 给出。
 */
public class SoulUpgradeSmithingTemplateItem
extends SmithingTemplateItem {

    /** 本模组用的翻译键命名空间。 */
    private static final String NS = "malice_enhanced";

    private static final ChatFormatting TITLE_FORMAT = ChatFormatting.GRAY;
    private static final ChatFormatting DESCRIPTION_FORMAT = ChatFormatting.BLUE;

    private static final Component SOUL_UPGRADE =
            Component.translatable(Util.makeDescriptionId("upgrade", new ResourceLocation(NS, "soul_upgrade")))
                    .withStyle(TITLE_FORMAT);

    private static final Component APPLIES_TO =
            Component.translatable(Util.makeDescriptionId("item",
                            new ResourceLocation(NS, "smithing_template.soul_upgrade.applies_to")))
                    .withStyle(DESCRIPTION_FORMAT);

    private static final Component INGREDIENTS =
            Component.translatable(Util.makeDescriptionId("item",
                            new ResourceLocation(NS, "smithing_template.soul_upgrade.ingredients")))
                    .withStyle(DESCRIPTION_FORMAT);

    private static final Component BASE_SLOT_DESCRIPTION =
            Component.translatable(Util.makeDescriptionId("item",
                    new ResourceLocation(NS, "smithing_template.soul_upgrade.base_slot_description")));

    private static final Component ADDITIONS_SLOT_DESCRIPTION =
            Component.translatable(Util.makeDescriptionId("item",
                    new ResourceLocation(NS, "smithing_template.soul_upgrade.additions_slot_description")));

    private static final ResourceLocation EMPTY_SLOT_NETHERITE_INGOT = new ResourceLocation("item/empty_slot_ingot");
    private static final ResourceLocation EMPTY_SLOT_HELMET = new ResourceLocation("item/empty_armor_slot_helmet");

    public SoulUpgradeSmithingTemplateItem() {
        super(APPLIES_TO, INGREDIENTS, SOUL_UPGRADE,
                BASE_SLOT_DESCRIPTION, ADDITIONS_SLOT_DESCRIPTION,
                createBaseSlotIcons(), createAdditionSlotIcons());
    }

    /**
     * 基础槽使用原版下界合金锻造模板的空槽图标：
     * 盔甲四件 + 剑/镐/斧/锄/锹共九件，即"原版下界合金模板那套"。
     */
    private static List<ResourceLocation> createBaseSlotIcons() {
        return List.of(
                EMPTY_SLOT_HELMET,
                new ResourceLocation("item/empty_slot_sword"),
                new ResourceLocation("item/empty_armor_slot_chestplate"),
                new ResourceLocation("item/empty_slot_pickaxe"),
                new ResourceLocation("item/empty_armor_slot_leggings"),
                new ResourceLocation("item/empty_slot_axe"),
                new ResourceLocation("item/empty_armor_slot_boots"),
                new ResourceLocation("item/empty_slot_hoe"),
                new ResourceLocation("item/empty_slot_shovel")
        );
    }

    /** 添加槽放的是「灵魂金属锭」：用锭的空槽图标。 */
    private static List<ResourceLocation> createAdditionSlotIcons() {
        return List.of(EMPTY_SLOT_NETHERITE_INGOT);
    }
}
