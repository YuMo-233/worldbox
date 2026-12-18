package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.List;
import com.yumo233.worldbox.sim.SimEvent;

/**
 * 事件环形缓冲（item 97）：只留最近 {@link #MAX_EVENTS} 条，满了丢最旧的。
 *
 * <p>不是线程安全的 —— 它只在服务端主线程被写（{@link SandboxSim#tick()} 与指令），
 * 读也只读 {@link SandboxSim#snapshot()} 拷出来的副本。</p>
 *
 * <p>{@link #addedCount()} 是从开局到现在加进来过的条数（只增不减，{@link #clear()} 也清不掉，
 * 它给网络同步算「这条事件是第几条」用，客户端拿它判断哪几条是新的）。</p>
 */
public final class EventLog {

    /** 最多留多少条。 */
    public static final int MAX_EVENTS = 200;

    private final SimEvent[] buffer = new SimEvent[MAX_EVENTS];

    /** 最旧一条在 {@link #buffer} 里的下标。 */
    private int start = 0;

    /** 现在有多少条（≤ {@link #MAX_EVENTS}）。 */
    private int size = 0;

    /** 历史上一共加过多少条（单调递增）。 */
    private long added = 0L;

    /** 加一条；满了就覆盖最旧的那条。 */
    public void add(SimEvent event) {
        if (event == null) {
            return;
        }
        if (size < MAX_EVENTS) {
            buffer[(start + size) % MAX_EVENTS] = event;
            size++;
        } else {
            buffer[start] = event;
            start = (start + 1) % MAX_EVENTS;
        }
        added++;
    }

    /** 现在收着几条。 */
    public int size() {
        return size;
    }

    /** 历史总条数（含已被挤掉的）。 */
    public long addedCount() {
        return added;
    }

    /**
     * 最近 {@code n} 条，<b>按时间正序</b>（最早的在最前）。{@code n <= 0} 返回空表；
     * {@code n} 大于现有条数就全给。
     */
    public List<SimEvent> recent(int n) {
        if (n <= 0 || size == 0) {
            return List.of();
        }
        int take = Math.min(n, size);
        List<SimEvent> out = new ArrayList<>(take);
        for (int i = size - take; i < size; i++) {
            out.add(buffer[(start + i) % MAX_EVENTS]);
        }
        return out;
    }

    /** 全部（最多 {@link #MAX_EVENTS} 条），正序。 */
    public List<SimEvent> all() {
        return recent(MAX_EVENTS);
    }

    /** 清掉当前这几条（历史计数照样只增不减）。 */
    public void clear() {
        for (int i = 0; i < MAX_EVENTS; i++) {
            buffer[i] = null;
        }
        start = 0;
        size = 0;
    }
}
