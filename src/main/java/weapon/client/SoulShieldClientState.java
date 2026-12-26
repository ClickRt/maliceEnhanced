package weapon.client;

import java.lang.ref.WeakReference;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;

public final class SoulShieldClientState {
    private static volatile float value;
    private static WeakReference<Player> owner = new WeakReference<>(null);
    private static float effectiveHealth = Float.NaN;

    private SoulShieldClientState() {
    }

    public static float get() {
        return value;
    }

    public static float effectiveHealth(Player player) {
        return owner.get() == player ? effectiveHealth : Float.NaN;
    }

    public static void set(float v, float health) {
        value = Float.isFinite(v) ? Math.max(0.0f, v) : 0.0f;
        owner = new WeakReference<>(Minecraft.getInstance().player);
        effectiveHealth = health;
    }
}

