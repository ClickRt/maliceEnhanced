package com.enchantmentSkill.crafting;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraftforge.common.crafting.AbstractIngredient;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.common.crafting.IIngredientSerializer;

import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * 以「头衔下界之星」（{@code malice_enhanced:wither_title} 1..13）作为合成材料的自定义 Ingredient。
 * 用于三张灵魂仪式配方：无垠长魂之剑·倪都斯 / 荡魔之刃 / 灵魂像素镐。
 */
public class EntitledNetherStarIngredient extends AbstractIngredient {

    public static final ResourceLocation NAME =
            new ResourceLocation("malice_enhanced", "entitled_nether_star");

    private static final EntitledNetherStarIngredient INSTANCE = new EntitledNetherStarIngredient();

    private EntitledNetherStarIngredient() {
        super(displayStacks());
    }

    public static void register() {
        CraftingHelper.register(NAME, Serializer.SERIALIZER);
    }

    /** JEI/配方书里展示的 13 种头衔之星。 */
    private static Stream<Ingredient.Value> displayStacks() {
        return IntStream.rangeClosed(1, 13).mapToObj(i -> {
            ItemStack star = new ItemStack(Items.NETHER_STAR);
            CompoundTag tag = new CompoundTag();
            tag.putInt("malice_enhanced:wither_title", i);
            star.setTag(tag);
            return new Ingredient.ItemValue(star);
        });
    }

    @Override
    public boolean test(ItemStack stack) {
        if (!stack.is(Items.NETHER_STAR) || !stack.hasTag()) return false;
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains("malice_enhanced:wither_title")) return false;
        int title = tag.getInt("malice_enhanced:wither_title");
        return title >= 1 && title <= 13;
    }

    /** 永远不算空：这个材料靠 NBT 区分，展示栈有 13 个。 */
    @Override
    public boolean isEmpty() {
        return false;
    }

    @Override
    public boolean isSimple() {
        return false;
    }

    @Override
    public IIngredientSerializer<? extends Ingredient> getSerializer() {
        return Serializer.SERIALIZER;
    }

    @Override
    public JsonElement toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("type", NAME.toString());
        return json;
    }

    private static class Serializer implements IIngredientSerializer<EntitledNetherStarIngredient> {
        static final Serializer SERIALIZER = new Serializer();

        private Serializer() {
        }

        @Override
        public EntitledNetherStarIngredient parse(FriendlyByteBuf buffer) {
            return INSTANCE;
        }

        @Override
        public EntitledNetherStarIngredient parse(JsonObject json) {
            return INSTANCE;
        }

        @Override
        public void write(FriendlyByteBuf buffer, EntitledNetherStarIngredient ingredient) {
        }
    }
}
