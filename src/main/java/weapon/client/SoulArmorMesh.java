package weapon.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import org.slf4j.Logger;

final class SoulArmorMesh {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation MODEL = ResourceLocation.fromNamespaceAndPath((String)"malice_enhanced", (String)"models/entity/soul_armor_mesh.json");
    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath((String)"malice_enhanced", (String)"textures/models/armor/soul_armour.png");
    private static SoulArmorMesh cached;
    private static boolean loadFailed;
    private final Map<String, Part> parts;

    private SoulArmorMesh(Map<String, Part> parts) {
        this.parts = parts;
    }

    static ResourceLocation texture() {
        return TEXTURE;
    }

    static SoulArmorMesh get() {
        if (cached != null || loadFailed) {
            return cached;
        }
        try {
            cached = SoulArmorMesh.load();
        }
        catch (Exception exception) {
            loadFailed = true;
            LOGGER.warn("[SoulArmor] \u7f51\u683c\u52a0\u8f7d\u5931\u8d25\uff1a{}", exception.toString());
        }
        return cached;
    }

    Part part(String piece, String part) {
        return this.parts.get(piece + "." + part);
    }

    private static SoulArmorMesh load() throws Exception {
        JsonObject root;
        Optional resource = Minecraft.getInstance().getResourceManager().getResource(MODEL);
        if (resource.isEmpty()) {
            throw new IllegalStateException("missing " + String.valueOf(MODEL));
        }
        try (InputStreamReader reader = new InputStreamReader(((Resource)resource.get()).open(), StandardCharsets.UTF_8);){
            root = JsonParser.parseReader((Reader)reader).getAsJsonObject();
        }
        HashMap<String, Part> parts = new HashMap<String, Part>();
        JsonObject pieces = root.getAsJsonObject("pieces");
        for (Map.Entry piece : pieces.entrySet()) {
            JsonObject partMap = ((JsonElement)piece.getValue()).getAsJsonObject();
            for (Map.Entry part : partMap.entrySet()) {
                parts.put((String)piece.getKey() + "." + (String)part.getKey(), Part.parse(((JsonElement)part.getValue()).getAsJsonArray()));
            }
        }
        return new SoulArmorMesh(parts);
    }

    static final class Part {
        final float[] positions;
        final float[] uvs;
        final float[] normals;
        final int quads;

        private Part(float[] positions, float[] uvs, float[] normals, int quads) {
            this.positions = positions;
            this.uvs = uvs;
            this.normals = normals;
            this.quads = quads;
        }

        static Part parse(JsonArray array) {
            int quads = array.size();
            float[] positions = new float[quads * 12];
            float[] uvs = new float[quads * 8];
            float[] normals = new float[quads * 3];
            int p = 0;
            int u = 0;
            int n = 0;
            for (JsonElement element : array) {
                JsonObject quad = element.getAsJsonObject();
                for (JsonElement value : quad.getAsJsonArray("p")) {
                    positions[p++] = value.getAsFloat();
                }
                for (JsonElement value : quad.getAsJsonArray("uv")) {
                    uvs[u++] = value.getAsFloat();
                }
                for (JsonElement value : quad.getAsJsonArray("n")) {
                    normals[n++] = value.getAsFloat();
                }
            }
            return new Part(positions, uvs, normals, quads);
        }
    }
}

