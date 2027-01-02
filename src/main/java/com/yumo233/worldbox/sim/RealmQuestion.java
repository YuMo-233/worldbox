package com.yumo233.worldbox.sim;

import java.util.Objects;
import java.util.UUID;

/** 一项等待玩家表态的王国行动。编号只在本次模拟对局内有效。 */
public record RealmQuestion(UUID gameId, long id, int ownerPolityId, int fromPolityId,
                            int targetPolityId, Kind kind, int targetCityId, String targetName,
                            String reason, long createdDay, long expiresDay) {

    public static final UUID NO_GAME = new UUID(0, 0);
    public static final int MAX_PER_POLITY = 8;
    public static final int MAX_NAME = 64;
    public static final int MAX_TEXT = 256;

    public enum Kind { DECLARE_WAR, BETRAYAL }

    public enum Status { APPROVED, REJECTED, EXPIRED, CHANGED, STALE }

    public RealmQuestion {
        Objects.requireNonNull(kind);
        if (gameId == null || NO_GAME.equals(gameId) || id <= 0 || ownerPolityId <= 0
                || fromPolityId <= 0 || targetPolityId <= 0 || fromPolityId == targetPolityId
                || targetCityId < 0 || createdDay < 0 || expiresDay <= createdDay) {
            throw new IllegalArgumentException("无效的王国请示");
        }
        targetName = clip(targetName, MAX_NAME);
        reason = clip(reason, MAX_TEXT);
    }

    /** 外交侧重新核对并实际执行后返回的结果。 */
    public record Outcome(Status status, String message) {
        public Outcome {
            if (status != Status.APPROVED && status != Status.CHANGED) {
                throw new IllegalArgumentException("无效的请示复核结果");
            }
            message = clip(message, MAX_TEXT);
        }

        public static Outcome approved(String message) {
            return new Outcome(Status.APPROVED, message);
        }

        public static Outcome changed(String message) {
            return new Outcome(Status.CHANGED, message);
        }
    }

    public record Receipt(long questionId, Status status, String message) {
        public Receipt {
            if (questionId <= 0) throw new IllegalArgumentException("无效的请示编号");
            Objects.requireNonNull(status);
            message = clip(message, MAX_TEXT);
        }
    }

    private static String clip(String text, int limit) {
        if (text == null) return "";
        if (text.length() <= limit) return text;
        int end = Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit;
        return text.substring(0, end);
    }
}
