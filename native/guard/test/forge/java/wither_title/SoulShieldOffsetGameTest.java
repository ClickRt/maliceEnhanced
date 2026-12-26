package wither_title;

import com.enchantmentSkill.mixin.LivingEntityAccessor;
import com.enchantmentSkill.mixin.SynchedEntityDataAccessor;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import weapon.WeaponItems;
import weapon.armor.SoulArmorEvents;

@GameTestHolder("malice_enhanced")
@PrefixGameTestTemplate(false)
public final class SoulShieldOffsetGameTest {
    private static final class CappedPlayer extends Player {
        private static final EntityDataAccessor<Float> OFFSET =
                SynchedEntityData.defineId(CappedPlayer.class, EntityDataSerializers.FLOAT);
        private static final EntityDataAccessor<Float> OTHER =
                SynchedEntityData.defineId(CappedPlayer.class, EntityDataSerializers.FLOAT);
        private float externalLoss;

        CappedPlayer(GameTestHelper test) {
            super(test.getLevel(), test.absolutePos(new BlockPos(1, 2, 1)), 0.0F,
                    new GameProfile(UUID.randomUUID(), "shield-offset"));
            setItemSlot(EquipmentSlot.HEAD, new ItemStack(WeaponItems.SOUL_ARMOR_HELMET.get()));
            setItemSlot(EquipmentSlot.CHEST, new ItemStack(WeaponItems.SOUL_ARMOR_CHESTPLATE.get()));
            setItemSlot(EquipmentSlot.LEGS, new ItemStack(WeaponItems.SOUL_ARMOR_LEGGINGS.get()));
            setItemSlot(EquipmentSlot.FEET, new ItemStack(WeaponItems.SOUL_ARMOR_BOOTS.get()));
        }

        @Override protected void defineSynchedData() {
            super.defineSynchedData();
            getEntityData().define(OFFSET, 0.0F);
            getEntityData().define(OTHER, 0.0F);
        }

        @Override public boolean isCreative() { return false; }
        @Override public boolean isSpectator() { return false; }

        @Override public float getHealth() {
            return Math.min(super.getHealth(), getMaxHealth()) + 2 * getEntityData().get(OFFSET) - externalLoss;
        }

        void writeDirect(EntityDataAccessor<Float> key, float value) {
            SynchedEntityDataAccessor data = (SynchedEntityDataAccessor) getEntityData();
            data.shatter$getItem(key).setValue(value);
            onSyncedDataUpdated(key);
        }
    }

    @GameTest(template = "guard_test", timeoutTicks = 300)
    public static void invalidHealthWrites(GameTestHelper test) {
        CappedPlayer player = new CappedPlayer(test);
        EntityDataAccessor<Float> health = LivingEntityAccessor.shatter$getDataHealthId();
        for (int tick = 1; tick <= 245; tick++) {
            test.runAtTickTime(tick, () -> SoulArmorEvents.onPlayerTick(
                    new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player)));
        }
        test.runAtTickTime(246, () -> {
            test.assertTrue(SoulArmorEvents.shieldOf(player) == 777, "shield charged");
            SoulArmorEvents.acceptBaseHealthWrite(player, 13);
            player.writeDirect(health, 13);
            player.writeDirect(CappedPlayer.OTHER, Float.NEGATIVE_INFINITY);
            test.assertTrue(player.getEntityData().get(CappedPlayer.OTHER) == Float.NEGATIVE_INFINITY,
                    "unrelated nonfinite value preserved");
            player.setHealth(Float.NEGATIVE_INFINITY);
            test.assertTrue(player.getHealth() == 13 && SoulArmorEvents.shieldOf(player) == 677,
                    "invalid setter handled before clamping");
            player.writeDirect(health, Float.NEGATIVE_INFINITY);
            player.writeDirect(health, Float.NaN);
            player.writeDirect(CappedPlayer.OFFSET, Float.NEGATIVE_INFINITY);
            player.writeDirect(CappedPlayer.OFFSET, Float.NaN);
            test.assertTrue(player.getHealth() == 13 && player.isAlive(), "restore only previous health");
            test.assertTrue(SoulArmorEvents.shieldOf(player) == 677 && SoulArmorEvents.adaptStage(player) == 1,
                    "same tick invalid writes cost one charge");

            CappedPlayer empty = new CappedPlayer(test);
            SoulArmorEvents.restoreAfterWrite(empty);
            empty.writeDirect(health, Float.NEGATIVE_INFINITY);
            test.assertTrue(!empty.isAlive(), "empty shield permits lethal direct write");
        });
        for (int tick = 247; tick <= 251; tick++) {
            test.runAtTickTime(tick, () -> player.writeDirect(CappedPlayer.OFFSET, Float.NEGATIVE_INFINITY));
        }
        test.runAtTickTime(252, () -> {
            test.assertTrue(player.getHealth() == 13 && SoulArmorEvents.adaptStage(player) == 5,
                    "adaptation covers repeated nonfinite offsets");
            test.assertTrue(Math.abs(SoulArmorEvents.shieldOf(player) - 477) < 0.001F, "adapted shield cost");
            player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            player.writeDirect(health, Float.NEGATIVE_INFINITY);
            test.assertTrue(!player.isAlive(), "incomplete armor permits lethal direct write");
            test.succeed();
        });
    }

    @GameTest(template = "guard_test", timeoutTicks = 300)
    public static void cappedHealthRead(GameTestHelper test) {
        CappedPlayer player = new CappedPlayer(test);
        for (int tick = 1; tick <= 245; tick++) {
            test.runAtTickTime(tick, () -> SoulArmorEvents.onPlayerTick(
                    new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player)));
        }
        test.runAtTickTime(246, () -> {
            player.setHealth(player.getMaxHealth());
            SoulArmorEvents.restoreAfterWrite(player);
            float hp = player.getHealth();
            float full = SoulArmorEvents.shieldOf(player);
            test.assertTrue(full == SoulArmorEvents.SHIELD_MAX, "full shield");
            SynchedEntityData data = player.getEntityData();
            data.set(CappedPlayer.OTHER, -30.0F);
            data.set(CappedPlayer.OFFSET, -80.0F);
            float paid = SoulArmorEvents.shieldOf(player);
            test.assertTrue(player.isAlive() && player.getHealth() == hp && paid < full, "lethal first hit");
            SoulArmorEvents.restoreAfterWrite(player);
            test.assertTrue(SoulArmorEvents.shieldOf(player) == paid, "no double payment");
            for (int hit = 0; hit < 5; hit++) data.set(CappedPlayer.OFFSET, -1.0F);
            test.assertTrue(SoulArmorEvents.adaptStage(player) == 5, "build adaptation");
            float adapted = SoulArmorEvents.shieldOf(player);
            for (int hit = 0; hit < 100; hit++) data.set(CappedPlayer.OFFSET, -1.0F);
            test.assertTrue(player.getHealth() == hp && SoulArmorEvents.shieldOf(player) == adapted,
                    "consecutive adapted hits");
            test.assertTrue(data.get(CappedPlayer.OTHER) == -30.0F, "unrelated data unchanged");
            player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            data.set(CappedPlayer.OFFSET, -80.0F);
            test.assertTrue(!player.isAlive(), "incomplete armor allows lethal loss");

            CappedPlayer empty = new CappedPlayer(test);
            SoulArmorEvents.restoreAfterWrite(empty);
            float start = empty.getHealth();
            empty.getEntityData().set(CappedPlayer.OFFSET, -5.0F);
            test.assertTrue(empty.getHealth() < start && empty.getHealth() > start - 10.0F,
                    "empty shield retains mitigated damage");
            empty.getEntityData().set(CappedPlayer.OFFSET, -1000.0F);
            test.assertTrue(!empty.isAlive(), "empty shield allows lethal damage");

            CappedPlayer unrelated = new CappedPlayer(test);
            SoulArmorEvents.restoreAfterWrite(unrelated);
            unrelated.externalLoss = 12.0F;
            unrelated.getEntityData().set(CappedPlayer.OTHER, -6.0F);
            test.assertTrue(unrelated.getEntityData().get(CappedPlayer.OTHER) == -6.0F,
                    "unrelated write coinciding with loss is restored");
            test.succeed();
        });
    }
}
