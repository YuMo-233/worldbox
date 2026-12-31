package com.yumo233.worldbox.sim;

/** 野外小队的命令和已经抵达现场才产生的回报。 */
public record FieldOrder(Mode mode, int targetX, int targetZ, int patrolX, int patrolZ, int range,
                         State state, long observedDay, SiteResources observation) {
    public static final int MAX_FINISHED = 64;

    public enum Mode {
        GARRISON("驻守"), PATROL("巡逻"), SCOUT("侦察");

        private final String label;

        Mode(String label) { this.label = label; }

        public String label() { return label; }
    }

    public enum State {
        OUTBOUND("正在前往"), GARRISONED("已经抵达并驻守"),
        PATROL_OUT("正在巡逻"), PATROL_BACK("正在巡逻"), SCOUTED("已完成现场侦察，等候回令"),
        RETURNING("正在撤回"), RETURNED("已经归队"), LOST("小队已覆灭");

        private final String label;

        State(String label) { this.label = label; }

        public boolean active() { return this != RETURNED && this != LOST; }
    }

    public FieldOrder withState(State next) {
        return new FieldOrder(mode, targetX, targetZ, patrolX, patrolZ, range, next, observedDay, observation);
    }

    public FieldOrder observed(long day, SiteResources resources) {
        return new FieldOrder(mode, targetX, targetZ, patrolX, patrolZ, range, state, day, resources);
    }

    public record Report(int armyId, int polityId, int homeCityId, int x, int z, int strength,
                         boolean marching, FieldOrder order) {
        public String message() {
            State state = order.state();
            String text = "小队 #" + armyId + "（" + order.mode().label() + "，目标 "
                    + order.targetX() + "," + order.targetZ() + "）" + state.label
                    + "，位置 " + x + "," + z + "，兵力 " + strength + " 人。";
            if (!marching && (state == State.OUTBOUND || state == State.RETURNING
                    || state == State.PATROL_OUT || state == State.PATROL_BACK)) {
                text = "小队 #" + armyId + "暂时无法继续行军，在 " + x + "," + z
                        + " 停留，现有 " + strength + " 人。";
            }
            if (order.observation() == null) {
                return text;
            }
            SiteResources site = order.observation();
            String water = site.waterDistance() < 0 ? "近处未见可用水源" : "距可用水源约 " + site.waterDistance() + " 格";
            return text + " 第 " + order.observedDay() + " 日，在 " + order.targetX() + "," + order.targetZ()
                    + " 现场查看：" + water + "，林地约 " + site.woodlandPercent()
                    + "%，地表岩矿地貌约 " + site.mineralPercent() + "%。";
        }
    }
}
