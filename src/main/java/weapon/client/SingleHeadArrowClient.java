package weapon.client;

import net.minecraft.world.entity.EntityType;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import weapon.WeaponEntities;
import weapon.client.SingleHeadArrowRenderer;

@Mod.EventBusSubscriber(modid="malice_enhanced", bus=Mod.EventBusSubscriber.Bus.MOD, value={Dist.CLIENT})
public final class SingleHeadArrowClient {
    private SingleHeadArrowClient() {
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(WeaponEntities.SINGLE_HEAD_ARROW.get(), SingleHeadArrowRenderer::new);
    }
}

