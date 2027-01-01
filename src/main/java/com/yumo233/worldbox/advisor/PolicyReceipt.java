package com.yumo233.worldbox.advisor;

import java.util.regex.Pattern;

import com.yumo233.worldbox.sim.CityPolicy;

/** 单城即时改策后，服务端读回的城策和驻军。 */
record PolicyReceipt(int cityId, CityPolicy policy, int troops) {
    private static final Pattern MESSAGE = Pattern.compile(
            "已将城 #([1-9][0-9]*) 的城策改为([^，]+)，当前驻军 (0|[1-9][0-9]*) 人。");

    String message() {
        return "已将城 #" + cityId + " 的城策改为" + policy.displayName() + "，当前驻军 " + troops + " 人。";
    }

    static PolicyReceipt parse(String message) {
        if (message == null) return null;
        var match = MESSAGE.matcher(message);
        if (!match.matches()) return null;
        for (CityPolicy policy : CityPolicy.values()) {
            if (policy.displayName().equals(match.group(2))) {
                try {
                    return new PolicyReceipt(Integer.parseInt(match.group(1)), policy, Integer.parseInt(match.group(3)));
                } catch (NumberFormatException invalidNumber) {
                    return null;
                }
            }
        }
        return null;
    }
}
