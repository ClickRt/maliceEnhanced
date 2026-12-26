package wither_title.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 冰霜头衔演出：玩家在"天光变冷"（{@link WitherTitleSkyTint#getBlend()} 上来）且身上有凋零效果时，
 * 屏幕上叠一层会平滑淡入淡出的霜雾，强度随凋零等级提升。
 */
@Mod.EventBusSubscriber(modid = "malice_enhanced", bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class WitherTitleFrostVeil {
    private static final ResourceLocation VEIL = new ResourceLocation("malice_enhanced", "textures/gui/frost_veil.png");
    private static final float FADE_RATE = 0.08F;
    private static float strength = 0.0F;

    private WitherTitleFrostVeil() {
    }

    @SubscribeEvent(priority = EventPriority.NORMAL)
    public static void onRenderGuiPost(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) {
            strength = 0.0F;
            return;
        }
        float target = 0.0F;
        if (WitherTitleSkyTint.getBlend() > 0.25F && player.hasEffect(MobEffects.WITHER)) {
            int amp = Math.max(0, player.getEffect(MobEffects.WITHER).getAmplifier());
            target = Mth.clamp(0.42F + amp * 0.22F, 0.42F, 0.85F);
        }
        strength += (target - strength) * FADE_RATE;
        if (strength < 0.01F) return;
        GuiGraphics gui = event.getGuiGraphics();
        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();
        RenderSystem.setShaderColor(0.82F, 0.92F, 1.0F, strength);
        gui.blit(VEIL, 0, 0, 0.0F, 0.0F, w, h, w, h);
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
    }
}
