package weapon;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

/**
 * 与「无垠长魂之剑 / 浩瀚星魂之弓」完全同款的<b>流动渐变物品名</b>。
 *
 * <p>三色色标、速度（每 100ms 推进一格）与逐字偏移算法都照搬
 * {@code SoulSwordItem#makeGradient}，这样法杖的名字和剑、弓放在一起是同一套观感。
 */
public final class AnimatedName {
    /** 青 → 蓝 → 紫，与 SoulSwordItem / SoulBowItem 一致。 */
    private static final int C1 = 0x06FFFA;
    private static final int C2 = 0x0412FC;
    private static final int C3 = 0x7359EB;

    private AnimatedName() {
    }

    public static Component of(String text) {
        long tick = System.currentTimeMillis() / 100L;
        MutableComponent result = Component.literal("");
        int n = Math.max(text.length(), 1);
        for (int i = 0; i < text.length(); i++) {
            float t = ((tick + i * (20 / n)) % 20) / 20.0f;
            int color = lerp3Color(C1, C2, C3, t);
            result.append(Component.literal(String.valueOf(text.charAt(i)))
                    .withStyle(Style.EMPTY.withColor(TextColor.fromRgb(color))));
        }
        return result;
    }

    private static int lerp3Color(int c1, int c2, int c3, float t) {
        if (t < 1.0f / 3.0f) {
            return lerpColor(c1, c2, t * 3.0f);
        } else if (t < 2.0f / 3.0f) {
            return lerpColor(c2, c3, (t - 1.0f / 3.0f) * 3.0f);
        } else {
            return lerpColor(c3, c1, (t - 2.0f / 3.0f) * 3.0f);
        }
    }

    private static int lerpColor(int from, int to, float t) {
        int fr = (from >> 16) & 0xFF, fg = (from >> 8) & 0xFF, fb = from & 0xFF;
        int tr = (to >> 16) & 0xFF, tg = (to >> 8) & 0xFF, tb = to & 0xFF;
        int r = (int) (fr + (tr - fr) * t);
        int g = (int) (fg + (tg - fg) * t);
        int b = (int) (fb + (tb - fb) * t);
        return (r << 16) | (g << 8) | b;
    }
}
