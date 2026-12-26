package weapon;

import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Item;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import weapon.armor.SoulArmorItem;
import weapon.starcrystal.StarCoronaCrystalItem;

public class WeaponItems {
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, "malice_enhanced");

    public static final RegistryObject<Item> SOUL_SWORD = ITEMS.register("soul_sword", SoulSwordItem::new);
    public static final RegistryObject<Item> SOUL_SWORD_NIDUS = ITEMS.register(
            "soul_sword_nidus", SoulSwordNidusItem::new);
    public static final RegistryObject<Item> SOUL_BOW = ITEMS.register(
            "soul_bow",
            () -> new SoulBowItem(new Item.Properties().fireResistant().durability(-1))
    );
    public static final RegistryObject<Item> STAR_CORONA_CRYSTAL = ITEMS.register(
            "star_corona_crystal", StarCoronaCrystalItem::new);
    public static final RegistryObject<Item> ENTITY_PURGE_SWORD = ITEMS.register(
            "entity_purge_sword", EntityPurgeSwordItem::new);
    public static final RegistryObject<Item> SOUL_PIXEL_PICKAXE = ITEMS.register(
            "soul_pixel_pickaxe", SoulPixelPickaxeItem::new);
    /**
     * 灵魂法杖：诡厄巫法的死灵系 Lv.2 法杖，<b>软依赖</b>物品。
     *
     * <p>它继承 {@code NamelessStaff}，核心玩法（聚晶、死灵法术、施法动作）全靠 goety。
     * 没装 goety 时干脆<b>不注册</b>这个物品（保持 null），而不是退化成一把空壳法杖。
     * 因此所有用到它的地方都要先判空，见 {@link #hasSoulStaff()}。
     */
    public static final RegistryObject<Item> SOUL_STAFF =
            ModList.get().isLoaded("goety") ? ITEMS.register("soul_staff", SoulStaffItem::new) : null;

    /**
     * 灵魂金属锭：锻造仪式产物，灵魂法杖的基础材料。
     *
     * <p>纯数据物品，没有 goety 依赖，任何环境下都可注册。
     */
    public static final RegistryObject<Item> SOUL_METAL_INGOT = ITEMS.register(
            "soul_metal_ingot", weapon.material.SoulMetalIngotItem::new);

    /**
     * 灵魂升级锻造模板：原版「下界合金升级模板」的同结构复刻。
     *
     * <p>在锻造台里作为模板槽材料，把灵魂金属锭打进对应装备（见 data 下的 smithing 配方）。
     */
    public static final RegistryObject<Item> SOUL_UPGRADE_SMITHING_TEMPLATE = ITEMS.register(
            "soul_upgrade_smithing_template",
            weapon.material.SoulUpgradeSmithingTemplateItem::new);

    // 1.0.5 灵魂护甲四件套
    public static final RegistryObject<Item> SOUL_ARMOR_HELMET = ITEMS.register(
            "soul_armor_helmet", () -> new SoulArmorItem(ArmorItem.Type.HELMET));
    public static final RegistryObject<Item> SOUL_ARMOR_CHESTPLATE = ITEMS.register(
            "soul_armor_chestplate", () -> new SoulArmorItem(ArmorItem.Type.CHESTPLATE));
    public static final RegistryObject<Item> SOUL_ARMOR_LEGGINGS = ITEMS.register(
            "soul_armor_leggings", () -> new SoulArmorItem(ArmorItem.Type.LEGGINGS));
    public static final RegistryObject<Item> SOUL_ARMOR_BOOTS = ITEMS.register(
            "soul_armor_boots", () -> new SoulArmorItem(ArmorItem.Type.BOOTS));

    /** 只有装了 goety 时才会注册灵魂法杖。 */
    public static boolean hasSoulStaff() {
        return SOUL_STAFF != null;
    }
}
