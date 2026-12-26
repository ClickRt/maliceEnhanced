package weapon.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.Item;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.core.animatable.GeoAnimatable;
import software.bernie.geckolib.renderer.GeoItemRenderer;

/**
 * 灵魂法杖渲染器。
 *
 * <p>手持位置由<b>两处</b>共同决定，缺一不可：
 * <ul>
 *   <li>物品模型 JSON 的 {@code display} 段（{@code firstperson_righthand} /
 *       {@code thirdperson_righthand} 等）—— 决定物品相对手的位置与朝向；</li>
 *   <li>{@code IClientItemExtensions#getArmPose}（见 {@code SoulStaffItem}）——
 *       决定第三人称玩家手臂的抬举角度。</li>
 * </ul>
 *
 * <p>本类只做两件事：把 GeckoLib 的坐标系对齐回原版，以及处理物品栏图标的角度。
 */
public class SoulStaffItemRenderer<T extends Item & GeoAnimatable>
extends GeoItemRenderer<T> {
    /** 整体缩放，让法杖在手中大小合适 */
    private static final float RENDER_SCALE = 0.72f;

    // ------------------------------------------------------------------
    // 三个外部常量，全部来自反编译；升级 MC / GeckoLib 后必须重新核对
    // ------------------------------------------------------------------

    /**
     * 原版 {@code ItemRenderer#render} 在调用 {@code BlockEntityWithoutLevelRenderer}
     * <b>之前</b>无条件执行的位移：
     * <pre>poseStack.translate(-0.5F, -0.5F, -0.5F);</pre>
     * 它发生在 {@code display} 变换之后，因此会被 {@code ground.scale} 一起缩放。
     */
    private static final float VANILLA_ORIGIN_SHIFT = 0.5f;

    /**
     * GeckoLib {@code GeoItemRenderer#preRender} 在 {@code scale(RENDER_SCALE)}
     * <b>之后</b>补的位移：
     * <pre>poseStack.translate(0.5F, 0.51F, 0.5F);</pre>
     * 因为它在缩放之后，回不到原版的半个方块，只还原了 {@code RENDER_SCALE * 0.5}。
     * 注意 Y 是 0.51 而不是 0.5，两者不能互相替代。
     */
    private static final float GECKOLIB_POST_SHIFT_XZ = 0.5f;
    private static final float GECKOLIB_POST_SHIFT_Y = 0.51f;

    /**
     * 抵消 GeckoLib 那次"缩放后位移"所需的量（XZ 与 Y 各用各的常量，不能混用）。
     * 手持视角就是靠它把矩阵还原成原版状态，JSON 的 {@code display} 段才是按原版语义调的。
     */
    private static final float HELD_OFFSET_XZ = -GECKOLIB_POST_SHIFT_XZ;
    private static final float HELD_OFFSET_Y = -GECKOLIB_POST_SHIFT_Y;

    /**
     * 掉落物（{@code GROUND}）额外的 XZ 补偿，施加在 GeckoLib 之后、仍在缩放后的坐标系里。
     *
     * <p>设补偿量为 {@code c}，模型原点最终落在（X 与 Z 对称，只看 X）：
     * <pre>(-0.5 + RENDER_SCALE * (0.5 + c)) * ground.scale</pre>
     * 令括号内为 0（模型原点 = 实体原点 = 自转轴 = 阴影中心）：
     * <pre>c = 0.5 / RENDER_SCALE - 0.5 = 0.194444…</pre>
     *
     * <p><b>不补这一项时</b>净位移是 {@code -0.5 * ground.scale = -0.4 格}，
     * 而 {@code ItemEntityRenderer} 是绕着实体原点做 Y 轴自转的，
     * 于是法杖会以 0.4 格为半径绕着地面阴影画圆 —— 这就是"公转"的根因。
     */
    private static final float GROUND_OFFSET_XZ = VANILLA_ORIGIN_SHIFT / RENDER_SCALE - GECKOLIB_POST_SHIFT_XZ;

    /**
     * 掉落物的 Y 补偿，取值与 {@link #HELD_OFFSET_Y} 完全相同 —— <b>这不是巧合</b>。
     *
     * <p>Y 方向的偏移不会让模型绕自转轴公转，它只决定"离地多高"；
     * 而改动前的落地高度本身是对的（杖底恰好贴地）。所以 Y 必须原样保留，
     * 由 {@code soul_staff.json} 的 {@code ground.translation[1] = 14.29} 继续控制。
     *
     * <p>反例：把 Y 也当成"中心偏移"去补 {@code 0.1944}，再把 JSON 从 14.29 改成 10.29
     * （等于下移 0.25 格），净效果反而把法杖抬高约 0.15 格 —— 落地物会悬空。
     */
    private static final float GROUND_OFFSET_Y = HELD_OFFSET_Y;

    /** GUI 图标倾斜角 */
    private static final float GUI_TILT_Z = -36.0f;
    /** GUI 图标缩放 */
    private static final float GUI_SCALE = 0.86f;
    /** GUI 图标竖直居中补偿 */
    private static final float GUI_CENTER_Y = -0.4366f;

    public SoulStaffItemRenderer() {
        super(new SoulStaffGeoModel<>());
        this.withScale(RENDER_SCALE);
    }

    /**
     * 修正 GeckoLib 与原版 {@code ItemRenderer} 的原点位移。
     *
     * <p>掉落物的真实调用顺序是：
     * <pre>
     * ItemEntityRenderer: translate(0, bob + 0.25 * groundScaleY, 0) → mulPose(Y 轴自转)
     * ItemRenderer:       apply display(ground) → translate(-0.5, -0.5, -0.5)
     * GeoItemRenderer:    scale(RENDER_SCALE) → translate(0.5, 0.51, 0.5)
     * 本方法:              translate(GROUND_OFFSET_XZ, GROUND_OFFSET_Y, GROUND_OFFSET_XZ)
     * </pre>
     *
     * <p>自转发生在实体原点（也就是地面阴影的中心），所以只有让模型原点
     * 与实体原点重合，掉落物才会"原地自转"而不是"绕着影子公转"。
     */
    @Override
    public void preRender(PoseStack poseStack, T animatable, BakedGeoModel model,
                          MultiBufferSource bufferSource, VertexConsumer buffer, boolean isReRender,
                          float partialTick, int packedLight, int packedOverlay,
                          float red, float green, float blue, float alpha) {
        super.preRender(poseStack, animatable, model, bufferSource, buffer, isReRender,
                partialTick, packedLight, packedOverlay, red, green, blue, alpha);
        // GUI 走 renderInGui 自己的变换；重渲染时矩阵已就位，都不能再叠加位移
        if (isReRender || this.renderPerspective == ItemDisplayContext.GUI) {
            return;
        }
        if (this.renderPerspective == ItemDisplayContext.GROUND) {
            poseStack.translate(GROUND_OFFSET_XZ, GROUND_OFFSET_Y, GROUND_OFFSET_XZ);
        } else {
            poseStack.translate(HELD_OFFSET_XZ, HELD_OFFSET_Y, HELD_OFFSET_XZ);
        }
    }

    /**
     * 物品栏图标：绕 Z 轴倾斜让杖身斜放，并对齐到格子中心。
     *
     * <p>顺序上先平移回原点再旋转，旋转完再挪回去 —— 这样倾斜是绕模型中心发生的，
     * 否则会绕着世界原点转，图标直接飞出格子。
     */
    @Override
    protected void renderInGui(ItemDisplayContext displayContext, PoseStack poseStack,
                               MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        poseStack.pushPose();
        poseStack.translate(0.5f, 0.5f, 0.5f);
        poseStack.mulPose(Axis.ZP.rotationDegrees(GUI_TILT_Z));
        poseStack.scale(GUI_SCALE, GUI_SCALE, GUI_SCALE);
        poseStack.translate(-0.5f, GUI_CENTER_Y, -0.5f);
        super.renderInGui(displayContext, poseStack, bufferSource, packedLight, packedOverlay);
        poseStack.popPose();
    }
}
