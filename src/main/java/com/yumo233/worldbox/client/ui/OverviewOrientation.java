package com.yumo233.worldbox.client.ui;

/**
 * 俯瞰段的朝向存档（纯计算，不引用任何 {@code net.minecraft} 类，JUnit 直接测）。
 *
 * <p>工单 Item 114 §3：相机降到近景段就整体交还原版，进俯瞰段之前玩家是什么朝向，
 * 回近景段就还成什么朝向 —— 不然落地就是「低头看自己的脚」。这里只负责
 * <b>记一次</b>和<b>原样还回去</b>，钉 90° 的动作在
 * {@link SandboxCameraController#lockPlayerRotation}（那边才碰 {@code LocalPlayer}）。</p>
 *
 * <p><b>关键约束</b>：{@link #enter(float, float)} 只在第一次进入时存档，
 * 重复调用不会覆盖。俯瞰段每帧都会调它（{@code lockedYaw != null} 时直接返回），
 * 而任何写 {@code xRot = 90°} 的路径都可能抢先执行 —— 如果每次都覆盖存档，
 * 那个 90° 就会被存进去，回近景段时还成一个 90° 的俯仰角。旧实现里
 * {@code client/OverviewCameraLock.java} 就抢在前头这么干过（Item 114 §5 第 3 条）。</p>
 */
public final class OverviewOrientation {

    /** 进俯瞰段时玩家的朝向，回近景段时照原样还回去。 */
    public static final class Saved {
        private final float yaw;
        private final float pitch;

        private Saved(float yaw, float pitch) {
            this.yaw = yaw;
            this.pitch = pitch;
        }

        /** 进俯瞰段时的 yaw。 */
        public float yaw() {
            return yaw;
        }

        /** 进俯瞰段时的俯仰角（<b>不是</b> 俯瞰段钉死的 90°）。 */
        public float pitch() {
            return pitch;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Saved)) {
                return false;
            }
            Saved that = (Saved) other;
            return Float.compare(yaw, that.yaw) == 0 && Float.compare(pitch, that.pitch) == 0;
        }

        @Override
        public int hashCode() {
            return 31 * Float.hashCode(yaw) + Float.hashCode(pitch);
        }

        @Override
        public String toString() {
            return "Saved[yaw=" + yaw + ", pitch=" + pitch + "]";
        }
    }

    /** 俯瞰段锁住的 yaw；{@code null} = 现在没锁。 */
    private Float lockedYaw;
    /** 进俯瞰段之前记下的朝向。 */
    private Saved saved;

    /** 包内可见：单测需要一个干净的实例（{@link SandboxCameraController} 自己持有一个）。 */
    OverviewOrientation() {
    }

    /** 现在是不是锁在俯瞰段。 */
    public boolean isLocked() {
        return lockedYaw != null;
    }

    /** 俯瞰段锁住的 yaw；没锁返回 {@code null}。 */
    public Float lockedYaw() {
        return lockedYaw;
    }

    /** 进俯瞰段之前记下的朝向；没锁返回 {@code null}。 */
    public Saved saved() {
        return saved;
    }

    /**
     * 进俯瞰段：记下玩家当时的 yaw / pitch，返回要钉住的 yaw。
     *
     * <p>只在第一次进入时存档，之后每帧都调也只返回已锁的 yaw、不覆盖存档。</p>
     */
    public float enter(float yaw, float pitch) {
        if (lockedYaw == null) {
            lockedYaw = yaw;
            saved = new Saved(yaw, pitch);
        }
        return lockedYaw;
    }

    /**
     * 回近景段：交出存档并把状态清干净（之后 {@link #isLocked()} 为 {@code false}）。
     * 没锁过时返回 {@code null}，调用方据此判断要不要往玩家身上写角度。
     */
    public Saved exit() {
        if (lockedYaw == null) {
            return null;
        }
        lockedYaw = null;
        return saved;
    }

    /** 离开沙盘：不交还、直接丢掉存档（玩家已经不在沙盘里了）。 */
    public void clear() {
        lockedYaw = null;
        saved = null;
    }
}
