package com.yumo233.worldbox.sim;

/** 王国的一条持久委托及最新回报。开拓出发后 x/z 是实际落点。 */
public record Mission(int id, int polityId, Type type, State state, int cityId, int x, int z,
                      int threshold, int armyId, long revision, String report) {
    public static final int MAX_PER_POLITY = 64;

    public enum Type { EXPANSION, POPULATION_REVIEW, AUTO_EXPANSION, GARRISON_FLOOR }

    public enum State {
        ACTIVE, PAUSED, NEEDS_REVIEW, EN_ROUTE, REDIRECTED, COMPLETED, FAILED, CANCELLED;

        public boolean terminal() {
            return this == COMPLETED || this == FAILED || this == CANCELLED;
        }
    }
}
