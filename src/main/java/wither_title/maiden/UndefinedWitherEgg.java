package wither_title.maiden;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.RegisterEvent;

/**
 * 未定义凋灵刷怪蛋。自行挂到物品注册表和原版刷怪蛋创造栏，
 * 不依赖 {@code WeaponItems} 的 DeferredRegister。
 */
@Mod.EventBusSubscriber(modid = "malice_enhanced", bus = Mod.EventBusSubscriber.Bus.MOD)
public final class UndefinedWitherEgg extends Item {
    public static UndefinedWitherEgg EGG;

    private UndefinedWitherEgg() {
        super(new Item.Properties());
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.ITEM,
                new ResourceLocation("malice_enhanced", "undefined_wither_spawn_egg"),
                () -> {
                    if (EGG == null) {
                        EGG = new UndefinedWitherEgg();
                    }
                    return EGG;
                });
    }

    @SubscribeEvent
    public static void creativeTab(BuildCreativeModeTabContentsEvent event) {
        if (EGG != null && event.getTabKey().equals(CreativeModeTabs.SPAWN_EGGS)) {
            event.accept(() -> EGG);
        }
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null || !player.mayBuild()) {
            return InteractionResult.FAIL;
        }
        Level level = context.getLevel();
        if (!(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.SUCCESS;
        }
        BlockPos pos = context.getClickedPos().relative(context.getClickedFace());
        if (!serverLevel.mayInteract(player, pos)
                || !player.mayUseItemAt(pos, context.getClickedFace(), context.getItemInHand())) {
            return InteractionResult.FAIL;
        }
        WitherBoss boss = EntityType.WITHER.create(serverLevel);
        if (boss == null) {
            return InteractionResult.FAIL;
        }
        boss.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, context.getRotation() + 180.0F, 0.0F);
        boss.yBodyRot = boss.getYRot();
        boss.yHeadRot = boss.getYRot();
        if (!serverLevel.noCollision(boss) || !serverLevel.getWorldBorder().isWithinBounds(boss.getBoundingBox())) {
            return InteractionResult.FAIL;
        }
        boss.addTag("undefined_wither");
        if (!serverLevel.addFreshEntity(boss)) {
            return InteractionResult.FAIL;
        }
        if (!player.getAbilities().instabuild) {
            context.getItemInHand().shrink(1);
        }
        serverLevel.gameEvent(player, GameEvent.ENTITY_PLACE, pos);
        return InteractionResult.CONSUME;
    }
}
