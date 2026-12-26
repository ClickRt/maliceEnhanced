package weapon.client;

import java.util.Objects;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import weapon.armor.SoulArmorItem;

@Mod.EventBusSubscriber(modid="malice_enhanced", bus=Mod.EventBusSubscriber.Bus.FORGE, value={Dist.CLIENT})
public final class SoulShieldHud {
    private static final int MARGIN_X = 2;
    private static final int BOTTOM_MARGIN = 5;
    private static final int BAR_W = 113;
    private static final int BAR_H = 7;
    private static final float TITLE_SCALE = 0.8f;
    private static final int TITLE_GAP = 2;
    private static final int VALUE_OVERLAP = 5;
    private static final int VALUE_OUTLINE = -15722457;
    private static final int CELLS = 16;
    private static final int CELL_W = 6;
    private static final int CELL_PITCH = 7;
    private static float shown = -1.0f;
    private static float lastTarget = -1.0f;
    private static long lastFrameNanos;
    private static long flashStartNanos;
    private static boolean flashActive;
    private static boolean charging;

    private SoulShieldHud() {
    }

    @SubscribeEvent
    public static void onRenderGuiPost(RenderGuiEvent.Post event) {
        float speed;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        GuiGraphics graphics = event.getGuiGraphics();
        if (player == null || mc.level == null || mc.options.hideGui || player.isSpectator()) {
            return;
        }
        if (!SoulShieldHud.isWearingFullSet(player)) {
            shown = -1.0f;
            lastTarget = -1.0f;
            return;
        }
        float target = Math.max(0.0f, SoulShieldClientState.get());
        long now = System.nanoTime();
        float dt = lastFrameNanos == 0L ? 0.016666668f : Math.min(0.5f, (float)(now - lastFrameNanos) / 1.0E9f);
        lastFrameNanos = now;
        if (shown < 0.0f || lastTarget < 0.0f) {
            shown = target;
        } else if (target < lastTarget - 0.5f) {
            flashActive = true;
            flashStartNanos = now;
        }
        charging = target > shown + 0.5f;
        lastTarget = target;
        if (Math.abs(target - shown) > 0.01f) {
            speed = target < shown ? 14.0f : 5.0f;
            shown += (target - shown) * Math.min(1.0f, speed * dt);
            if (Math.abs(target - shown) <= 0.05f) {
                shown = target;
            }
        }
        float flash = 0.0f;
        if (flashActive) {
            long elapsed = now - flashStartNanos;
            if (elapsed >= 260000000L) {
                flashActive = false;
            } else {
                flash = 1.0f - (float)elapsed / 2.6E8f;
            }
        }
        int s = SoulShieldHudConfig.scale();
        int barW = 113 * s;
        int barH = 7 * s;
        int screenW = mc.getWindow().getGuiScaledWidth();
        int screenH = mc.getWindow().getGuiScaledHeight();
        int x;
        switch (SoulShieldHudConfig.alignX()) {
            case CENTER -> x = (screenW - barW) / 2;
            case RIGHT -> x = screenW - barW - 2;
            default -> x = 2;
        }
        x += SoulShieldHudConfig.offsetX();
        int y = screenH - 5 * s - barH + SoulShieldHudConfig.offsetY();
        if (flash > 0.75f) {
            x += s;
        }
        float ratio = Mth.clamp((shown / 777.0f), 0.0f, 1.0f);
        long gameTime = mc.level.getGameTime();
        SoulShieldHud.drawSegmentBar(graphics, x, y, barW, barH, s, ratio, gameTime, flash);
        int cur = (int)Math.floor(Math.max(0.0f, Math.min(shown, 777.0f)));
        SoulShieldHud.drawCenteredValue(graphics, mc, x, y, barW, barH, cur, flash);
        SoulShieldHud.drawTitle(graphics, mc, x, y, barW, flash);
    }

    private static void drawSegmentBar(GuiGraphics g, int x, int y, int barW, int barH, int s, float ratio, long time, float flash) {
        int lit = Mth.ceil(ratio * 16.0f);
        int base = SoulShieldHud.lerpColor(-7648286, -12591873, ratio);
        float breathe = ratio < 0.2f && ratio > 0.0f ? 0.78f + 0.22f * (0.5f + 0.5f * Mth.sin((float)(time * 0.16f))) : 1.0f;
        int courier = charging && lit > 1 ? (int)((double)time * 0.8 % (double)lit) : -1;
        float headPulse = 0.5f + 0.5f * Mth.sin((float)(time * 0.22f));
        int halo = flash > 0.01f ? SoulShieldHud.blend(-11212545, 0xFFFFFF, 0.6f * flash) : -11212545;
        int haloCol = 0x30000000 | halo & 0xFFFFFF;
        g.fill(x - s, y - s, x + barW + s, y, haloCol);
        g.fill(x - s, y + barH, x + barW + s, y + barH + s, haloCol);
        g.fill(x - s, y, x, y + barH, haloCol);
        g.fill(x + barW, y, x + barW + s, y + barH, haloCol);
        int edgeHi = flash > 0.01f ? SoulShieldHud.blend(-5639425, 0xFFFFFF, 0.85f * flash) : -5639425;
        int edgeLo = flash > 0.01f ? SoulShieldHud.blend(-13728085, 0xFFFFFF, 0.5f * flash) : -13728085;
        g.fill(x, y, x + barW, y + s, edgeHi);
        g.fill(x, y, x + s, y + barH, edgeHi);
        g.fill(x, y + barH - s, x + barW, y + barH, edgeLo);
        g.fill(x + barW - s, y, x + barW, y + barH, edgeLo);
        int track = flash > 0.01f ? SoulShieldHud.blend(-16248033, 0xFFFFFF, 0.4f * flash) : -16248033;
        g.fill(x + s, y + s, x + barW - s, y + barH - s, track);
        int innerH = barH - 2 * s;
        for (int i = 0; i < 16; ++i) {
            int col;
            int cx = x + s + i * 7 * s;
            int cy = y + s;
            int cw = 6 * s;
            if (i < lit) {
                float tail = lit <= 1 ? 1.0f : 0.78f + 0.22f * ((float) i / (float) (lit - 1));
                col = SoulShieldHud.scaleRgb(base, tail * breathe);
                if (i == lit - 1) {
                    col = SoulShieldHud.blend(col, -1441793, 0.3f + 0.3f * headPulse);
                }
                if (i == courier) {
                    col = SoulShieldHud.blend(col, 0xFFFFFF, 0.6f);
                }
            } else {
                col = flash > 0.01f ? SoulShieldHud.blend(-15918290, 0xFFFFFF, 0.3f * flash) : -15918290;
            }
            if (flash > 0.01f && i < lit) {
                col = SoulShieldHud.blend(col, 0xFFFFFF, 0.75f * flash);
            }
            if (i < lit) {
                int hiH = s;
                int midH = Math.max(s, (innerH - hiH) / 2);
                g.fill(cx, cy, cx + cw, cy + hiH, SoulShieldHud.blend(col, 0xFFFFFF, 0.45f));
                g.fill(cx, cy + hiH, cx + cw, cy + hiH + midH, col);
                g.fill(cx, cy + hiH + midH, cx + cw, cy + innerH, SoulShieldHud.scaleRgb(col, 0.55f));
                continue;
            }
            g.fill(cx, cy, cx + cw, cy + innerH, col);
        }
    }

    private static void drawCenteredValue(GuiGraphics g, Minecraft mc, int x, int y, int barW, int barH, int cur, float flash) {
        String value = Integer.toString(cur);
        String max = "/777";
        String label = value + max;
        Font font = mc.font;
        int tx = x + (barW - font.width(label)) / 2;
        int ty = y + barH - 5;
        g.drawString(font, label, tx - 1, ty, -15722457, false);
        g.drawString(font, label, tx + 1, ty, -15722457, false);
        g.drawString(font, label, tx, ty - 1, -15722457, false);
        g.drawString(font, label, tx, ty + 1, -15722457, false);
        int valueColor = flash > 0.05f ? SoulShieldHud.blend(-6757, 0xFFFFFF, flash) : -6757;
        g.drawString(font, value, tx, ty, valueColor, false);
        g.drawString(font, max, tx + font.width(value), ty, -722945, false);
    }

    private static void drawTitle(GuiGraphics g, Minecraft mc, int x, int y, int barW, float flash) {
        MutableComponent title = Component.translatable("hud.malice_enhanced.soul_shield").withStyle(ChatFormatting.BOLD);
        Font font = mc.font;
        float textW = (float)font.width(title) * 0.8f;
        int boxW = Mth.ceil(textW) + 8;
        int boxH = Mth.ceil(9.0f * 0.8f) + 4;
        int left = x + (barW - boxW) / 2;
        int top = y - 2 - boxH;
        int right = left + boxW;
        int bottom = top + boxH;
        int border = -1;
        g.fill(left + 2, top, right - 2, top + 1, border);
        g.fill(left + 2, bottom - 1, right - 2, bottom, border);
        g.fill(left, top + 2, left + 1, bottom - 2, border);
        g.fill(right - 1, top + 2, right, bottom - 2, border);
        g.fill(left + 1, top + 1, left + 2, top + 2, border);
        g.fill(right - 2, top + 1, right - 1, top + 2, border);
        g.fill(left + 1, bottom - 2, left + 2, bottom - 1, border);
        g.fill(right - 2, bottom - 2, right - 1, bottom - 1, border);
        int fill = flash > 0.05f ? SoulShieldHud.blend(-8394241, 0xFFFFFF, 0.8f * flash) : -8394241;
        g.pose().pushPose();
        g.pose().translate((float)left + ((float)boxW - textW) / 2.0f, (float)(top + 2), 0.0f);
        g.pose().scale(0.8f, 0.8f, 1.0f);
        g.drawString(font, title, 0, 0, fill, true);
        g.pose().popPose();
    }

    private static int lerpColor(int a, int b, float t) {
        t = Mth.clamp(t, 0.0f, 1.0f);
        int ar = a >> 16 & 0xFF;
        int ag = a >> 8 & 0xFF;
        int ab = a & 0xFF;
        int br = b >> 16 & 0xFF;
        int bg = b >> 8 & 0xFF;
        int bb = b & 0xFF;
        return 0xFF000000 | (int)((float)ar + (float)(br - ar) * t) << 16 | (int)((float)ag + (float)(bg - ag) * t) << 8 | (int)((float)ab + (float)(bb - ab) * t);
    }

    private static int blend(int base, int top, float strength) {
        strength = Mth.clamp(strength, 0.0f, 1.0f);
        int ar = base >> 16 & 0xFF;
        int ag = base >> 8 & 0xFF;
        int ab = base & 0xFF;
        int br = top >> 16 & 0xFF;
        int bg = top >> 8 & 0xFF;
        int bb = top & 0xFF;
        return 0xFF000000 | (int)((float)ar + (float)(br - ar) * strength) << 16 | (int)((float)ag + (float)(bg - ag) * strength) << 8 | (int)((float)ab + (float)(bb - ab) * strength);
    }

    private static int scaleRgb(int argb, float f) {
        int r = Math.min(255, (int)((float)(argb >> 16 & 0xFF) * f));
        int g = Math.min(255, (int)((float)(argb >> 8 & 0xFF) * f));
        int b = Math.min(255, (int)((float)(argb & 0xFF) * f));
        return argb & 0xFF000000 | r << 16 | g << 8 | b;
    }

    private static boolean isWearingFullSet(LocalPlayer player) {
        return player.getItemBySlot(EquipmentSlot.HEAD).getItem() instanceof SoulArmorItem && player.getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof SoulArmorItem && player.getItemBySlot(EquipmentSlot.LEGS).getItem() instanceof SoulArmorItem && player.getItemBySlot(EquipmentSlot.FEET).getItem() instanceof SoulArmorItem;
    }
}

