package weapon;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import weapon.entity.SingleHeadArrowEntity;
import weapon.spell.SoulBlackHoleEntity;

public class WeaponEntities {
    public static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, "malice_enhanced");

    public static final RegistryObject<EntityType<SoulBowArrow>> SOUL_BOW_ARROW =
            ENTITIES.register("soul_bow_arrow", () -> EntityType.Builder
                    .<SoulBowArrow>of(SoulBowArrow::new, MobCategory.MISC)
                    .sized(0.5F, 0.5F)
                    .clientTrackingRange(64)
                    .updateInterval(1)
                    .build("soul_bow_arrow"));

    /** 单头箭（1.0.5）：GeckoLib 动画箭矢，由弓的「单头模式」发射。 */
    public static final RegistryObject<EntityType<SingleHeadArrowEntity>> SINGLE_HEAD_ARROW =
            ENTITIES.register("single_head_arrow", () -> EntityType.Builder
                    .<SingleHeadArrowEntity>of(SingleHeadArrowEntity::new, MobCategory.MISC)
                    .sized(0.6F, 0.6F)
                    .clientTrackingRange(64)
                    .updateInterval(1)
                    .build("single_head_arrow"));

    public static final RegistryObject<EntityType<SoulBlackHoleEntity>> SOUL_BLACK_HOLE =
            ENTITIES.register("soul_black_hole", () -> EntityType.Builder
                    .<SoulBlackHoleEntity>of(SoulBlackHoleEntity::new, MobCategory.MISC)
                    .sized(2.0F, 2.0F)
                    .clientTrackingRange(10)
                    .updateInterval(1)
                    .build("soul_black_hole"));

    public static void init(IEventBus eventBus) {
        ENTITIES.register(eventBus);
    }
}
