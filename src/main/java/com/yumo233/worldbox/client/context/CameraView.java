package com.yumo233.worldbox.client.context;

/**
 * 沙盘当前处于哪个视觉段（原 {@code client/photo} 包里的视角枚举，item 191 拍照能力下线后
 * 只留「世界信息源」要用这一个标签）。
 *
 * <p>沙盘有两个视觉段：俯瞰段是 90° 正俯的正交画面（{@link #ORTHO}），近景段是真方块 3D
 * （{@link #NEAR}）；俯瞰段渐变中仍按 {@link #SANDBOX} 算，300ms 内取点误差可以接受。</p>
 *
 * <p>纯枚举，不引用 {@code net.minecraft}，方便单测。</p>
 */
public enum CameraView {

    /** 沙盘俯瞰段（正交渐变中，或正交被排障开关关掉）。 */
    SANDBOX("沙盘视角"),

    /** 沙盘俯瞰段的正交 90° 正俯。 */
    ORTHO("正交视角"),

    /** 近景段，真实方块 3D。 */
    NEAR("3D 视角");

    private final String label;

    CameraView(String label) {
        this.label = label;
    }

    /** 给人看的名字，直接进世界信息源给模型的那几行。 */
    public String label() {
        return label;
    }

    /**
     * 按当前视角段挑一个。
     *
     * @param overview     是否俯瞰段（{@code ViewState.Phase.OVERVIEW}）
     * @param transitioning 是否正在渐变（过渡中不按正交算）
     * @param orthoLocked   正交是否真的生效（{@code orthoWeight >= 1} 且没被排障开关关掉）
     */
    public static CameraView of(boolean overview, boolean transitioning, boolean orthoLocked) {
        if (!overview) {
            return NEAR;
        }
        return orthoLocked && !transitioning ? ORTHO : SANDBOX;
    }
}
