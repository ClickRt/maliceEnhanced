package weapon.net;

import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import weapon.client.SoulShieldClientState;

public class S2CSoulShieldPack {
    private final float value;
    private final float effectiveHealth;

    public S2CSoulShieldPack(FriendlyByteBuf buf) {
        this(buf.readFloat(), buf.readableBytes() >= Float.BYTES ? buf.readFloat() : Float.NaN);
    }

    public S2CSoulShieldPack(float value, float effectiveHealth) {
        this.value = value;
        this.effectiveHealth = effectiveHealth;
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeFloat(this.value);
        if (Float.isFinite(effectiveHealth)) buf.writeFloat(effectiveHealth);
    }

    public void run(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> SoulShieldClientState.set(this.value, this.effectiveHealth)));
        ctx.get().setPacketHandled(true);
    }
}

