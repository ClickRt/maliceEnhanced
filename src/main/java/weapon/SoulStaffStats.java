package weapon;

/**
 * 灵魂法杖的共用数值。
 *
 * <p>攻击伤害 / 攻速写的是<b>面板显示值</b>（玩家基础攻击伤害 1、基础攻速 4 已含在内），
 * 挂到属性上的修正值 = 显示值 − 基础值，这样提示框里的数字与需求一致。
 */
public final class SoulStaffStats {
    /** 面板攻击伤害：12 点。 */
    public static final double ATTACK_DAMAGE = 12.0D;
    /** 面板攻击速度：1.65。 */
    public static final double ATTACK_SPEED = 1.65D;
    /** 每刀附加的灵魂伤害：6 点（直写，绕过护甲）。 */
    public static final float SOUL_DAMAGE = 6.0F;

    private SoulStaffStats() {
    }
}
