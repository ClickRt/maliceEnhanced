package weapon.client;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import software.bernie.geckolib.core.animatable.GeoAnimatable;
import software.bernie.geckolib.model.GeoModel;

/**
 * 灵魂法杖的 GeckoLib 模型。
 *
 * <p>泛型写成 {@code Item & GeoAnimatable}，而不是固定某个物品类 ——
 * "普通物品版"和"诡厄巫法法杖版"两个类因此可以共用同一套模型与渲染器，
 * 不必各写一份（两者都既是 {@code Item} 又实现了 {@code GeoAnimatable}）。
 */
public class SoulStaffGeoModel<T extends Item & GeoAnimatable>
extends GeoModel<T> {
    private static final ResourceLocation MODEL = ResourceLocation.fromNamespaceAndPath("malice_enhanced", "geo/soul_staff.geo.json");
    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath("malice_enhanced", "textures/item/soul_staff.png");
    private static final ResourceLocation ANIMATIONS = ResourceLocation.fromNamespaceAndPath("malice_enhanced", "animations/soul_staff.animation.json");

    public ResourceLocation getModelResource(T animatable) {
        return MODEL;
    }

    public ResourceLocation getTextureResource(T animatable) {
        return TEXTURE;
    }

    public ResourceLocation getAnimationResource(T animatable) {
        return ANIMATIONS;
    }

    public RenderType getRenderType(T animatable, ResourceLocation texture) {
        return RenderType.entityTranslucent(texture);
    }
}
