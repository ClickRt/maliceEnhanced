package wither_title;

import com.enchantmentSkill.nativeguard.GuardNative;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import weapon.BehaviorUpgradeChain;
import weapon.IronSpellsCompat;
import weapon.WeaponItems;
import weapon.spell.SoulBlackHoleEntity;

@GameTestHolder("malice_enhanced")
@PrefixGameTestTemplate(false)
public class GuardGameTest {
    private static volatile float sink;

    private static final class TimedTarget extends Zombie {
        private int extraInvul = 5;
        private int skillHitCooldown = 8;
        private int window = 7;
        private float damageCap = 4;

        TimedTarget(ServerLevel level) {
            super(EntityType.ZOMBIE, level);
        }

        public int getHitCooldown() { return window; }
        public void setHitCooldown(int value) { window = value; }
    }

    @GameTest(template = "guard_test")
    public static void damageAndTimers(GameTestHelper helper) {
        TimedTarget target = new TimedTarget(helper.getLevel());
        Zombie attacker = new Zombie(EntityType.ZOMBIE, helper.getLevel());
        HurtGate gate = new HurtGate(target);
        try {
            helper.assertTrue(target.extraInvul == 0 && target.window == 0, "hurt timer release");
            helper.assertTrue(target.skillHitCooldown == 8 && target.damageCap > 4, "skill isolation");
        } finally {
            gate.restore();
        }
        helper.assertTrue(target.window == 7 && target.extraInvul == 5 && target.damageCap == 4, "restore");
        float hp = target.getHealth();
        helper.assertTrue(!BehaviorUpgradeChain.pursueIfClamped(target, attacker, 8, hp), "first zero hit");
        helper.assertTrue(!BehaviorUpgradeChain.pursueIfClamped(target, attacker, 8, hp), "duplicate hit");
        target.setHealth(hp - 2);
        helper.assertTrue(BehaviorUpgradeChain.pursueIfClamped(target, attacker, 8, hp), "low damage");
        helper.assertTrue(Math.abs(target.getHealth() - (hp - 8)) < 0.001F, "damage counted twice");
        System.out.println("GUARD_TEST cooldown=true restore=true deficit=true");
        helper.succeed();
    }

    @GameTest(template = "guard_test", timeoutTicks = 340)
    public static void guardWarmup(GameTestHelper helper) {
        helper.assertTrue(GuardNative.available(), "native missing");
        helper.assertTrue(GuardNative.integrityCount() == 7, "baseline count " + GuardNative.integrityCount());
        Zombie subject = new Zombie(EntityType.ZOMBIE, helper.getLevel());
        for (int i = 0; i < 150000; ++i) sink = subject.getHealth();
        helper.runAtTickTime(215, () -> {
            int rank = GuardNative.integrityVerifyRank(LivingEntity.class, "getHealth", "()F");
            helper.assertTrue(rank == 1 && !WitherGuard.isNativeFailClosed(), "warm integrity rank=" + rank);
            System.out.println("GUARD_TEST warmRank=" + rank + " watched=" + GuardNative.integrityCount());
            helper.succeed();
        });
    }

    @GameTest(template = "guard_test")
    public static void soulBlackHole(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var caster = helper.makeMockSurvivalPlayer();
        var origin = helper.absolutePos(new BlockPos(1, 2, 1)).getCenter();
        caster.moveTo(origin.x, origin.y, origin.z, 0.0F, 85.0F);
        ItemStack stack = new ItemStack(WeaponItems.SOUL_SWORD.get());
        AABB castingRange = new AABB(origin, origin).inflate(48.0);
        boolean linked = IronSpellsCompat.isLoaded();
        if (linked) {
            IronSpellFixture.cast(helper, caster, stack);
        } else {
            IronSpellsCompat.prepareSword(stack);
            helper.assertTrue(IronSpellsCompat.createSoulScroll().isEmpty(), "scroll without Iron");
            helper.assertTrue(SoulBlackHoleEntity.spawn(level, origin, caster, 16.0F, 12.0F), "entity spawn");
        }
        var holes = level.getEntitiesOfClass(SoulBlackHoleEntity.class, castingRange);
        helper.assertTrue(holes.size() == 1, "black hole spawn");
        var hole = holes.get(0);
        Zombie target = new Zombie(EntityType.ZOMBIE, level);
        target.setNoAi(true);
        target.setNoGravity(true);
        target.moveTo(hole.getX() + 2, hole.getY(), hole.getZ(), 0, 0);
        float health = target.getHealth();
        helper.assertTrue(level.addFreshEntity(target), "black hole target");
        helper.runAtTickTime(15, () -> {
            helper.assertTrue(target.getHealth() < health, "black hole damage");
            hole.discard();
            target.discard();
            System.out.println("GUARD_TEST black hole damage=true Iron cast=" + linked);
            helper.succeed();
        });
    }

    // Keep the optional API types out of the enclosing test class.
    private static final class IronSpellFixture {
        static void cast(GameTestHelper helper, net.minecraft.world.entity.player.Player caster, ItemStack sword) {
            var spell = weapon.spell.SoulSpells.SOUL_BLACK_HOLE.get();
            var magic = new io.redspace.ironsspellbooks.api.magic.MagicData();
            helper.assertTrue(!spell.checkPreCastConditions(helper.getLevel(), 6, caster, magic), "unarmed cast");
            caster.setItemSlot(EquipmentSlot.MAINHAND, sword);
            IronSpellsCompat.prepareSword(sword);
            var container = io.redspace.ironsspellbooks.api.spells.ISpellContainer.get(sword);
            var imbued = container.getSpellAtIndex(0);
            helper.assertTrue(imbued.getSpell() == spell && imbued.getLevel() == 6 && imbued.isLocked(), "sword imbue");
            var scroll = IronSpellsCompat.createSoulScroll();
            helper.assertTrue(!scroll.isEmpty() &&
                    io.redspace.ironsspellbooks.api.spells.ISpellContainer.get(scroll).getSpellAtIndex(0).getSpell() == spell,
                    "soul black hole scroll");
            ItemStack nidus = new ItemStack(WeaponItems.SOUL_SWORD_NIDUS.get());
            IronSpellsCompat.prepareSword(nidus);
            helper.assertTrue(io.redspace.ironsspellbooks.api.spells.ISpellContainer.get(nidus).isEmpty(), "nidus spell");
            helper.assertTrue(spell.checkPreCastConditions(helper.getLevel(), 6, caster, magic), "precast with soul sword");
            spell.onCast(helper.getLevel(), 6, caster, io.redspace.ironsspellbooks.api.spells.CastSource.SWORD, magic);
            System.out.println("GUARD_TEST Iron school, spell, sword imbue and scroll=true");
        }
    }

    @GameTest(template = "guard_test", timeoutTicks = 1140)
    public static void finalSkillReleasesLedger(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        WitherBoss boss = new WitherBoss(EntityType.WITHER, level);
        boss.setNoAi(true);
        boss.setNoGravity(true);
        boss.moveTo(helper.absolutePos(new BlockPos(1, 1, 1)), 0, 0);
        boss.addTag("undefined_wither");
        helper.assertTrue(level.addFreshEntity(boss), "final skill spawn");
        long high = boss.getUUID().getMostSignificantBits();
        long low = boss.getUUID().getLeastSignificantBits();
        WitherTitleHelper.beginSelfRemoval();
        try {
            WitherTitleHelper.setHiddenHp(boss, 0.0F);
        } finally {
            WitherTitleHelper.endSelfRemoval();
        }
        WitherFinalSkill.triggerUndefinedLockHealth(boss);
        boolean soulBlackHoleTail = IronSpellsCompat.isLoaded();
        int duration = soulBlackHoleTail ? WitherTitleHelper.UNDEFINED_DISSOLVE_TICKS + SoulBlackHoleEntity.DURATION_TICKS
                : WitherTitleHelper.UNDEFINED_FINAL_TOTAL_TICKS;
        if (soulBlackHoleTail) {
            helper.runAtTickTime(220, () -> helper.assertTrue(
                    level.getEntitiesOfClass(SoulBlackHoleEntity.class, boss.getBoundingBox().inflate(40.0)).stream()
                            .anyMatch(hole -> hole.getOwner() == boss), "tail black hole spawn"));
        }
        helper.runAtTickTime(duration - 30, () -> helper.assertTrue(!boss.isRemoved(), "final skill ended too early"));
        helper.runAtTickTime(duration + 10, () -> {
            helper.assertTrue(boss.isRemoved(), "final skill did not remove boss");
            helper.assertTrue(!GuardNative.ledgerHas(high, low), "slot after final skill");
            System.out.println("GUARD_TEST final skill=true slot released=true");
            helper.succeed();
        });
    }

    @GameTest(template = "guard_test")
    public static void restoreAndUnload(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        WitherBoss boss = new WitherBoss(EntityType.WITHER, level);
        boss.setNoAi(true);
        boss.setNoGravity(true);
        boss.moveTo(helper.absolutePos(new BlockPos(1, 1, 1)), 0, 0);
        boss.addTag("undefined_wither");
        helper.assertTrue(level.addFreshEntity(boss), "spawn");
        long high = boss.getUUID().getMostSignificantBits();
        long low = boss.getUUID().getLeastSignificantBits();
        helper.assertTrue(GuardNative.ledgerHas(high, low), "missing slot");
        float hp = GuardNative.ledgerHealth(high, low);
        helper.assertTrue(hp > 10, "initial hp");
        WitherTitleHelper.setHiddenHpFromNative(boss, hp - 5);
        WitherTitleHelper.restoreDisplayHealth(boss, hp - 6);
        helper.runAtTickTime(3, () -> {
            helper.assertTrue(WitherTitleHelper.peekHiddenHp(boss) == hp, "hidden mismatch");
            helper.assertTrue(WitherTitleHelper.rawHealth(boss) == hp, "display mismatch");
            PersistentEntitySectionManager<Entity> manager = ObfuscationReflectionHelper.getPrivateValue(
                    ServerLevel.class, level, "f_143244_");
            EntitySectionStorage<Entity> storage = ObfuscationReflectionHelper.getPrivateValue(
                    PersistentEntitySectionManager.class, manager, "f_157495_");
            var section = storage.getOrCreateSection(SectionPos.asLong(boss.blockPosition()));
            helper.assertTrue(section.remove(boss), "section removal");
            WitherGuardGeneric.checkEntityPresence(boss, level);
            helper.assertTrue(section.getEntities().filter(e -> e == boss).count() == 1, "section repair");
            boss.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            helper.assertTrue(!GuardNative.ledgerHas(high, low), "slot after unload");
            helper.assertTrue(!WitherTitleHelper.liveWithers().contains(boss), "live reference after unload");
            System.out.println("GUARD_TEST ledger=true section=true unload=true");
            helper.succeed();
        });
    }
}
