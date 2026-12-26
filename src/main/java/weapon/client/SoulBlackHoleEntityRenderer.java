package weapon.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import weapon.client.SoulBlackHoleMesh;
import weapon.spell.SoulBlackHoleEntity;

public class SoulBlackHoleEntityRenderer
extends EntityRenderer<SoulBlackHoleEntity> {
    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath((String)"malice_enhanced", (String)"textures/entity/soul_black_hole.png");
    private static final ResourceLocation CORE_TEXTURE = ResourceLocation.fromNamespaceAndPath((String)"malice_enhanced", (String)"textures/entity/soul_black_hole_core.png");

    public SoulBlackHoleEntityRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    public void render(SoulBlackHoleEntity entity, float entityYaw, float partialTicks, PoseStack poseStack, MultiBufferSource bufferSource, int packedLight) {
        float radius = Math.max(entity.getRadius(), (float)(entity.getBoundingBox().getXsize() * 0.5));
        SoulBlackHoleEntityRenderer.renderModel(entity, radius, partialTicks, poseStack, bufferSource);
        super.render(entity, entityYaw, partialTicks, poseStack, bufferSource, packedLight);
    }

    static void renderModel(Entity entity, float radius, float partialTicks, PoseStack poseStack, MultiBufferSource bufferSource) {
        SoulBlackHoleMesh mesh = SoulBlackHoleMesh.get();
        if (mesh == null) {
            return;
        }
        float time = ((float)entity.tickCount + partialTicks) / 20.0f;
        float appear = Math.min(1.0f, ((float)entity.tickCount + partialTicks) / 6.0f);
        radius = Math.max(0.05f, radius);
        float scale = radius / Math.max(0.5f, mesh.modelRadius()) * (0.45f + 0.55f * appear);
        poseStack.pushPose();
        poseStack.translate(0.0, entity.getBoundingBox().getYsize() * 0.5, 0.0);
        poseStack.scale(scale, scale, scale);
        RenderType opaqueType = RenderType.entitySolid((ResourceLocation)CORE_TEXTURE);
        RenderType glowType = RenderType.entityTranslucentEmissive((ResourceLocation)TEXTURE);
        VertexConsumer opaque = bufferSource.getBuffer(opaqueType);
        VertexConsumer glow = bufferSource.getBuffer(glowType);
        double[] cam = SoulBlackHoleEntityRenderer.cameraInModelSpace(entity, partialTicks, scale);
        mesh.render(poseStack, opaque, glow, time, cam[0], cam[1], cam[2]);
        poseStack.popPose();
        if (bufferSource instanceof MultiBufferSource.BufferSource) {
            MultiBufferSource.BufferSource source = (MultiBufferSource.BufferSource)bufferSource;
            source.endBatch(opaqueType);
        }
    }

    private static double[] cameraInModelSpace(Entity entity, float partialTicks, float scale) {
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        Vec3 origin = entity.getPosition(partialTicks);
        double inv = 1.0 / Math.max(1.0E-4, (double)scale);
        return new double[]{(cam.x - origin.x) * inv, (cam.y - origin.y - entity.getBoundingBox().getYsize() * 0.5) * inv, (cam.z - origin.z) * inv};
    }

    public ResourceLocation getTextureLocation(SoulBlackHoleEntity entity) {
        return TEXTURE;
    }
}

