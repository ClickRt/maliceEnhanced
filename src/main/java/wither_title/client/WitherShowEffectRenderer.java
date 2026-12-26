package wither_title.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector4f;
import wither_title.WitherShowEffectEntity;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * 演出实体的客户端绘制：全部用加法发光的公告板/地面环四边形，
 * 按实体给出的进度 p 做缩放、旋转与淡出，不依赖任何模型或骨骼。
 */
public class WitherShowEffectRenderer extends EntityRenderer<WitherShowEffectEntity> {
    private static final ResourceLocation EMBER_RING = tex("ember_ring");
    private static final ResourceLocation FIRE_COLUMN = tex("fire_column");
    private static final ResourceLocation FROST_RING = tex("frost_ring");
    private static final ResourceLocation ZAP_MARK = tex("zap_mark");
    private static final ResourceLocation PHASE_SHELL = tex("phase_shell");
    private static final ResourceLocation SOUL_SWORD = tex("soul_sword_animation");
    private static final int SOUL_SWORD_FRAMES = 6;
    private static final ResourceLocation SOUL_NOVA = tex("soul_nova");
    /** 剑尖相对贴图的基准角（135°），倾角在此基础上按速度方向修正 */
    private static final float SOUL_SWORD_TIP_BASE_RAD = (float) Math.toRadians(135.0D);
    /** 每把剑上一帧的倾角，按实体弱引用存，实体回收后自动释放 */
    private final Map<WitherShowEffectEntity, Float> swordTiltRad = new WeakHashMap<>();

    public WitherShowEffectRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    private static ResourceLocation tex(String name) {
        return new ResourceLocation("malice_enhanced", "textures/particle/" + name + ".png");
    }

    @Override
    public boolean shouldRender(WitherShowEffectEntity entity, Frustum frustum, double cameraX, double cameraY, double cameraZ) {
        return true;
    }

    @Override
    public void render(WitherShowEffectEntity entity, float entityYaw, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight) {
        float p = entity.progress(partialTick);
        float size = entity.size();
        switch (entity.kind()) {
            case WitherShowEffectEntity.KIND_EMBER_RING -> renderEmberRing(entity, p, size, poseStack, bufferSource);
            case WitherShowEffectEntity.KIND_FROST_RING -> renderFrostRing(p, size, poseStack, bufferSource);
            case WitherShowEffectEntity.KIND_ZAP_MARK -> renderZapMark(entity, p, size, partialTick, poseStack, bufferSource);
            case WitherShowEffectEntity.KIND_PHASE_SHELL -> renderPhaseShell(entity, p, size, partialTick, poseStack, bufferSource);
            case WitherShowEffectEntity.KIND_SOUL_SWORD -> renderSoulSword(entity, p, size, partialTick, poseStack, bufferSource);
            case WitherShowEffectEntity.KIND_SOUL_NOVA -> renderSoulNova(p, size, poseStack, bufferSource);
            default -> {
            }
        }
        super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight);
    }

    /** 余烬环：外扩的地面光环 + 前段升起的两片交叉火柱。 */
    private void renderEmberRing(WitherShowEffectEntity entity, float p, float size, PoseStack poseStack, MultiBufferSource bufferSource) {
        float ringR = size * Mth.clamp(p / 0.55F, 0.25F, 1.0F);
        float ringA = p < 0.5F ? 1.0F : Mth.clamp(1.0F - (p - 0.5F) / 0.5F, 0.0F, 1.0F);
        ringA *= 0.85F + 0.15F * Mth.sin(p * 40.0F);
        quadRing(poseStack, bufferSource.getBuffer(WitherTitleRenderTypes.glow(EMBER_RING)),
                ringR, ringR, 0.03F, 0.7F, 0.25F, 0.08F, ringA * 1.1F, p * 0.3F);
        if (p < 0.75F) {
            float grow = p < 0.3F ? p / 0.3F : 1.0F;
            float columnH = size * 1.15F * grow * (p < 0.55F ? 1.0F : (0.75F - p) / 0.2F);
            float columnW = size * 0.5F * grow;
            float ca = p < 0.5F ? 1.0F : Mth.clamp((0.75F - p) / 0.25F, 0.0F, 1.0F);
            ca *= 0.9F + 0.1F * Mth.sin(p * 60.0F);
            crossedColumn(poseStack, bufferSource, FIRE_COLUMN, columnW, columnH,
                    1.0F, 0.55F, 0.15F, ca, entity.tickCount + p * 20.0F);
        }
    }

    /** 霜环：反向旋转的蓝色外扩环。 */
    private void renderFrostRing(float p, float size, PoseStack poseStack, MultiBufferSource bufferSource) {
        float r = size * (0.35F + 0.65F * Mth.clamp(p / 0.4F, 0.0F, 1.0F));
        float a = p < 0.45F ? 1.0F : Mth.clamp(1.0F - (p - 0.45F) / 0.55F, 0.0F, 1.0F) * 0.9F;
        quadRing(poseStack, bufferSource.getBuffer(WitherTitleRenderTypes.glow(FROST_RING)),
                r, r, 0.03F, 0.55F, 0.85F, 1.0F, a, -p * 0.6F);
    }

    /** 落雷预警圈：快速淡入、持续旋转闪烁、结束前急收。 */
    private void renderZapMark(WitherShowEffectEntity entity, float p, float size, float partialTick,
                               PoseStack poseStack, MultiBufferSource bufferSource) {
        float spin = p * p * 2.6F;
        float flick = 0.55F + 0.45F * Mth.sin((entity.tickCount + partialTick) * (0.5F + p * 1.1F));
        float a = Mth.clamp(p * 6.0F, 0.0F, 1.0F) * (0.5F + 0.5F * flick) * (p > 0.9F ? (1.0F - p) * 10.0F : 1.0F);
        float breathe = 1.0F + 0.06F * Mth.sin((entity.tickCount + partialTick) * 0.7F);
        quadRing(poseStack, bufferSource.getBuffer(WitherTitleRenderTypes.glow(ZAP_MARK)),
                size * breathe, size * breathe, 0.03F, 1.0F, 0.95F, 0.45F, a, spin);
    }

    /** 半血护壳：面朝相机的大公告板，跟随被绑定的凋灵。 */
    private void renderPhaseShell(WitherShowEffectEntity entity, float p, float size, float partialTick,
                                  PoseStack poseStack, MultiBufferSource bufferSource) {
        Vec3 anchor = anchoredCenter(entity, partialTick);
        if (anchor == null) return;
        Vec3 self = lerpPos(entity, partialTick);
        poseStack.pushPose();
        poseStack.translate(anchor.x - self.x, anchor.y - self.y, anchor.z - self.z);
        poseStack.mulPose(this.entityRenderDispatcher.cameraOrientation());
        float pulse = 1.0F + 0.07F * Mth.sin((entity.tickCount + partialTick) * 0.45F);
        float scale = size * (0.6F + 0.4F * Math.min(1.0F, p * 3.0F)) * pulse;
        float a = p < 0.15F ? p / 0.15F
                : (p > 0.8F ? Mth.clamp((1.0F - p) / 0.2F, 0.0F, 1.0F)
                : 0.8F + 0.2F * Mth.sin(p * 18.0F));
        quad(poseStack, bufferSource.getBuffer(WitherTitleRenderTypes.glow(PHASE_SHELL)),
                scale, scale, 0.0F, 0.45F, 0.85F, 1.0F, a * 0.95F);
        poseStack.popPose();
    }

    /**
     * 灵魂巨剑：面朝相机的 6 帧循环动画，剑尖始终顺着下落方向。
     *
     * <p>旧版把倾角写死成 -120°，剑永远是同一个角度往下"掉"。现在改成每帧读
     * 实体速度在相机平面上的投影，反解出剑尖朝向，再做 0.5 的 rotLerp 平滑；
     * 速度趋近 0 时保留上一帧的倾角（没有记录则回落到 225°）。
     */
    private void renderSoulSword(WitherShowEffectEntity entity, float p, float size, float partialTick,
                                 PoseStack poseStack, MultiBufferSource bufferSource) {
        poseStack.pushPose();
        Quaternionf camRot = this.entityRenderDispatcher.cameraOrientation();
        poseStack.mulPose(camRot);
        float a = Mth.clamp(p / 0.08F, 0.0F, 1.0F) * (0.82F + 0.18F * Mth.sin(p * 30.0F));
        float half = size * 0.36F;
        int frame = entity.tickCount / 4 % SOUL_SWORD_FRAMES;
        float v0 = frame / (float) SOUL_SWORD_FRAMES;
        float v1 = (frame + 1) / (float) SOUL_SWORD_FRAMES;

        Vec3 vel = new Vec3(entity.getX() - entity.xOld, entity.getY() - entity.yOld,
                entity.getZ() - entity.zOld);
        if (vel.lengthSqr() < 1.0E-9D) {
            vel = entity.getDeltaMovement();
        }
        // 把世界速度投到相机平面：sx 向右、sy 向上
        Matrix4f cam = new Matrix4f().rotation(camRot);
        Vector4f colX = cam.getColumn(0, new Vector4f());
        Vector4f colY = cam.getColumn(1, new Vector4f());
        float sx = -(float) (vel.x * colX.x + vel.y * colX.y + vel.z * colX.z);
        float sy = (float) (vel.x * colY.x + vel.y * colY.y + vel.z * colY.z);
        Float last = this.swordTiltRad.get(entity);
        float target = Math.hypot(sx, sy) > 0.001D
                ? SOUL_SWORD_TIP_BASE_RAD - (float) Math.atan2(sy, sx)
                : (last != null ? last : (float) Math.toRadians(225.0D));
        float tilt = last == null ? target : Mth.rotLerp(0.5F, last, target);
        this.swordTiltRad.put(entity, tilt);

        float sway = (float) Math.toRadians(3.0D * Mth.sin((entity.tickCount + partialTick) * 0.06F));
        poseStack.mulPose(Axis.ZP.rotation(tilt + sway));
        quadUv(poseStack, bufferSource.getBuffer(WitherTitleRenderTypes.glow(SOUL_SWORD)),
                half, half, 0.0F, 0.0F, v0, 1.0F, v1, 0.55F, 0.88F, 1.0F, a);
        poseStack.popPose();
    }

    /** 灵魂新星：地面扩散环，快起慢收，外圈与内圈反向旋转。 */
    private void renderSoulNova(float p, float size, PoseStack poseStack, MultiBufferSource bufferSource) {
        float grow = Mth.clamp(p / 0.35F, 0.0F, 1.0F);
        grow = 1.0F - (1.0F - grow) * (1.0F - grow);
        float r = size * (0.22F + 0.78F * grow);
        float a = p < 0.55F ? 1.0F : Mth.clamp(1.0F - (p - 0.55F) / 0.45F, 0.0F, 1.0F);
        quadRing(poseStack, bufferSource.getBuffer(WitherTitleRenderTypes.glow(SOUL_NOVA)),
                r, r, 0.05F, 0.62F, 0.88F, 1.0F, a * 1.15F, p * 0.9F);
        if (r > 4.0F) {
            quadRing(poseStack, bufferSource.getBuffer(WitherTitleRenderTypes.glow(SOUL_NOVA)),
                    r * 0.55F, r * 0.55F, 0.04F, 0.35F, 0.65F, 0.95F, a * 0.5F, -p * 1.6F);
        }
    }

    private void quadRing(PoseStack poseStack, VertexConsumer consumer, float halfW, float halfD,
                          float y, float r, float g, float b, float a, float uvSpin) {
        poseStack.pushPose();
        poseStack.mulPose(Axis.YP.rotationDegrees(uvSpin * 60.0F));
        quadXZ(poseStack, consumer, halfW, halfD, y, r, g, b, a);
        poseStack.popPose();
    }

    private void quadXZ(PoseStack poseStack, VertexConsumer consumer, float halfW, float halfD,
                        float y, float r, float g, float b, float a) {
        Matrix4f m = poseStack.last().pose();
        Matrix3f n = poseStack.last().normal();
        emit(m, n, consumer, -halfW, y, -halfD, 0.0F, 0.0F, r, g, b, a);
        emit(m, n, consumer, -halfW, y, halfD, 0.0F, 1.0F, r, g, b, a);
        emit(m, n, consumer, halfW, y, halfD, 1.0F, 1.0F, r, g, b, a);
        emit(m, n, consumer, halfW, y, -halfD, 1.0F, 0.0F, r, g, b, a);
    }

    private void quad(PoseStack poseStack, VertexConsumer consumer, float halfW, float halfH,
                      float lift, float r, float g, float b, float a) {
        Matrix4f m = poseStack.last().pose();
        Matrix3f n = poseStack.last().normal();
        emit(m, n, consumer, -halfW, halfH + lift, 0.0F, 0.0F, 0.0F, r, g, b, a);
        emit(m, n, consumer, -halfW, -halfH + lift, 0.0F, 0.0F, 1.0F, r, g, b, a);
        emit(m, n, consumer, halfW, -halfH + lift, 0.0F, 1.0F, 1.0F, r, g, b, a);
        emit(m, n, consumer, halfW, halfH + lift, 0.0F, 1.0F, 0.0F, r, g, b, a);
    }

    /** 带 UV 子区间的公告板（用于逐帧动画贴图）。 */
    private void quadUv(PoseStack poseStack, VertexConsumer consumer, float halfW, float halfH, float lift,
                        float u0, float v0, float u1, float v1, float r, float g, float b, float a) {
        Matrix4f m = poseStack.last().pose();
        Matrix3f n = poseStack.last().normal();
        emit(m, n, consumer, -halfW, halfH + lift, 0.0F, u0, v0, r, g, b, a);
        emit(m, n, consumer, -halfW, -halfH + lift, 0.0F, u0, v1, r, g, b, a);
        emit(m, n, consumer, halfW, -halfH + lift, 0.0F, u1, v1, r, g, b, a);
        emit(m, n, consumer, halfW, halfH + lift, 0.0F, u1, v0, r, g, b, a);
    }

    private void crossedColumn(PoseStack poseStack, MultiBufferSource bufferSource, ResourceLocation texture,
                               float halfW, float height, float r, float g, float b, float a, float spinBase) {
        VertexConsumer consumer = bufferSource.getBuffer(WitherTitleRenderTypes.glow(texture));
        for (int k = 0; k < 2; k++) {
            poseStack.pushPose();
            poseStack.mulPose(Axis.YP.rotationDegrees(k * 90.0F + spinBase * 2.0F));
            Matrix4f m = poseStack.last().pose();
            Matrix3f n = poseStack.last().normal();
            emit(m, n, consumer, -halfW, 0.0F, 0.0F, 0.0F, 1.0F, r, g, b, a);
            emit(m, n, consumer, -halfW, height, 0.0F, 0.0F, 0.0F, r, g, b, a);
            emit(m, n, consumer, halfW, height, 0.0F, 1.0F, 0.0F, r, g, b, a);
            emit(m, n, consumer, halfW, 0.0F, 0.0F, 1.0F, 1.0F, r, g, b, a);
            poseStack.popPose();
        }
    }

    private void emit(Matrix4f m, Matrix3f n, VertexConsumer consumer, float x, float y, float z,
                      float u, float v, float r, float g, float b, float a) {
        consumer.vertex(m, x, y, z)
                .color(r, g, b, Mth.clamp(a, 0.0F, 1.0F))
                .uv(u, v)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(0xF000F0)
                .normal(n, 0.0F, 1.0F, 0.0F)
                .endVertex();
    }

    /** 护壳要贴在凋灵身体中心（实体本身只是记录坐标的锚点）。 */
    private Vec3 anchoredCenter(WitherShowEffectEntity entity, float partialTick) {
        UUID id = entity.attachTo();
        if (id == null) return lerpPos(entity, partialTick);
        AABB search = entity.getBoundingBox().inflate(96.0D);
        Entity host = null;
        var it = entity.level().getEntities(entity, search, e -> e.getUUID().equals(id)).iterator();
        if (it.hasNext()) host = it.next();
        if (host == null) return lerpPos(entity, partialTick);
        return lerpPos(host, partialTick).add(0.0D, host.getBbHeight() * 0.5D, 0.0D);
    }

    private Vec3 lerpPos(Entity entity, float partialTick) {
        return new Vec3(
                Mth.lerp(partialTick, entity.xOld, entity.getX()),
                Mth.lerp(partialTick, entity.yOld, entity.getY()),
                Mth.lerp(partialTick, entity.zOld, entity.getZ()));
    }

    @Override
    public ResourceLocation getTextureLocation(WitherShowEffectEntity entity) {
        return EMBER_RING;
    }
}
