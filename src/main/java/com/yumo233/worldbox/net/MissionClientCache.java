package com.yumo233.worldbox.net;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;

import com.yumo233.worldbox.sim.Mission;

/** 已匹配当前连接的委托数据，快照和两类通知各自消费。 */
final class MissionClientCache {

    private static final int MAX_NOTICES = 256;
    private final Queue<MissionReceiptPayload> receipts = new ArrayDeque<>();
    private final Queue<Mission> reports = new ArrayDeque<>();
    private MissionViewPayload view;

    void receive(MissionViewPayload next) {
        if (MissionViewPayload.CLOSED.equals(next.scope())) {
            clear();
            return;
        }
        if (view != null && (!view.scope().equals(next.scope()) || !view.viewerId().equals(next.viewerId()))) {
            clear();
        }
        Map<Integer, Long> previous = new HashMap<>();
        if (view != null) {
            for (Mission mission : view.missions()) {
                previous.put(mission.id(), mission.revision());
            }
        }
        view = next;
        for (Mission mission : next.missions()) {
            if (next.reportIds().contains(mission.id())
                    && mission.revision() > previous.getOrDefault(mission.id(), -1L)) {
                offer(reports, mission);
            }
        }
    }

    void receive(MissionReceiptPayload receipt) {
        if (view != null && view.scope().equals(receipt.scope()) && view.viewerId().equals(receipt.viewerId())) {
            offer(receipts, receipt);
        }
    }

    void receiveGameState(UUID gameId, int round, boolean running) {
        if (view != null && (!running || !view.gameId().equals(gameId) || view.round() != round)) {
            clear();
        }
    }

    MissionViewPayload view() {
        return view;
    }

    MissionReceiptPayload pollReceipt() {
        return receipts.poll();
    }

    Mission pollReport() {
        return reports.poll();
    }

    void clear() {
        view = null;
        receipts.clear();
        reports.clear();
    }

    private static <T> void offer(Queue<T> queue, T value) {
        if (queue.size() == MAX_NOTICES) queue.remove();
        queue.add(value);
    }
}
