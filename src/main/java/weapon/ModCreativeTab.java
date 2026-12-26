package weapon;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

public class ModCreativeTab {
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, "malice_enhanced");

    public static final RegistryObject<CreativeModeTab> MALICE_ENHANCED_TAB = TABS.register(
            "malice_enhanced_tab",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.malice_enhanced"))
                    .icon(() -> new ItemStack(WeaponItems.SOUL_SWORD.get()))
                    .displayItems((params, output) -> {
                        // 创造栏里的无垠长魂之剑也直接注入黑洞法术，
                        // 否则它只是个空白 ItemStack，UI 上不会显示注入法术
                        ItemStack sword = new ItemStack(WeaponItems.SOUL_SWORD.get());
                        IronSpellsCompat.prepareSword(sword);
                        output.accept(sword);

                        // 倪都斯之剑：空法术容器（不注入黑洞）
                        ItemStack nidus = new ItemStack(WeaponItems.SOUL_SWORD_NIDUS.get());
                        IronSpellsCompat.prepareSword(nidus);
                        output.accept(nidus);

                        output.accept(WeaponItems.SOUL_BOW.get());
                        output.accept(WeaponItems.STAR_CORONA_CRYSTAL.get());
                        if (wither_title.maiden.UndefinedWitherEgg.EGG != null) {
                            output.accept(wither_title.maiden.UndefinedWitherEgg.EGG);
                        }
                        output.accept(new ItemStack(WeaponItems.ENTITY_PURGE_SWORD.get()));
                        output.accept(new ItemStack(WeaponItems.SOUL_PIXEL_PICKAXE.get()));

                        // 灵魂金属锭：灵魂仪式产物，也放创造栏便于测试
                        output.accept(new ItemStack(WeaponItems.SOUL_METAL_INGOT.get()));
                        output.accept(new ItemStack(WeaponItems.SOUL_UPGRADE_SMITHING_TEMPLATE.get()));
                        // 灵魂法杖是 goety 软依赖物品：没装 goety 就不注册，这里也要判空
                        if (WeaponItems.hasSoulStaff()) {
                            output.accept(new ItemStack(WeaponItems.SOUL_STAFF.get()));
                        }

                        // 1.0.5：灵魂护甲四件套
                        output.accept(new ItemStack(WeaponItems.SOUL_ARMOR_HELMET.get()));
                        output.accept(new ItemStack(WeaponItems.SOUL_ARMOR_CHESTPLATE.get()));
                        output.accept(new ItemStack(WeaponItems.SOUL_ARMOR_LEGGINGS.get()));
                        output.accept(new ItemStack(WeaponItems.SOUL_ARMOR_BOOTS.get()));
                        ItemStack soulScroll = IronSpellsCompat.createSoulScroll();
                        if (!soulScroll.isEmpty()) output.accept(soulScroll);
                    })
                    .build()
    );
}


