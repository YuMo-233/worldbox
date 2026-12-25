package com.yumo233.worldbox.client.render;

/**
 * Item 548：客户端「不画生物」渲染开关（只给探针 / 画面门禁用，不暴露给玩家）。
 *
 * <p>画面门禁要拿「有生物」和「没生物」两张同机位图做差分，证明生物真画进画面里。
 * 旧法在服务端挪走 / 杀掉实体——但 sandbox 世界的生物是模拟层实体，
 * {@code /tp} / {@code kill} 都动不了它们（服务端每 tick 补生成，冻世界停 tick 不停模拟层），
 * 挪走手法在 off 帧没生效，on≈off，差分退化成噪声。</p>

 * <p>这里改成纯客户端开关：模拟状态一动不动，只是渲染生物 / 居民时跳过。
 * 开关默认关；只由 {@code /worldbox probe296 rendercreatures 0|1} 翻，场景脚本开拍前翻成 0、拍完翻回 1。
 * 玩家用不了这条命令（探针命令树不在玩家可达的菜单里）。</p>
 */
public final class CreatureRenderSuppression {

    /** 默认关：正常渲染所有生物 / 居民。 */
    private static volatile boolean hideCreatures = false;

    private CreatureRenderSuppression() {}

    /** 当前是否隐藏生物渲染（画面门禁的 off 帧用）。 */
    public static boolean hideCreatures() {
        return hideCreatures;
    }

    /** 只给探针用：翻开关。{@code true} = 渲染时跳过所有生物 / 居民实体。 */
    public static void setHideCreatures(boolean hide) {
        hideCreatures = hide;
    }
}
