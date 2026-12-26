package weapon.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import weapon.SoulBowItem;
import weapon.entity.SingleHeadArrowEntity;

@Mod.EventBusSubscriber(modid="malice_enhanced", bus=Mod.EventBusSubscriber.Bus.FORGE, value={Dist.CLIENT})
public final class SoulBowChargeFormation {
    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath((String)"malice_enhanced", (String)"textures/effect/soul_charge_circle.png");
    private static final double FORWARD = 2.7;
    private static final double DROP = 0.06;
    private static final float BASE_SIZE = 1.2f;
    private static final float SIZE_PER_LEVEL = 0.045f;

    private SoulBowChargeFormation() {
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) {
            return;
        }
        if (mc.screen != null) {
            return;
        }
        ItemStack stack = player.getUseItem();
        if (!player.isUsingItem() || !(stack.getItem() instanceof SoulBowItem)) {
            return;
        }
        if (!SoulBowItem.isSingleHeadMode(stack)) {
            return;
        }
        int ticks = Math.max(0, player.getTicksUsingItem());
        if (ticks <= 0) {
            return;
        }
        int level = SingleHeadArrowEntity.chargeLevelForTicks(ticks);
        float charge = Mth.clamp((float)((float)ticks / 20.0f), (float)0.0f, (float)1.0f);
        boolean full = level >= 9;
        float partial = event.getPartialTick();
        Vec3 look = player.getLookAngle();
        Vec3 eye = player.getEyePosition(partial);
        double x = eye.x + look.x * 2.7;
        double y = eye.y + look.y * 2.7 - 0.06;
        double z = eye.z + look.z * 2.7;
        Vec3 camera = event.getCamera().getPosition();
        float time = ((float)player.tickCount + partial) / 20.0f;
        float size = 1.2f + 0.045f * (float)level;
        float alpha = Mth.lerp((float)charge, (float)0.16f, (float)(full ? 0.46f : 0.34f));
        PoseStack poseStack = event.getPoseStack();
        poseStack.pushPose();
        poseStack.translate(x - camera.x, y - camera.y, z - camera.z);
        poseStack.mulPose(event.getCamera().rotation());
        SoulBowChargeFormation.drawRing(poseStack, size, time * 42.0f, alpha * 0.8f, full);
        SoulBowChargeFormation.drawRing(poseStack, size * 0.62f, -time * 70.0f, alpha * 0.6f, full);
        poseStack.popPose();
    }

    private static void drawRing(PoseStack poseStack, float size, float spinDegrees, float alpha, boolean full) {
        poseStack.pushPose();
        poseStack.mulPose(Axis.ZP.rotationDegrees(spinDegrees));
        int a = Math.round(Mth.clamp((float)alpha, (float)0.0f, (float)1.0f) * 255.0f);
        int r = full ? 255 : 200;
        int g = full ? 238 : 232;
        int b = full ? 170 : 255;
        Matrix4f matrix = poseStack.last().pose();
        float half = size * 0.5f;
        RenderSystem.enableBlend();
        RenderSystem.blendFunc((GlStateManager.SourceFactor)GlStateManager.SourceFactor.SRC_ALPHA, (GlStateManager.DestFactor)GlStateManager.DestFactor.ONE);
        RenderSystem.disableCull();
        RenderSystem.depthMask((boolean)false);
        RenderSystem.setShader(GameRenderer::getPositionColorTexLightmapShader);
        RenderSystem.setShaderTexture((int)0, (ResourceLocation)TEXTURE);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);
        buffer.vertex(matrix, -half, -half, 0.0f).color(r, g, b, a).uv(0.0f, 1.0f).uv2(0xF000F0).endVertex();
        buffer.vertex(matrix, -half, half, 0.0f).color(r, g, b, a).uv(0.0f, 0.0f).uv2(0xF000F0).endVertex();
        buffer.vertex(matrix, half, half, 0.0f).color(r, g, b, a).uv(1.0f, 0.0f).uv2(0xF000F0).endVertex();
        buffer.vertex(matrix, half, -half, 0.0f).color(r, g, b, a).uv(1.0f, 1.0f).uv2(0xF000F0).endVertex();
        Tesselator.getInstance().end();
        RenderSystem.depthMask((boolean)true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.defaultBlendFunc();
        poseStack.popPose();
    }
}

