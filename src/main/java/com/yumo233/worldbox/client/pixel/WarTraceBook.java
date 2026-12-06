package com.yumo233.worldbox.client.pixel;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.SimEventKind;

/**
 * 本地战场痕迹表（item 104，从 {@link WarArtLayer} 抽出的纯逻辑）。
 *
 * <p>输入是「一帧快照的事件列表 + 当前时刻」，输出是仍存活的
 * {@link WarArtGeometry.Trace} 列表；不碰 GL、不碰 {@code Minecraft}，单测直接 new。</p>
 *
 * <p><b>水位线语义</b>（三条路径都要对）：</p>
 *
 * <ul>
 *   <li>进世界后的<b>第一条</b>快照只记水位线，不为历史战斗补痕迹 ——
 *       哪怕这条快照一条事件都没有。这条「收到过快照」的标记与事件是否为空无关：
 *       若空快照提前返回、标记没落下，下一场真实战斗就会被当成首帧只记成水位线，
 *       血迹与破城火焰永远画不出来（实机 5 张图血迹 0 px、火焰 0 px 就是这个）。</li>
 *   <li>之后的快照只收 {@code seq > lastSeq} 的 {@link SimEventKind#BATTLE}；
 *       同一份快照重复喂不会留下重复痕迹。</li>
 *   <li>快照重置（最大 seq 比水位线还小，回主菜单重进 / 换存档）：痕迹全部作废，
 *       按新时间线重新收。</li>
 * </ul>
 *
 * <p>痕迹按插入序即年龄序排列，超上限丢最旧的；生存期由调用方的墙钟
 * （{@link System#nanoTime()}）判定，10 秒后 {@link #prune(long)} 清掉。</p>
 */
public final class WarTraceBook {

    /** 战斗痕迹生存期（墙钟，10 秒）。 */
    public static final long TRACE_LIFETIME_NANOS = 10_000_000_000L;
    /** 同屏痕迹上限：超了丢最旧的，长局不会攒出上千个点。 */
    public static final int MAX_TRACES = 64;

    /** 本地战场痕迹（插入序 = 年龄序，只增不减直到过期 / 超上限）。 */
    private final List<WarArtGeometry.Trace> traces = new ArrayList<>();

    /** 已经见过的事件最大 seq：只对新事件留下痕迹。 */
    private long lastSeq = Long.MIN_VALUE;
    /** 是否收到过快照：第一条只做水位线，不为历史战斗补痕迹。 */
    private boolean seqInitialized;

    /**
     * 收一帧快照的事件。
     *
     * @param events   快照里的事件列表（服务端按 seq 升序）
     * @param nowNanos {@link System#nanoTime()} 的当前值，新痕迹以此出生
     */
    public void harvest(List<SimSnapshot.EventInfo> events, long nowNanos) {
        long maxSeq = Long.MIN_VALUE;
        for (SimSnapshot.EventInfo event : events) {
            if (event.seq() > maxSeq) {
                maxSeq = event.seq();
            }
        }
        if (!seqInitialized) {
            // 进世界第一条快照：只记水位线，不给历史战斗补一堆血迹。
            // 注意这一句必须在「空事件提前返回」之前：空快照也要落下「收到过快照」的标记，
            // 否则下一场真实战斗会被当成首帧只记成水位线，血迹与破城火焰永远画不出来。
            seqInitialized = true;
            lastSeq = maxSeq;
            return;
        }
        if (maxSeq == Long.MIN_VALUE) {
            // 空快照：没有新事件，水位线不动
            return;
        }
        if (maxSeq < lastSeq) {
            // 快照重置（回主菜单重进 / 换存档）：痕迹全部作废
            traces.clear();
            lastSeq = Long.MIN_VALUE;
        }
        for (SimSnapshot.EventInfo event : events) {
            if (event.seq() <= lastSeq || event.eventKind() != SimEventKind.BATTLE) {
                continue;
            }
            boolean captured = event.params().size() > 2 && "1".equals(event.params().get(2));
            traces.add(new WarArtGeometry.Trace(event.seq(), event.x(), event.z(), nowNanos, captured));
            lastSeq = event.seq();
        }
        trim();
    }

    /** 丢掉过期的，再按上限丢最旧的。 */
    public void prune(long nowNanos) {
        long oldest = nowNanos - TRACE_LIFETIME_NANOS;
        Iterator<WarArtGeometry.Trace> iterator = traces.iterator();
        while (iterator.hasNext()) {
            if (iterator.next().bornNanos() < oldest) {
                iterator.remove();
            }
        }
        trim();
    }

    /** 超上限丢最旧的（插入序即年龄序）。 */
    private void trim() {
        while (traces.size() > MAX_TRACES) {
            traces.remove(0);
        }
    }

    /** 当前仍存活的痕迹（只读副本；渲染每帧取一次）。 */
    public List<WarArtGeometry.Trace> traces() {
        return List.copyOf(traces);
    }

    /** 存活痕迹数（诊断 / 测试用）。 */
    public int size() {
        return traces.size();
    }

    /** 世界卸载 / 像素风关掉：痕迹与水位线全部作废，下次进世界重新来。 */
    public void clear() {
        traces.clear();
        seqInitialized = false;
        lastSeq = Long.MIN_VALUE;
    }
}
