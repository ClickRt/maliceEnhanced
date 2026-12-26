package weapon.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.model.AgeableListModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import weapon.armor.SoulArmorItem;
import weapon.client.SoulArmorMesh;

public class SoulArmorRenderLayer<T extends LivingEntity, M extends HumanoidModel<T>>
extends RenderLayer<T, M> {
    private static final Set<Object> ATTACHED = Collections.newSetFromMap(new IdentityHashMap());
    private static RenderType renderType;
    private static final Map<Class<?>, BabyScale> BABY_SCALES;

    private static RenderType renderType() {
        if (renderType == null) {
            renderType = RenderType.entityCutoutNoCull((ResourceLocation)SoulArmorMesh.texture());
        }
        return renderType;
    }

    public SoulArmorRenderLayer(RenderLayerParent<T, M> parent) {
        super(parent);
    }

    public static void attachLazily(Object renderer) {
        LivingEntityRenderer living;
        if (!(renderer instanceof LivingEntityRenderer) || !((living = (LivingEntityRenderer)renderer).getModel() instanceof HumanoidModel)) {
            return;
        }
        if (!ATTACHED.add(renderer)) {
            return;
        }
        SoulArmorRenderLayer.attachUnchecked(living);
    }

    private static void attachUnchecked(LivingEntityRenderer renderer) {
        renderer.addLayer(new SoulArmorRenderLayer(renderer));
    }

    public void render(PoseStack poseStack, MultiBufferSource buffer, int packedLight, T entity, float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks, float netHeadYaw, float headPitch) {
        SoulArmorMesh mesh = SoulArmorMesh.get();
        if (mesh == null) {
            return;
        }
        HumanoidModel model = (HumanoidModel)this.getParentModel();
        VertexConsumer consumer = buffer.getBuffer(SoulArmorRenderLayer.renderType());
        BabyScale baby = model.young ? SoulArmorRenderLayer.babyScale(model) : null;
        this.draw(mesh, "helmet", "head", EquipmentSlot.HEAD, entity, poseStack, consumer, model.head, packedLight, baby, true);
        this.draw(mesh, "chestplate", "body", EquipmentSlot.CHEST, entity, poseStack, consumer, model.body, packedLight, baby, false);
        this.draw(mesh, "chestplate", "leftArm", EquipmentSlot.CHEST, entity, poseStack, consumer, model.leftArm, packedLight, baby, false);
        this.draw(mesh, "chestplate", "rightArm", EquipmentSlot.CHEST, entity, poseStack, consumer, model.rightArm, packedLight, baby, false);
        this.draw(mesh, "leggings", "body", EquipmentSlot.LEGS, entity, poseStack, consumer, model.body, packedLight, baby, false);
        this.draw(mesh, "leggings", "leftLeg", EquipmentSlot.LEGS, entity, poseStack, consumer, model.leftLeg, packedLight, baby, false);
        this.draw(mesh, "leggings", "rightLeg", EquipmentSlot.LEGS, entity, poseStack, consumer, model.rightLeg, packedLight, baby, false);
        this.draw(mesh, "boots", "leftLeg", EquipmentSlot.FEET, entity, poseStack, consumer, model.leftLeg, packedLight, baby, false);
        this.draw(mesh, "boots", "rightLeg", EquipmentSlot.FEET, entity, poseStack, consumer, model.rightLeg, packedLight, baby, false);
    }

    private void draw(SoulArmorMesh mesh, String piece, String partName, EquipmentSlot slot, T entity, PoseStack poseStack, VertexConsumer consumer, ModelPart modelPart, int packedLight, BabyScale baby, boolean headGroup) {
        if (!(entity.getItemBySlot(slot).getItem() instanceof SoulArmorItem)) {
            return;
        }
        SoulArmorMesh.Part part = mesh.part(piece, partName);
        if (part == null) {
            return;
        }
        poseStack.pushPose();
        if (baby != null) {
            if (headGroup) {
                baby.applyHead(poseStack);
            } else {
                baby.applyBody(poseStack);
            }
        }
        modelPart.translateAndRotate(poseStack);
        PoseStack.Pose pose = poseStack.last();
        Matrix4f matrix = pose.pose();
        Matrix3f normal = pose.normal();
        for (int quad = 0; quad < part.quads; ++quad) {
            int base = quad * 12;
            int uvBase = quad * 8;
            int normalBase = quad * 3;
            for (int vertex = 0; vertex < 4; ++vertex) {
                consumer.vertex(matrix, part.positions[base + vertex * 3], part.positions[base + vertex * 3 + 1], part.positions[base + vertex * 3 + 2]).color(255, 255, 255, 255).uv(part.uvs[uvBase + vertex * 2], part.uvs[uvBase + vertex * 2 + 1]).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(packedLight).normal(normal, part.normals[normalBase], part.normals[normalBase + 1], part.normals[normalBase + 2]).endVertex();
            }
        }
        poseStack.popPose();
    }

    private static BabyScale babyScale(HumanoidModel<?> model) {
        Class<?> cls = model.getClass();
        if (!BABY_SCALES.containsKey(cls)) {
            BABY_SCALES.put(cls, SoulArmorRenderLayer.readBabyScale(model));
        }
        return BABY_SCALES.get(cls);
    }

    private static BabyScale readBabyScale(HumanoidModel<?> model) {
        try {
            boolean scaleHead = false;
            float[] floats = new float[5];
            int fi = 0;
            for (Field field : AgeableListModel.class.getDeclaredFields()) {
                field.setAccessible(true);
                if (field.getType() == Boolean.TYPE) {
                    scaleHead = field.getBoolean(model);
                    continue;
                }
                if (field.getType() != Float.TYPE || fi >= floats.length) continue;
                floats[fi++] = field.getFloat(model);
            }
            if (fi < floats.length) {
                return null;
            }
            return new BabyScale(scaleHead, floats[0], floats[1], floats[2], floats[3], floats[4]);
        }
        catch (Throwable throwable) {
            return null;
        }
    }

    static {
        BABY_SCALES = new HashMap();
    }

    private record BabyScale(boolean scaleHead, float babyYHeadOffset, float babyZHeadOffset, float babyHeadScale, float babyBodyScale, float bodyYOffset) {
        void applyHead(PoseStack poseStack) {
            if (this.scaleHead && this.babyHeadScale > 1.0E-6f) {
                float f = 1.5f / this.babyHeadScale;
                poseStack.scale(f, f, f);
            }
            poseStack.translate(0.0f, this.babyYHeadOffset / 16.0f, this.babyZHeadOffset / 16.0f);
        }

        void applyBody(PoseStack poseStack) {
            if (this.babyBodyScale > 1.0E-6f) {
                float f = 1.0f / this.babyBodyScale;
                poseStack.scale(f, f, f);
            }
            poseStack.translate(0.0f, this.bodyYOffset / 16.0f, 0.0f);
        }
    }
}

