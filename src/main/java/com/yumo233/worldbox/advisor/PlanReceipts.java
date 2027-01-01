package com.yumo233.worldbox.advisor;

import java.util.StringJoiner;

/** 同一份计划的命令共享回执。受理只代表下令结果，不代表行军或建城完成。 */
final class PlanReceipts {
    enum Outcome { ACCEPTED, FAILED, UNKNOWN, WITHDRAWN }

    private final int total;
    private final StringJoiner details = new StringJoiner("\n");
    private int received, failed, unknown, withdrawn;

    PlanReceipts(int total) {
        if (total < 1) throw new IllegalArgumentException("计划没有可提交的命令");
        this.total = total;
    }

    void record(Outcome outcome, String message) {
        received++;
        if (outcome == Outcome.WITHDRAWN) withdrawn++;
        if (outcome == Outcome.FAILED || outcome == Outcome.WITHDRAWN) failed++;
        if (outcome == Outcome.UNKNOWN) unknown++;
        details.add(message);
    }

    boolean done() { return received == total; }

    TrialReceipts.State result() {
        if (!done()) return TrialReceipts.State.WAITING;
        if (unknown > 0) return TrialReceipts.State.UNKNOWN;
        if (withdrawn == total) return TrialReceipts.State.WITHDRAWN;
        if (failed == total) return TrialReceipts.State.FAILED;
        return failed > 0 ? TrialReceipts.State.PARTIAL : TrialReceipts.State.ACCEPTED;
    }

    String status() {
        if (!done()) return total == 1 ? "等待回执" : "等待回执 " + received + "/" + total;
        if (unknown > 0) return total == 1 ? "结果未知" : "有未确认的命令";
        if (withdrawn == total) return "已撤回";
        if (failed == total) return "未执行";
        return failed > 0 ? "部分未执行" : "命令已受理";
    }

    String summary(String label) {
        if (label.contains("「") && label.contains("」")) return label + " · " + status() + "。\n" + details;
        return "「" + label + "」" + status() + "\n" + details;
    }
}
