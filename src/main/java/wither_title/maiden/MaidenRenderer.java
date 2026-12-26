package wither_title.maiden;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterColorHandlersEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.core.object.Color;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoReplacedEntityRenderer;
import wither_title.WitherTitleConfig;
import wither_title.WitherTitleHelper;
import wither_title.client.SoulHaloModel;
import wither_title.client.UndefinedWitherRenderer;
import wither_title.client.WitherChargeAfterimage;
import wither_title.client.WitherTitleRenderTypes;

/**
 * 未定义凋灵的娘化渲染器。以最低优先级覆盖原版凋灵渲染器：
 * 开关打开且目标是未定义凋灵时走 GeckoLib 模型，其余情况交回 {@link UndefinedWitherRenderer}。
 */
@Mod.EventBusSubscriber(modid = "malice_enhanced", bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class MaidenRenderer extends GeoReplacedEntityRenderer<WitherBoss, MaidenAnimations> {
    private static final ResourceLocation TEXTURE =
            new ResourceLocation("malice_enhanced", "textures/entity/mob_jchg54.png");
    private final UndefinedWitherRenderer original;
    private final ModelPart halo;

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(EntityType.WITHER, MaidenRenderer::new);
    }

    @SubscribeEvent
    public static void colors(RegisterColorHandlersEvent.Item event) {
        if (UndefinedWitherEgg.EGG != null) {
            event.register((stack, layer) -> layer == 0 ? 1514809 : 6479871, UndefinedWitherEgg.EGG);
        }
    }

    private MaidenRenderer(EntityRendererProvider.Context context) {
        super(context, new Model(), new MaidenAnimations());
        this.original = new UndefinedWitherRenderer(context);
        this.halo = context.bakeLayer(SoulHaloModel.LAYER).getChild("halo");
        this.shadowRadius = 0.8F;
    }

    private static boolean useMaidenModel(WitherBoss boss) {
        return WitherTitleConfig.maidenEnabled() && WitherTitleHelper.isUndefinedWither(boss);
    }

    @Override
    public ResourceLocation getTextureLocation(WitherBoss boss) {
        return useMaidenModel(boss) ? TEXTURE : this.original.getTextureLocation(boss);
    }

    @Override
    protected int getBlockLightLevel(WitherBoss boss, BlockPos pos) {
        return 15;
    }

    @Override
    public void render(WitherBoss boss, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
        if (!useMaidenModel(boss)) {
            this.original.render(boss, yaw, partial, pose, buffers, light);
            return;
        }
        if (boss.isRemoved() || boss.isInvisible()) {
            return;
        }
        super.render(boss, yaw, partial, pose, buffers, light);
    }

    @Override
    public RenderType getRenderType(MaidenAnimations anim, ResourceLocation texture, MultiBufferSource buffers, float partial) {
        WitherBoss boss = this.getCurrentEntity();
        return WitherTitleHelper.isDiveGhost(boss)
                ? RenderType.entityTranslucent(texture)
                : RenderType.entityCutoutNoCull(texture);
    }

    @Override
    public Color getRenderColor(MaidenAnimations anim, float partial, int light) {
        WitherBoss boss = this.getCurrentEntity();
        if (WitherTitleHelper.isDiveGhost(boss)) {
            return Color.ofRGBA(0.6F, 0.9F, 1.0F, 0.1F);
        }
        int invul = boss.getInvulnerableTicks();
        if (invul > 0 && (invul > 80 || invul / 5 % 2 != 1)) {
            return Color.ofRGB(0.55F, 0.85F, 1.0F);
        }
        return Color.WHITE;
    }

    @Override
    protected float getDeathMaxRotation(MaidenAnimations anim) {
        return 0.0F;
    }

    @Override
    public void renderFinal(PoseStack pose, MaidenAnimations anim, BakedGeoModel baked, MultiBufferSource buffers,
                            VertexConsumer consumer, float partial, int light, int overlay,
                            float r, float g, float b, float a) {
        WitherBoss boss = this.getCurrentEntity();
        float yaw = Mth.rotLerp(partial, boss.yBodyRotO, boss.yBodyRot);
        Vec3 origin = boss.getPosition(partial);
        for (WitherChargeAfterimage.Ghost ghost : WitherChargeAfterimage.ghostsFor(boss.getId())) {
            float life = 1.0F - ((float) ghost.age + partial) / (float) ghost.life;
            if (life <= 0.0F) {
                continue;
            }
            pose.pushPose();
            pose.translate(ghost.x - origin.x, ghost.y - origin.y, ghost.z - origin.z);
            pose.mulPose(Axis.YP.rotationDegrees(180.0F - ghost.yRot));
            this.drawEcho(pose, anim, baked, buffers, partial, ghost.decoy ? 0.5F * life : 0.35F * life * life);
            pose.popPose();
        }
        if (!WitherTitleHelper.isDiveGhost(boss)) {
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(180.0F - yaw));
            int blink = WitherTitleHelper.getBlinkTicks(boss);
            if (blink > 0 || boss.isPowered()) {
                pose.pushPose();
                pose.translate(0.0, 1.4, 0.0);
                pose.scale(1.025F, 1.025F, 1.025F);
                pose.translate(0.0, -1.4, 0.0);
                this.drawEcho(pose, anim, baked, buffers, partial, blink > 0 ? 0.03F * (float) blink : 0.16F);
                pose.popPose();
            }
            pose.translate(0.0, 2.1, 0.75);
            float scale = 0.125F;
            pose.scale(scale, scale, scale);
            pose.mulPose(Axis.ZP.rotationDegrees(((float) boss.tickCount + partial) * 0.6F));
            this.halo.render(pose, buffers.getBuffer(WitherTitleRenderTypes.glow(SoulHaloModel.HALO_TEXTURE)),
                    0xF000F0, OverlayTexture.NO_OVERLAY, 1.0F, 1.0F, 1.0F, 0.9F);
            pose.popPose();
        }
        super.renderFinal(pose, anim, baked, buffers, consumer, partial, light, overlay, r, g, b, a);
    }

    private void drawEcho(PoseStack pose, MaidenAnimations anim, BakedGeoModel baked, MultiBufferSource buffers,
                          float partial, float alpha) {
        RenderType type = RenderType.entityTranslucent(TEXTURE);
        VertexConsumer echo = buffers.getBuffer(type);
        for (GeoBone bone : baked.topLevelBones()) {
            this.renderRecursively(pose, anim, bone, type, buffers, echo, true, partial,
                    0xF000F0, OverlayTexture.NO_OVERLAY, 0.35F, 0.75F, 0.95F, alpha);
        }
    }

    private static final class Model extends GeoModel<MaidenAnimations> {
        @Override
        public ResourceLocation getModelResource(MaidenAnimations entity) {
            return new ResourceLocation("malice_enhanced", "geo/mob_jchg54.geo.json");
        }

        @Override
        public ResourceLocation getTextureResource(MaidenAnimations entity) {
            return TEXTURE;
        }

        @Override
        public ResourceLocation getAnimationResource(MaidenAnimations entity) {
            return new ResourceLocation("malice_enhanced", "animations/mob_jchg54.animation.json");
        }
    }
}
