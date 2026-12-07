package com.yumo233.worldbox.client.ui;

/**
 * 事件日志面板的 tick 闸门（item 144）。这里只放纯判定，不碰 Minecraft / AUI 类，
 * 普通 JUnit 直接能测（照 {@link AuiHudScale} 的路子）。
 *
 * <p><b>为什么要有这道闸门</b>：{@code /worldbox ui hud off} 之后，
 * {@link AuiHud#tick()} 会先把事件日志文档从 AUI 文档树里拆掉（它只认 hud 位），
 * 而事件日志自己的 {@code tick()} 只认 {@code snapshot.log()} 位。两个开关各看各的，
 * 于是 hud 关着、日志开关还开着时，每 tick 都会把文档重新建回来——建出来的是没有 CSS、
 * 没有底色的裸文档。</p>
 *
 * <p><b>实测（云端对照组，run 47877205922）</b>：hud 关着的 12~15 秒窗口里建了
 * 219~262 次（≈17 次/秒，整轮 1557 次），修复后同样窗口 0 次、整轮 7 次（每次 hud on 一次）。
 * 那 1557 次里 1550 次 {@code paints=0}（首次合成被跳过），所以裸文档没在像素上盖出来；
 * 这是时序掩盖，不是没病——机器一快、掉帧一少就会盖。</p>
 *
 * <p>判定口径（三条，对应三条单测）：</p>
 * <ul>
 *   <li>hud 关 + 未挂载 → 不 tick：拆掉之后一个 DOM 操作都不做，绝不重建；</li>
 *   <li>hud 开 + 未挂载 → 不 tick：这一 tick 只做「挂载」这件事，body / CSS 等挂上之后再写；</li>
 *   <li>hud 开 + 已挂载 → tick：正常刷新内容。</li>
 * </ul>
 *
 * <p>挂了没挂载不能靠「文档对象不等于 null」猜：AUI 可能因为资源重载把它踢掉，
 * 所以调用方每 tick 拿 {@code doc != null && doc.isActive()} 现算一次传进来。</p>
 */
public final class EventLogTickGate {

    private EventLogTickGate() {}

    /**
     * 这一 tick 该不该去动事件日志面板的 DOM。
     *
     * @param hudOn    AUI HUD 总开关还开着没（{@code snapshot != null && snapshot.hud()}）
     * @param attached 面板文档此刻是不是已经挂在 AUI 文档树里
     * @return 两个都成立才返回 {@code true}
     */
    public static boolean shouldTick(boolean hudOn, boolean attached) {
        return hudOn && attached;
    }
}
