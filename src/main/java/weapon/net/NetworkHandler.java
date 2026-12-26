package weapon.net;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;

@Mod.EventBusSubscriber(bus = Mod.EventBusSubscriber.Bus.MOD)
public class NetworkHandler {
    private static final String VERSION = "1.0";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath("malice_enhanced", "main"),
            () -> VERSION, VERSION::equals, VERSION::equals);
    private static int id = 0;

    @SubscribeEvent
    public static void init(FMLCommonSetupEvent event) {
        CHANNEL.registerMessage(id++, S2CSoulSwordTotemPack.class,
                S2CSoulSwordTotemPack::write, S2CSoulSwordTotemPack::new,
                S2CSoulSwordTotemPack::run, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        // 灵魂护盾值同步（1.0.5 灵魂护甲四件套）
        CHANNEL.registerMessage(id++, S2CSoulShieldPack.class,
                S2CSoulShieldPack::write, S2CSoulShieldPack::new,
                S2CSoulShieldPack::run, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        // 通用代理实体死亡同步（让非有限血量代理播放原版死亡动画）
        CHANNEL.registerMessage(id++, com.enchantmentSkill.net.S2CProxyDeathPack.class,
                com.enchantmentSkill.net.S2CProxyDeathPack::write, com.enchantmentSkill.net.S2CProxyDeathPack::new,
                com.enchantmentSkill.net.S2CProxyDeathPack::run, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }
}
