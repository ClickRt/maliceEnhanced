package weapon.client;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.model.GeoModel;
import weapon.entity.SingleHeadArrowEntity;

public class SingleHeadArrowModel
extends GeoModel<SingleHeadArrowEntity> {
    private static final ResourceLocation MODEL = ResourceLocation.fromNamespaceAndPath((String)"malice_enhanced", (String)"geo/shift.geo.json");
    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath((String)"malice_enhanced", (String)"textures/entity/shift.png");
    private static final ResourceLocation ANIMATIONS = ResourceLocation.fromNamespaceAndPath((String)"malice_enhanced", (String)"animations/shift.animation.json");

    public ResourceLocation getModelResource(SingleHeadArrowEntity animatable) {
        return MODEL;
    }

    public ResourceLocation getTextureResource(SingleHeadArrowEntity animatable) {
        return TEXTURE;
    }

    public ResourceLocation getAnimationResource(SingleHeadArrowEntity animatable) {
        return ANIMATIONS;
    }

    public RenderType getRenderType(SingleHeadArrowEntity animatable, ResourceLocation texture) {
        return RenderType.entityTranslucent((ResourceLocation)texture);
    }
}

