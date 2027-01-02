package com.yumo233.worldbox.sim;

/**
 * 模拟存档的存取端口（ADR 0027 第 2 节）。
 *
 * <p>模拟核心需要读写盘上的模拟状态，原先直接用 {@code sandbox.SimSavedData} 的
 * {@code state()} / {@code hasState()} / {@code setState(...)} / {@code clear()}，并且要认得
 * {@code SimStateRecord}。按 ADR，sim 只认「一份字节」，不认存档的数据结构；
 * 编解码由 sandbox 侧在阶段 2 自己调，sim 不再 import 这两个外部类。</p>
 */
public interface SimStore {

    /** 读一份存档字节；没有存档返回 {@code null}。 */
    byte[] load();

    /** 写一份存档字节；{@code null} 等价于 {@link #clear()}。 */
    void save(byte[] data);

    /** 是否已有存档。 */
    boolean hasState();

    /** 存档存在，但主档与可用副本都无法读出模拟状态。 */
    default boolean hasUnreadableState() {
        return false;
    }

    /** 清空存档。 */
    void clear();
}
