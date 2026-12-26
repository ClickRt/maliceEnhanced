package wither_title;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;

import java.util.List;

/** Assigns titles, resolves catalyst summons, and initializes/resyncs the undefined Wither. */
final class WitherTitleAssignment {
    private WitherTitleAssignment() {
    }

    static void onJoinLevel(EntityJoinLevelEvent event) {

        if (event.getLevel().isClientSide()) return;
        if (!(event.getEntity() instanceof WitherBoss wither)) return;

        // 复活巡检重新挂回世界：保留血量/AI，走 resync 而不是 setup（setup 会回满血、清装备）
        if (WitherTitleHelper.isResurrecting(wither)) {
            WitherTitleHelper.endResurrect(wither);
            resyncUndefinedWither(wither);
            return;
        }

        // 读档：UNDEFINED_DATA 不进存档，必须从 ForgeData/Tags 写回同步位，客户端才能画皮肤/神环/穹顶
        if (event.loadedFromDisk()) {
            if (wither.getTags().contains("undefined_wither")
                    || wither.getPersistentData().getBoolean(WitherTitleHelper.UNDEFINED_NBT_KEY)) {
                resyncUndefinedWither(wither);
            }
            return;
        }

        // 检测未定义凋灵 tag（类似 Goety 的 tag 标记方式）
        // 召唤指令: /summon minecraft:wither ~ ~ ~ {Tags:["undefined_wither"]}
        if (wither.getTags().contains("undefined_wither")) {
            setupUndefinedWither(wither);
            return;
        }

        Integer forced = rollTitle(wither);
        if (forced != null) {
            WitherTitleHelper.setTitleId(wither, forced);
            wither.setCustomName(WitherTitleHelper.getFullDisplayName(forced));
            return;
        }

        // 在召唤凋灵的三个凋灵骷髅头 + 四个灵魂沙周围 3 格半径内丢出催化物品，定向召唤对应头衔
        Integer catalyst = rollCatalystTitle(wither);
        if (catalyst != null) {
            WitherTitleHelper.setTitleId(wither, catalyst);
            wither.setCustomName(WitherTitleHelper.getFullDisplayName(catalyst));
            return;
        }

        // 无 tag 但构造器已随机头衔的普通凋灵：在此统一命名
        // （未定义凋灵走上面的 setup 分支并清空 customName，客户端头顶只显示渐变名）
        if (WitherTitleHelper.hasTitle(wither) && !wither.hasCustomName()) {
            wither.setCustomName(WitherTitleHelper.getFullDisplayName(WitherTitleHelper.getTitleId(wither)));
        }
    }



    /**
     * 定向召唤头衔凋灵：检查召唤点周围 3 格半径内的掉落物，消耗最近的一个匹配催化物品并返回头衔 ID。
     * 只在正常搭建召唤（invulnerableTicks > 0）时生效，避免生成蛋/指令误吞地上物品。
     */
    static Integer rollCatalystTitle(WitherBoss wither) {
        if (wither.getInvulnerableTicks() <= 0) return null;
        if (!(wither.level() instanceof ServerLevel level)) return null;
        AABB search = wither.getBoundingBox().inflate(3.0D);
        List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, search,
                e -> e.isAlive() && !e.getItem().isEmpty() && mapCatalystItemToTitle(e.getItem()) > 0);
        if (items.isEmpty()) return null;
        ItemEntity chosen = null;
        double bestDist = Double.MAX_VALUE;
        for (ItemEntity item : items) {
            double dist = item.distanceToSqr(wither);
            if (dist < bestDist) {
                bestDist = dist;
                chosen = item;
            }
        }
        if (chosen == null) return null;
        ItemStack stack = chosen.getItem();
        int titleId = mapCatalystItemToTitle(stack);
        if (titleId <= 0) return null;
        stack.shrink(1);
        if (stack.isEmpty()) {
            chosen.discard();
        } else {
            chosen.setItem(stack);
        }
        level.sendParticles(ParticleTypes.END_ROD, chosen.getX(), chosen.getY() + 0.3D, chosen.getZ(),
                18, 0.25D, 0.35D, 0.25D, 0.04D);
        level.sendParticles(ParticleTypes.PORTAL, wither.getX(), wither.getY() + 1.5D, wither.getZ(),
                24, 0.5D, 0.8D, 0.5D, 0.15D);
        level.playSound(null, wither.getX(), wither.getY() + 1.0D, wither.getZ(),
                SoundEvents.ENCHANTMENT_TABLE_USE, SoundSource.HOSTILE, 1.5F, 0.8F);
        return titleId;
    }

    private static int mapCatalystItemToTitle(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0;
        Item item = stack.getItem();
        if (item == Items.SHIELD) return 1;            // 粒子护盾
        if (item == Items.ENDER_PEARL) return 2;       // 空间跃迁
        if (item == Items.SNOWBALL) return 3;          // 极寒风暴
        if (item == Items.WITHER_ROSE) return 4;       // 生机收割
        if (item == Items.LIGHTNING_ROD) return 5;     // 电击淋浴
        if (item == Items.GHAST_TEAR) return 6;        // 维生续航
        if (item == Items.BOW) return 7;               // 稳定聚焦
        if (item == Items.CROSSBOW) return 8;          // 极限充能
        if (item == Items.TNT) return 9;               // 坍缩力场
        if (item == Items.GUNPOWDER) return 10;        // 集束火箭
        if (item == Items.TOTEM_OF_UNDYING) return 11; // 复生护盾
        if (item == Items.ENCHANTED_BOOK
                && EnchantmentHelper.getEnchantments(stack).getOrDefault(Enchantments.CHANNELING, 0) > 0) {
            return 12;                                 // 球状闪电（引雷附魔书）
        }
        if (item == Items.BLAZE_POWDER) return 13;     // 末日炎爆
        return 0;
    }

    private static Integer rollTitle(WitherBoss wither) {
        for (String tag : wither.getTags()) {
            if (tag.startsWith("wtitle_")) {
                try {
                    int id = Integer.parseInt(tag.substring("wtitle_".length()));
                    if (id >= WitherTitleHelper.MIN_TITLE && id <= WitherTitleHelper.MAX_TITLE) return id;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return null;
    }

    private static void setupUndefinedWither(WitherBoss wither) {
        // 持久化 NBT 标记（先设置NBT，这样即使SynchedEntityData有问题也不会崩溃）
        wither.getPersistentData().putBoolean(WitherTitleHelper.UNDEFINED_NBT_KEY, true);
        wither.addTag("undefined_wither");

        // 尝试设置数据同步器（如果SynchedEntityData已经注册）
        try {
            wither.getEntityData().set(WitherTitleHelper.UNDEFINED_DATA, true);
            wither.getEntityData().set(WitherTitleHelper.UNDEFINED_FINAL_SKILL, false);
            wither.getEntityData().set(WitherTitleHelper.UNDEFINED_DEATH_TIME, WitherTitleHelper.UNDEFINED_FINAL_TOTAL_TICKS);
        } catch (Exception e) {
            // SynchedEntityData可能还没有注册，跳过设置
            // NBT标记已经设置，后续tick会检查并重新设置
        }

        // 移除任何头衔标签 / 构造器可能先随机写上的头衔 id
        for (String tag : wither.getTags()) {
            if (tag.startsWith("wtitle_")) {
                wither.removeTag(tag);
            }
        }
        wither.getPersistentData().remove(WitherTitleHelper.TITLE_KEY);
        // 移除自定义名称，使用 Mixin 提供的渐变存活名
        wither.setCustomName(null);
        WitherTitleHelper.enforceMaxHealth(wither);
        float maxHp = WitherTitleConfig.maxHealth();
        wither.setHealth(maxHp);
        WitherTitleHelper.initHiddenHp(wither, maxHp);
        WitherTitleHelper.registerLiveWither(wither);
        var follow = wither.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.FOLLOW_RANGE);
        if (follow != null) {
            follow.setBaseValue(128.0D);
        }
    }

    /** 读档后写回同步位，不重置血量/尾杀状态 */
    private static void resyncUndefinedWither(WitherBoss wither) {
        wither.getPersistentData().putBoolean(WitherTitleHelper.UNDEFINED_NBT_KEY, true);
        wither.addTag("undefined_wither");
        try {
            if (!Boolean.TRUE.equals(wither.getEntityData().get(WitherTitleHelper.UNDEFINED_DATA))) {
                wither.getEntityData().set(WitherTitleHelper.UNDEFINED_DATA, true);
            }
        } catch (Exception ignored) {
        }
        wither.getPersistentData().remove(WitherTitleHelper.TITLE_KEY);
        wither.setCustomName(null);
        WitherTitleHelper.enforceMaxHealth(wither);
        // 优先用 NBT 里存的真血；没有才回落到当前显示血量（镜像血可能是 0.3999 的假死值）
        Float storedHidden = WitherTitleHelper.storedHiddenHp(wither);
        WitherTitleHelper.initHiddenHp(wither, storedHidden != null ? storedHidden : wither.getHealth());
        WitherTitleHelper.registerLiveWither(wither);
        var follow = wither.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.FOLLOW_RANGE);
        if (follow != null) {
            follow.setBaseValue(128.0D);
        }
    }


};
