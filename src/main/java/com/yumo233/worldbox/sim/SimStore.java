package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.net.SimStateRecord;

/**
 * 模拟存档的存取端口（ADR 0027 第 2 节）。
 *
 * <p>模拟核心需要读写盘上的模拟状态，现在直接调用 {@code sandbox.SimSavedData.get(server)} 的
 * {@code state()} / {@code hasState()} / {@code setState(...)} / {@code clear()}。按 ADR，
 * sim 不再直接 import {@code SimSavedData}，改为定义本端口，由 sandbox 实现。</p>
 */
public interface SimStore {

    /** 当前存档内容；没有存档返回 {@code null}。 */
    SimStateRecord state();

    /** 是否已有存档。 */
    boolean hasState();

    /** 写入一份存档；{@code null} 等价于清空。 */
    void setState(SimStateRecord state);

    /** 清空存档。 */
    void clear();
}
