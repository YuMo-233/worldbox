package com.yumo233.worldbox.sim;

/** 模拟日结从名册实际摘除一位居民时，交给生产死亡账本的记录。 */
public record SimResidentDeath(int residentId, int cityId, String raceKey, ResidentDuty duty,
                               long day, Cause cause) {
    public enum Cause {
        OLD_AGE("old_age"),
        STARVATION("starvation"),
        OVERCAPACITY("overcapacity"),
        BATTLE_LOSS("battle_loss"),
        // 模拟层环境危害（HazardService）与远距离击杀也摘名册，必须同样留下死亡记录。
        LAVA("lava"),
        FIRE("fire"),
        DROWNING("water"),
        FALL("cliff"),
        EXPLOSION("tnt"),
        ENDER_DRAGON("ender_dragon"),
        WITHER("wither"),
        // 非 raider 的 hostile 野兽（狼/野猪）远景咬死居民：不是战死，单独记死因。
        BEAST_ATTACK("beast_attack");

        private final String id;

        Cause(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }
    }
}
