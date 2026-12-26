package wither_title.client;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import wither_title.WitherTitleHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

@OnlyIn(Dist.CLIENT)
@Mod.EventBusSubscriber(modid = "malice_enhanced", bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class WitherChargeAfterimage {
    static final int LIFE = 4;
    /** 瞬移替身残影的存在时长（比普通残影长，用来"骗"一下视线） */
    static final int DECOY_LIFE = 12;
    private static final List<Ghost> GHOSTS = new ArrayList<>();
    private static final Map<Integer, Vec3> LAST = new HashMap<>();

    private WitherChargeAfterimage() {
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            GHOSTS.clear();
            LAST.clear();
            return;
        }
        AABB box = minecraft.player.getBoundingBox().inflate(80.0D);
        for (WitherBoss wither : minecraft.level.getEntitiesOfClass(WitherBoss.class, box,
                WitherTitleHelper::isUndefinedWither)) {
            Vec3 now = wither.position();
            Vec3 prev = LAST.put(wither.getId(), now);
            if (prev == null) continue;
            double distSq = prev.distanceToSqr(now);
            if (distSq < 1.44D) continue;
            // 瞬移（有 BLINK_TICKS 且位移够大）：不再拖一条线，而是在起点留一个会闪的替身
            if (WitherTitleHelper.getBlinkTicks(wither) > 0 && distSq >= 6.25D) {
                GHOSTS.add(Ghost.decoy(wither.getId(), prev.x, prev.y, prev.z, wither.getYRot()));
                continue;
            }
            int count = Mth.clamp((int) Math.ceil(Math.sqrt(distSq) / 1.5D), 3, 16);
            for (int i = 0; i < count; i++) {
                double t = i / (double) count;
                GHOSTS.add(new Ghost(wither.getId(),
                        Mth.lerp(t, prev.x, now.x),
                        Mth.lerp(t, prev.y, now.y),
                        Mth.lerp(t, prev.z, now.z),
                        wither.getYRot()));
            }
        }
        Iterator<Ghost> it = GHOSTS.iterator();
        while (it.hasNext()) {
            Ghost ghost = it.next();
            if (++ghost.age > ghost.life) it.remove();
        }
    }

    public static List<Ghost> ghostsFor(int entityId) {
        List<Ghost> found = new ArrayList<>();
        for (Ghost ghost : GHOSTS) {
            if (ghost.entityId == entityId) found.add(ghost);
        }
        return found;
    }

    public static final class Ghost {
        public final int entityId;
        public final double x;
        public final double y;
        public final double z;
        public final float yRot;
        /** true = 瞬移替身（更亮、闪动、存活更久） */
        public final boolean decoy;
        public final int life;
        public int age;

        Ghost(int entityId, double x, double y, double z, float yRot) {
            this(entityId, x, y, z, yRot, false, LIFE);
        }

        private Ghost(int entityId, double x, double y, double z, float yRot, boolean decoy, int life) {
            this.entityId = entityId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yRot = yRot;
            this.decoy = decoy;
            this.life = life;
        }

        static Ghost decoy(int entityId, double x, double y, double z, float yRot) {
            return new Ghost(entityId, x, y, z, yRot, true, DECOY_LIFE);
        }
    }
}
