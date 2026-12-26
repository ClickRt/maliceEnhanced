package weapon.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import weapon.SoulBowItem;
import weapon.entity.SingleHeadArrowEntity;

@Mod.EventBusSubscriber(modid="malice_enhanced", bus=Mod.EventBusSubscriber.Bus.MOD, value={Dist.CLIENT})
public final class SoulBowChargeOverlay
implements IGuiOverlay {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath((String)"malice_enhanced", (String)"soul_bow_charge");
    private static final int MAX_CHARGE_TICKS = 200;
    private static final int BAR_WIDTH = 116;
    private static final int BAR_HEIGHT = 4;
    private static final int BAR_OFFSET_Y = 13;
    private static final int COLOR_LOW = 1614025;
    private static final int COLOR_MID = 10181887;
    private static final int COLOR_HIGH = 16766814;

    @SubscribeEvent
    public static void onRegisterOverlays(RegisterGuiOverlaysEvent event) {
        event.registerAboveAll(ID.getPath(), (IGuiOverlay)new SoulBowChargeOverlay());
    }

    public void render(ForgeGui gui, GuiGraphics graphics, float partialTick, int width, int height) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) {
            return;
        }
        if (mc.options.hideGui || mc.screen != null) {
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
        float fraction = Mth.clamp((float)((float)ticks / 200.0f), (float)0.0f, (float)1.0f);
        int level = SingleHeadArrowEntity.chargeLevelForTicks(ticks);
        boolean full = level >= 9;
        int x0 = width / 2 - 58;
        int y0 = height / 2 + 13;
        graphics.fill(x0 - 1, y0 - 1, x0 + 116 + 1, y0 + 4 + 1, 0x40000000);
        graphics.fill(x0, y0, x0 + 116, y0 + 4, 1845892128);
        int fillWidth = Math.round(116.0f * fraction);
        if (fillWidth > 0) {
            graphics.fill(x0, y0, x0 + fillWidth, y0 + 4, SoulBowChargeOverlay.chargeColor(fraction, full, 0.72f));
            graphics.fill(x0, y0, x0 + fillWidth, y0 + 1, SoulBowChargeOverlay.chargeColor(fraction, full, 0.4f));
        }
        int fullDrawX = x0 + Math.round(11.6f);
        graphics.fill(fullDrawX, y0 - 1, fullDrawX + 1, y0 + 4 + 1, -1331959553);
        for (int i = 1; i <= 9; ++i) {
            int tick = 20 + i * 20;
            int tickX = x0 + Math.round((float)(116 * tick) / 200.0f);
            int color = tick <= ticks ? -1426063361 : 0x3CFFFFFF;
            graphics.fill(tickX, y0, tickX + 1, y0 + 4, color);
        }
        if (full) {
            float pulse = 0.55f + 0.45f * Mth.sin((float)(((float)player.tickCount + partialTick) * 0.35f));
            int alpha = (int)(Mth.clamp((float)pulse, (float)0.0f, (float)1.0f) * 140.0f) << 24;
            int glow = alpha | 0xFFD75E;
            graphics.fill(x0 - 1, y0 - 1, x0 + 116 + 1, y0, glow);
            graphics.fill(x0 - 1, y0 + 4, x0 + 116 + 1, y0 + 4 + 1, glow);
        }
        Font font = mc.font;
        String text = String.format("%.1fs  Lv.%d", Float.valueOf((float)ticks / 20.0f), level);
        int textX = width / 2 - font.width(text) / 2;
        int textColor = full ? -654321826 : -927340289;
        graphics.drawString(font, text, textX, y0 + 4 + 3, textColor, true);
    }

    private static int chargeColor(float fraction, boolean full, float alpha) {
        int rgb = full ? 16766814 : (fraction < 0.5f ? SoulBowChargeOverlay.lerpRgb(1614025, 10181887, fraction / 0.5f) : SoulBowChargeOverlay.lerpRgb(10181887, 16766814, (fraction - 0.5f) / 0.5f));
        int a = Math.round(Mth.clamp((float)alpha, (float)0.0f, (float)1.0f) * 255.0f);
        return a << 24 | rgb;
    }

    private static int lerpRgb(int from, int to, float f) {
        int r = (int)Mth.lerp((float)f, (float)(from >> 16 & 0xFF), (float)(to >> 16 & 0xFF));
        int g = (int)Mth.lerp((float)f, (float)(from >> 8 & 0xFF), (float)(to >> 8 & 0xFF));
        int b = (int)Mth.lerp((float)f, (float)(from & 0xFF), (float)(to & 0xFF));
        return r << 16 | g << 8 | b;
    }
}

