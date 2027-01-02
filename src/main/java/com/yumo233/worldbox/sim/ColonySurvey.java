package com.yumo233.worldbox.sim;

import java.util.List;
import java.util.Locale;

/** 服务端即时勘察结果。路径从母城出发，包含实际落点。 */
public record ColonySurvey(List<Candidate> candidates, String reason) {
    public static final int CANDIDATE_LIMIT = 3;

    public ColonySurvey {
        candidates = List.copyOf(candidates);
    }

    public static ColonySurvey refused(String reason) {
        return new ColonySurvey(List.of(), reason);
    }

    public enum Preference {
        ANY, EAST, WOODLAND;

        public static Preference parse(String value) {
            return value == null || value.isBlank() ? ANY : valueOf(value.strip().toUpperCase(Locale.ROOT));
        }
    }

    public record Point(int x, int z) {}

    public record Candidate(int cityId, String cityName, Point landing, List<Point> route, int woodlandPercent,
                            int migrants, int food, int escort, int garrisonLeft, int steps) {
        public Candidate {
            route = List.copyOf(route);
        }

        /** 开拓定额之外的随行粮用于海上来回两程。 */
        public boolean bySea() {
            return food > (long) migrants * SimRules.START_FOOD_DAYS;
        }
    }
}
