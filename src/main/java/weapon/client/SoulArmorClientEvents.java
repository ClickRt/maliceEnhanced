package weapon.client;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import weapon.client.SoulArmorRenderLayer;

@Mod.EventBusSubscriber(modid="malice_enhanced", value={Dist.CLIENT})
public final class SoulArmorClientEvents {
    private SoulArmorClientEvents() {
    }

    @SubscribeEvent
    public static void onRenderLivingPre(RenderLivingEvent.Pre<?, ?> event) {
        SoulArmorRenderLayer.attachLazily(event.getRenderer());
    }
}

