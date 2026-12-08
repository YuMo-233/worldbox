package com.yumo233.worldbox.client.photo;

/**
 * 拍照的「拍」这一步：先守视觉模型，再取 PNG（工单 item 121 §1.2）。
 *
 * <p>截图源做成可注入的 {@link Shooter}，单测用假实现验证两件事：</p>
 * <ul>
 *   <li>没有视觉投影文件（mmproj）时走 {@link #NO_VISION} 文案，而且<b>一次都不碰截图源</b>
 *       —— 不发空请求；</li>
 *   <li>截图源返回 {@code null}/空数组时走 {@link #EMPTY_SHOT}，不把空字节交给
 *       {@code YumoAi.sendPhoto}。</li>
 * </ul>
 */
public final class PhotoCapture {

    /** mmproj 缺失时的提示，跟 yumoai 自己的 guard 文案对齐。 */
    public static final String NO_VISION = "当前模型看不了图（没有视觉投影文件），先在设置里配上再拍";

    /** 截图为空时的提示。 */
    public static final String EMPTY_SHOT = "截图没拍到，再试一次。";

    /** 截图源：客户端传 {@code YumoAi::captureScreenshotPng}，单测传假实现。 */
    public interface Shooter {
        byte[] capture();
    }

    /**
     * 一次拍照的结果。
     *
     * @param png     成功时的 PNG 字节；失败为 {@code null}
     * @param problem 失败时给人看的一句话；成功为 {@code null}
     */
    public record Result(byte[] png, String problem) {
        public boolean ok() {
            return problem == null && png != null && png.length > 0;
        }
    }

    private final Shooter shooter;
    private int calls;

    public PhotoCapture(Shooter shooter) {
        this.shooter = shooter;
    }

    /** 截图源被调了几次（单测用：没视觉模型时必须还是 0）。 */
    public int calls() {
        return calls;
    }

    /**
     * 拍一张。
     *
     * @param visionAvailable 当前模型带不带视觉（调用方用 {@code YumoAiClient.photoGuardMessage() == null}）
     */
    public Result shoot(boolean visionAvailable) {
        if (!visionAvailable) {
            return new Result(null, NO_VISION);
        }
        calls++;
        byte[] png = shooter.capture();
        if (png == null || png.length == 0) {
            return new Result(null, EMPTY_SHOT);
        }
        return new Result(png, null);
    }
}
