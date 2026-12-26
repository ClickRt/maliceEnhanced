package weapon.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.util.Mth;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoEntityRenderer;
import weapon.client.SingleHeadArrowModel;
import weapon.entity.SingleHeadArrowEntity;

public class SingleHeadArrowRenderer
extends GeoEntityRenderer<SingleHeadArrowEntity> {
    private static final float TIP_OFFSET = 1.21875f;

    public SingleHeadArrowRenderer(EntityRendererProvider.Context context) {
        super(context, (GeoModel)new SingleHeadArrowModel());
        this.shadowRadius = 0.0f;
    }

    protected void applyRotations(SingleHeadArrowEntity animatable, PoseStack poseStack, float ageInTicks, float rotationYaw, float partialTick) {
        float yaw = Mth.rotLerp((float)partialTick, (float)animatable.yRotO, (float)animatable.getYRot());
        float pitch = Mth.lerp((float)partialTick, (float)animatable.xRotO, (float)animatable.getXRot());
        poseStack.mulPose(Axis.YP.rotationDegrees(yaw + 180.0f));
        poseStack.mulPose(Axis.XP.rotationDegrees(pitch));
        float scale = animatable.getRenderScale();
        poseStack.translate(0.0f, 0.0f, 1.21875f * scale);
        poseStack.scale(scale, scale, scale);
    }
}

