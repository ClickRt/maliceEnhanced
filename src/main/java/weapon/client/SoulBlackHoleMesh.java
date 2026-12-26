package weapon.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class SoulBlackHoleMesh {
    private static final Logger LOGGER = LoggerFactory.getLogger((String)"SoulBlackHoleMesh");
    private static final ResourceLocation MODEL = ResourceLocation.fromNamespaceAndPath((String)"malice_enhanced", (String)"models/entity/soul_black_hole_mesh.json");
    private static final float TAU = (float)Math.PI * 2;
    private static final float[] NO_ROTATION = new float[]{0.0f, 0.0f, 0.0f};
    private static final String CORE_BONE = "singularity";
    private static final int GLOW_VERTEX = 9;
    private static SoulBlackHoleMesh cached;
    private static boolean loadFailed;
    private final Bone[] bones;
    private final int[] roots;
    private final float modelRadius;
    private final float[] coreCenter;
    private final float coreRadius;

    private SoulBlackHoleMesh(Bone[] bones, int[] roots) {
        this.bones = bones;
        this.roots = roots;
        this.modelRadius = SoulBlackHoleMesh.measureRadius(bones);
        float[] center = new float[]{0.0f, 0.0f, 0.0f};
        this.coreRadius = SoulBlackHoleMesh.measureCore(bones, center);
        this.coreCenter = center;
    }

    static SoulBlackHoleMesh get() {
        if (cached == null && !loadFailed) {
            try {
                cached = SoulBlackHoleMesh.load();
            }
            catch (Throwable t) {
                LOGGER.warn("[SoulBlackHole] failed to load mesh: {}", t.toString());
            }
            if (cached == null) {
                loadFailed = true;
            }
        }
        return cached;
    }

    private static SoulBlackHoleMesh load() throws Exception {
        Minecraft minecraft = Minecraft.getInstance();
        Resource resource = (Resource)minecraft.getResourceManager().getResource(MODEL).orElseThrow(() -> new IllegalStateException("missing " + String.valueOf(MODEL)));
        try (InputStreamReader reader = new InputStreamReader(resource.open(), StandardCharsets.UTF_8);){
            JsonObject root = JsonParser.parseReader((Reader)reader).getAsJsonObject();
            JsonArray boneArray = root.getAsJsonArray("bones");
            Bone[] bones = new Bone[boneArray.size()];
            for (int i = 0; i < bones.length; ++i) {
                JsonObject obj = boneArray.get(i).getAsJsonObject();
                Bone bone = new Bone();
                bone.name = obj.has("name") && !obj.get("name").isJsonNull() ? obj.get("name").getAsString() : "";
                bone.pivot = SoulBlackHoleMesh.floats(obj.getAsJsonArray("pivot"));
                bone.rotation = SoulBlackHoleMesh.floats(obj.getAsJsonArray("rotation"));
                bone.tris = SoulBlackHoleMesh.floats(obj.getAsJsonArray("tris"));
                bone.glow = SoulBlackHoleMesh.floats(obj.getAsJsonArray("glow"));
                JsonArray children = obj.getAsJsonArray("children");
                bone.children = new int[children == null ? 0 : children.size()];
                for (int c = 0; c < bone.children.length; ++c) {
                    bone.children[c] = children.get(c).getAsInt();
                }
                bones[i] = bone;
            }
            JsonArray rootArray = root.getAsJsonArray("roots");
            int[] roots = new int[rootArray == null ? 0 : rootArray.size()];
            for (int i = 0; i < roots.length; ++i) {
                roots[i] = rootArray.get(i).getAsInt();
            }
            SoulBlackHoleMesh soulBlackHoleMesh = new SoulBlackHoleMesh(bones, roots);
            return soulBlackHoleMesh;
        }
    }

    private static float[] floats(JsonArray array) {
        if (array == null) {
            return new float[0];
        }
        float[] out = new float[array.size()];
        for (int i = 0; i < out.length; ++i) {
            out[i] = array.get(i).getAsFloat();
        }
        return out;
    }

    float modelRadius() {
        return this.modelRadius;
    }

    private static float measureRadius(Bone[] bones) {
        float radius = 0.5f;
        for (Bone bone : bones) {
            int i = 0;
            while (i + 4 < bone.tris.length) {
                float x = bone.tris[i];
                float z = bone.tris[i + 2];
                float distance = (float)Math.sqrt(x * x + z * z);
                if (distance > radius) {
                    radius = distance;
                }
                i += 5;
            }
        }
        return radius;
    }

    private static float measureCore(Bone[] bones, float[] center) {
        float minX = Float.MAX_VALUE;
        float minY = Float.MAX_VALUE;
        float minZ = Float.MAX_VALUE;
        float maxX = -3.4028235E38f;
        float maxY = -3.4028235E38f;
        float maxZ = -3.4028235E38f;
        boolean found = false;
        for (Bone bone : bones) {
            if (!CORE_BONE.equals(bone.name) || bone.tris.length == 0) continue;
            found = true;
            int i = 0;
            while (i + 2 < bone.tris.length) {
                minX = Math.min(minX, bone.tris[i]);
                maxX = Math.max(maxX, bone.tris[i]);
                minY = Math.min(minY, bone.tris[i + 1]);
                maxY = Math.max(maxY, bone.tris[i + 1]);
                minZ = Math.min(minZ, bone.tris[i + 2]);
                maxZ = Math.max(maxZ, bone.tris[i + 2]);
                i += 5;
            }
        }
        if (!found) {
            return 0.0f;
        }
        center[0] = (minX + maxX) * 0.5f;
        center[1] = (minY + maxY) * 0.5f;
        center[2] = (minZ + maxZ) * 0.5f;
        float radius = 0.0f;
        for (Bone bone : bones) {
            if (!CORE_BONE.equals(bone.name)) continue;
            int i = 0;
            while (i + 2 < bone.tris.length) {
                float dx = bone.tris[i] - center[0];
                float dy = bone.tris[i + 1] - center[1];
                float dz = bone.tris[i + 2] - center[2];
                radius = Math.max(radius, (float)Math.sqrt(dx * dx + dy * dy + dz * dz));
                i += 5;
            }
        }
        return radius;
    }

    void render(PoseStack poseStack, VertexConsumer opaque, VertexConsumer glow, float time, double camX, double camY, double camZ) {
        Clip clip = Clip.of(camX, camY, camZ, this.coreCenter, this.coreRadius);
        for (int root : this.roots) {
            this.renderBone(root, poseStack, opaque, glow, time, false, clip);
        }
        for (int root : this.roots) {
            this.renderBone(root, poseStack, opaque, glow, time, true, clip);
        }
    }

    private void renderBone(int index, PoseStack poseStack, VertexConsumer opaque, VertexConsumer glow, float time, boolean glowPass, Clip clip) {
        Bone bone = this.bones[index];
        poseStack.pushPose();
        poseStack.translate(bone.pivot[0], bone.pivot[1], bone.pivot[2]);
        float[] spin = SoulBlackHoleMesh.animatedRotation(bone.name, time);
        poseStack.mulPose(Axis.ZP.rotationDegrees(bone.rotation[2] + spin[2]));
        poseStack.mulPose(Axis.YP.rotationDegrees(bone.rotation[1] + spin[1]));
        poseStack.mulPose(Axis.XP.rotationDegrees(bone.rotation[0] + spin[0]));
        float scale = SoulBlackHoleMesh.animatedScale(bone.name, time);
        if (Math.abs(scale - 1.0f) > 1.0E-4f) {
            poseStack.scale(scale, scale, scale);
        }
        poseStack.translate(-bone.pivot[0], -bone.pivot[1], -bone.pivot[2]);
        PoseStack.Pose pose = poseStack.last();
        Matrix4f matrix = pose.pose();
        Matrix3f normal = pose.normal();
        if (glowPass) {
            if (bone.glow.length > 0) {
                SoulBlackHoleMesh.drawGlow(glow, matrix, normal, bone.glow, clip);
            }
        } else if (bone.tris.length > 0) {
            boolean core = CORE_BONE.equals(bone.name);
            SoulBlackHoleMesh.drawTriangles(core ? opaque : glow, matrix, normal, bone.tris, core, clip);
        }
        for (int child : bone.children) {
            this.renderBone(child, poseStack, opaque, glow, time, glowPass, clip);
        }
        poseStack.popPose();
    }

    private static void drawTriangles(VertexConsumer consumer, Matrix4f matrix, Matrix3f normal, float[] tris, boolean black, Clip clip) {
        int brightness = black ? 0 : 255;
        int i = 0;
        while (i + 14 < tris.length) {
            if (black || !clip.hidden(tris, i, 5, matrix)) {
                SoulBlackHoleMesh.vertex(consumer, matrix, normal, tris, i, brightness);
                SoulBlackHoleMesh.vertex(consumer, matrix, normal, tris, i + 5, brightness);
                SoulBlackHoleMesh.vertex(consumer, matrix, normal, tris, i + 10, brightness);
                SoulBlackHoleMesh.vertex(consumer, matrix, normal, tris, i, brightness);
                SoulBlackHoleMesh.vertex(consumer, matrix, normal, tris, i, brightness);
                SoulBlackHoleMesh.vertex(consumer, matrix, normal, tris, i + 10, brightness);
                SoulBlackHoleMesh.vertex(consumer, matrix, normal, tris, i + 5, brightness);
                SoulBlackHoleMesh.vertex(consumer, matrix, normal, tris, i, brightness);
            }
            i += 15;
        }
    }

    private static void vertex(VertexConsumer consumer, Matrix4f matrix, Matrix3f normal, float[] tris, int offset, int brightness) {
        consumer.vertex(matrix, tris[offset], tris[offset + 1], tris[offset + 2]).color(brightness, brightness, brightness, 255).uv(tris[offset + 3], tris[offset + 4]).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(0xF000F0).normal(normal, 0.0f, 1.0f, 0.0f).endVertex();
    }

    private static void drawGlow(VertexConsumer consumer, Matrix4f matrix, Matrix3f normal, float[] tris, Clip clip) {
        int stride = 27;
        int i = 0;
        while (i + stride <= tris.length) {
            if (!clip.hidden(tris, i, 9, matrix)) {
                SoulBlackHoleMesh.glowVertex(consumer, matrix, normal, tris, i);
                SoulBlackHoleMesh.glowVertex(consumer, matrix, normal, tris, i + 9);
                SoulBlackHoleMesh.glowVertex(consumer, matrix, normal, tris, i + 18);
                SoulBlackHoleMesh.glowVertex(consumer, matrix, normal, tris, i);
            }
            i += stride;
        }
    }

    private static void glowVertex(VertexConsumer consumer, Matrix4f matrix, Matrix3f normal, float[] tris, int offset) {
        consumer.vertex(matrix, tris[offset], tris[offset + 1], tris[offset + 2]).color((int)tris[offset + 5], (int)tris[offset + 6], (int)tris[offset + 7], (int)tris[offset + 8]).uv(tris[offset + 3], tris[offset + 4]).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(0xF000F0).normal(normal, 0.0f, 1.0f, 0.0f).endVertex();
    }

    private static float[] animatedRotation(String name, float time) {
        if (name == null || name.isEmpty()) {
            return NO_ROTATION;
        }
        switch (name) {
            case "accretion_spin": 
            case "drawn_souls": {
                return new float[]{0.0f, -138.46155f * time, 0.0f};
            }
            case "tidal_wisps": 
            case "debris_orbit": {
                return new float[]{0.0f, -69.230774f * time, 0.0f};
            }
            case "lens_orbit": {
                return new float[]{0.0f, 69.230774f * time, 0.0f};
            }
            case "disk_inclination": {
                float phase = (float)Math.PI * 2 * time / 5.2f;
                return new float[]{-4.0f * (float)Math.sin(phase), 0.0f, 7.0f * (float)Math.cos(phase)};
            }
        }
        return NO_ROTATION;
    }

    private static float animatedScale(String name, float time) {
        if (name == null) {
            return 1.0f;
        }
        switch (name) {
            case "singularity": {
                return 1.0f + 0.0125f * (1.0f - (float)Math.cos((float)Math.PI * 2 * time / 2.6f));
            }
            case "capture_a": {
                return SoulBlackHoleMesh.shrinkCycle(time, 0.0f);
            }
            case "capture_b": {
                return SoulBlackHoleMesh.shrinkCycle(time, 0.34f);
            }
            case "capture_c": {
                return SoulBlackHoleMesh.shrinkCycle(time, 0.67f);
            }
        }
        return 1.0f;
    }

    private static float shrinkCycle(float time, float phase) {
        float progress = (time / 2.6f + phase) % 1.0f;
        return Math.max(0.02f, 1.0f - progress);
    }

    static boolean isReady() {
        return SoulBlackHoleMesh.get() != null;
    }

    private static final class Bone {
        String name = "";
        float[] pivot = new float[]{0.0f, 0.0f, 0.0f};
        float[] rotation = new float[]{0.0f, 0.0f, 0.0f};
        float[] tris = new float[0];
        float[] glow = new float[0];
        int[] children = new int[0];

        private Bone() {
        }
    }

    private static final class Clip {
        private final double camX;
        private final double camY;
        private final double camZ;
        private final double dirX;
        private final double dirY;
        private final double dirZ;
        private final double length;
        private final double radiusSq;
        private final boolean active;

        private Clip(double camX, double camY, double camZ, double dirX, double dirY, double dirZ, double length, double radius, boolean active) {
            this.camX = camX;
            this.camY = camY;
            this.camZ = camZ;
            this.dirX = dirX;
            this.dirY = dirY;
            this.dirZ = dirZ;
            this.length = length;
            this.radiusSq = radius * radius;
            this.active = active;
        }

        static Clip of(double camX, double camY, double camZ, float[] core, float radius) {
            double dx = (double)core[0] - camX;
            double dy = (double)core[1] - camY;
            double dz = (double)core[2] - camZ;
            double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (radius <= 0.0f || length < Math.max(0.5, (double)radius * 1.5)) {
                return new Clip(camX, camY, camZ, 0.0, 0.0, 0.0, 0.0, radius, false);
            }
            return new Clip(camX, camY, camZ, dx / length, dy / length, dz / length, length, radius, true);
        }

        boolean hidden(float[] data, int offset, int stride, Matrix4f matrix) {
            double z;
            double y;
            if (!this.active) {
                return false;
            }
            float lx = (data[offset] + data[offset + stride] + data[offset + stride * 2]) / 3.0f;
            float ly = (data[offset + 1] + data[offset + stride + 1] + data[offset + stride * 2 + 1]) / 3.0f;
            float lz = (data[offset + 2] + data[offset + stride + 2] + data[offset + stride * 2 + 2]) / 3.0f;
            double x = (double)matrix.m00() * (double)lx + (double)matrix.m01() * (double)ly + (double)matrix.m02() * (double)lz + (double)matrix.m03() - this.camX;
            double along = x * this.dirX + (y = (double)matrix.m10() * (double)lx + (double)matrix.m11() * (double)ly + (double)matrix.m12() * (double)lz + (double)matrix.m13() - this.camY) * this.dirY + (z = (double)matrix.m20() * (double)lx + (double)matrix.m21() * (double)ly + (double)matrix.m22() * (double)lz + (double)matrix.m23() - this.camZ) * this.dirZ;
            if (along >= this.length) {
                return false;
            }
            double perpSq = x * x + y * y + z * z - along * along;
            return perpSq < this.radiusSq;
        }
    }
}

