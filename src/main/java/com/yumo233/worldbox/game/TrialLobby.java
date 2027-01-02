package com.yumo233.worldbox.game;

import com.yumo233.worldbox.sim.PolityPalette;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** 试玩开局大厅。房间事件、玩家操作和计时由同一个服务端线程按顺序调用。 */
public final class TrialLobby {
    public static final int MAX_PARTICIPANTS = 12;
    public static final int COUNTDOWN_MILLIS = 3_000;

    private static final int MAX_NAME_LENGTH = 64;
    private static final int MAX_START_ID_LENGTH = 128;
    // 试炼前八色按报名顺序分配，其余沿用通用色板。
    private static final List<Integer> FLAG_COLORS = List.of(
            0xFFE81B17, 0xFF0FF021, 0xFFF0C20F, 0xFF2740D8,
            0xFF720EB1, 0xFFFAB0F4, 0xFF9B650B, 0xFFFFFFF9,
            PolityPalette.COLORS[8], PolityPalette.COLORS[9], PolityPalette.COLORS[10], PolityPalette.COLORS[11],
            PolityPalette.COLORS[12], PolityPalette.COLORS[13], PolityPalette.COLORS[14], PolityPalette.COLORS[15]);

    public enum Role { UNDECIDED, PARTICIPANT, SPECTATOR }

    public enum Phase { ROLES, CAPITALS, COUNTDOWN, STARTING, STARTED }

    public record Start(String id, int x, int z) {
        public Start {
            if (id == null || id.isBlank() || id.length() > MAX_START_ID_LENGTH) {
                throw new IllegalArgumentException("起点 ID 必须包含 1～128 个 UTF-16 代码单元");
            }
        }
    }

    /** 旗色为 0 表示未选，起点和换位目标未选时为 null。 */
    public record Player(UUID id, String playerName, Role role, String nationName, String capitalName,
                         int flagColor, String startId, boolean ready, UUID swapTargetId) {}

    public record Snapshot(UUID hostId, Phase phase, List<Player> players, List<Start> starts,
                           List<Integer> flagColors, int countdownSeconds,
                           int requestedAiNeighbors, int aiNeighbors, int participantLimit) {
        public Snapshot {
            players = List.copyOf(players);
            starts = List.copyOf(starts);
            flagColors = List.copyOf(flagColors);
        }
    }

    public record Entrant(UUID id, String playerName, String nationName, String capitalName,
                          int flagColor, Start start) {}

    private final UUID hostId;
    private final RealmMapPreset preset;
    private final int requestedAiNeighbors;
    private final Map<UUID, Member> members = new LinkedHashMap<>();
    private final Map<String, Start> starts = new LinkedHashMap<>();
    private int participantLimit = MAX_PARTICIPANTS;
    private long countdownStartMillis;
    private int countdownSeconds;
    private boolean starting;
    private boolean started;

    public TrialLobby(UUID hostId) {
        this(hostId, null, 0);
    }

    public TrialLobby(UUID hostId, RealmMapPreset preset, int requestedAiNeighbors) {
        if (!RealmMapPreset.validAiNeighbors(requestedAiNeighbors) || (preset == null && requestedAiNeighbors != 0)) {
            throw new IllegalArgumentException("AI 邻国数量不合法");
        }
        this.hostId = Objects.requireNonNull(hostId, "hostId");
        this.preset = preset;
        this.requestedAiNeighbors = requestedAiNeighbors;
    }

    RealmMapPreset preset() { return preset; }

    public int aiNeighbors() {
        int humans = (int) members.values().stream().filter(Member::participating).count();
        return Math.min(requestedAiNeighbors, Math.max(0, participantLimit - humans));
    }

    void setParticipantLimit(int limit) {
        if (limit < 1 || limit > MAX_PARTICIPANTS) throw new IllegalArgumentException("参战席位数量不合法");
        participantLimit = limit;
    }

    /** 新人一律从未选身份开始。重复同步在线玩家只更新玩家名。 */
    public boolean upsertPlayer(UUID id, String playerName) {
        if (locked() || id == null || !validName(playerName)) {
            return false;
        }
        Member existing = members.get(id);
        if (existing == null) {
            members.put(id, new Member(id, playerName));
            stopCountdown();
            members.values().forEach(member -> member.swapTargetId = null);
            return true;
        }
        if (existing.playerName.equals(playerName)) {
            return false;
        }
        existing.playerName = playerName;
        return true;
    }

    public boolean removePlayer(UUID id) {
        if (locked()) {
            return false;
        }
        Member member = members.remove(id);
        if (member == null) {
            return false;
        }
        clearSwap(member);
        if (member.role == Role.PARTICIPANT) {
            stopCountdown();
        }
        return true;
    }

    /** 用外部合法点集替换可用起点。保留 ID 和坐标均未变的已确认选择。 */
    public boolean setStarts(Collection<Start> newStarts) {
        if (locked()) {
            return false;
        }
        List<Start> ordered = List.copyOf(newStarts);
        if (ordered.equals(List.copyOf(starts.values()))) {
            return false;
        }
        Map<String, Start> replacement = new LinkedHashMap<>();
        for (Start start : ordered) {
            if (replacement.putIfAbsent(start.id(), start) != null) {
                throw new IllegalArgumentException("重复起点 ID " + start.id());
            }
        }
        for (Member member : members.values()) {
            String startId = member.startId;
            if (startId != null && !Objects.equals(starts.get(startId), replacement.get(startId))) {
                member.startId = null;
                member.ready = false;
                clearSwap(member);
                stopCountdown();
            }
        }
        starts.clear();
        starts.putAll(replacement);
        return true;
    }

    public Snapshot snapshot() {
        return new Snapshot(hostId, phase(), members.values().stream().map(Member::toPlayer).toList(),
                List.copyOf(starts.values()), FLAG_COLORS, countdownSeconds,
                requestedAiNeighbors, aiNeighbors(), participantLimit);
    }

    public boolean chooseRole(UUID id, Role role) {
        Member member = members.get(id);
        if (locked() || member == null || role == null || role == Role.UNDECIDED || member.role == role) {
            return false;
        }
        if (role == Role.PARTICIPANT && members.values().stream().filter(Member::participating).count() >= participantLimit) {
            return false;
        }
        changeRole(member, role);
        return true;
    }

    public boolean moveToSpectator(UUID host, UUID target) {
        Member member = members.get(target);
        if (locked() || !hostId.equals(host) || member == null || member.role == Role.SPECTATOR || member.ready) {
            return false;
        }
        changeRole(member, Role.SPECTATOR);
        return true;
    }

    public boolean updateProfile(UUID id, String nationName, String capitalName, int flagColor) {
        Member member = members.get(id);
        if (locked() || member == null || !member.participating() || nationName == null || capitalName == null) {
            return false;
        }
        String nation = nationName.strip();
        String capital = capitalName.strip();
        if (!validName(nation) || !validName(capital) || !canUseColor(member, flagColor)) {
            return false;
        }
        if (nation.equals(member.nationName) && capital.equals(member.capitalName) && flagColor == member.flagColor) {
            return false;
        }
        member.nationName = nation;
        member.capitalName = capital;
        member.flagColor = flagColor;
        unready(member);
        return true;
    }

    public boolean chooseStart(UUID id, String startId) {
        Member member = members.get(id);
        if (locked() || member == null || !member.participating() || !rolesDecided() || !starts.containsKey(startId)
                || members.values().stream().anyMatch(other -> startId.equals(other.startId))) {
            return false;
        }
        member.startId = startId;
        clearSwap(member);
        unready(member);
        return true;
    }

    /** 记录换位意愿。两方对同一对当前起点都发出请求时才交换。 */
    public boolean requestSwap(UUID id, UUID targetId) {
        Member member = members.get(id);
        Member target = members.get(targetId);
        if (locked() || !rolesDecided() || member == null || target == null || member == target
                || member.startId == null || target.startId == null || targetId.equals(member.swapTargetId)) {
            return false;
        }
        if (id.equals(target.swapTargetId)) {
            String previous = member.startId;
            member.startId = target.startId;
            target.startId = previous;
            clearSwap(member);
            clearSwap(target);
            unready(member);
            unready(target);
        } else {
            member.swapTargetId = targetId;
        }
        return true;
    }

    public boolean setReady(UUID id, boolean ready) {
        Member member = members.get(id);
        if (locked() || member == null || !member.participating() || member.ready == ready) {
            return false;
        }
        if (ready) {
            if (!rolesDecided() || member.startId == null || member.flagColor == 0) {
                return false;
            }
            member.ready = true;
        } else {
            unready(member);
        }
        return true;
    }

    /** 使用单调毫秒时钟。倒数结束时交出一次名单，再等集成方报告落地结果。 */
    public Optional<List<Entrant>> tick(long nowMillis) {
        if (locked() || !rolesDecided() || !canStart()) {
            return Optional.empty();
        }
        if (countdownSeconds == 0) {
            countdownStartMillis = nowMillis;
            countdownSeconds = COUNTDOWN_MILLIS / 1_000;
            return Optional.empty();
        }
        long elapsed = nowMillis - countdownStartMillis;
        if (elapsed < COUNTDOWN_MILLIS) {
            countdownSeconds = (int) ((COUNTDOWN_MILLIS - elapsed + 999) / 1_000);
            return Optional.empty();
        }
        stopCountdown();
        starting = true;
        return Optional.of(members.values().stream().filter(Member::participating)
                .map(member -> new Entrant(member.id, member.playerName, member.nationName, member.capitalName,
                        member.flagColor, starts.get(member.startId)))
                .toList());
    }

    public boolean completeStart() {
        if (!starting) {
            return false;
        }
        starting = false;
        started = true;
        return true;
    }

    public boolean failStart() {
        if (!starting) {
            return false;
        }
        starting = false;
        for (Member member : members.values()) {
            member.ready = false;
            member.swapTargetId = null;
        }
        if (members.values().stream().noneMatch(Member::participating)) {
            // 旁观者没有准备按钮。落城失败后由房主重新确认身份再试。
            Member host = members.get(hostId);
            if (host != null) changeRole(host, Role.UNDECIDED);
        }
        return true;
    }

    private Phase phase() {
        if (started) {
            return Phase.STARTED;
        }
        if (starting) {
            return Phase.STARTING;
        }
        if (countdownSeconds > 0) {
            return Phase.COUNTDOWN;
        }
        return rolesDecided() ? Phase.CAPITALS : Phase.ROLES;
    }

    private boolean locked() {
        return starting || started;
    }

    private boolean rolesDecided() {
        return !members.isEmpty() && members.values().stream().noneMatch(member -> member.role == Role.UNDECIDED);
    }

    private boolean canStart() {
        boolean hasParticipant = false;
        for (Member member : members.values()) {
            if (member.participating()) {
                if (!member.ready) {
                    return false;
                }
                hasParticipant = true;
            }
        }
        return hasParticipant || aiNeighbors() > 0;
    }

    private static boolean validName(String name) {
        return name != null && !name.isBlank() && name.length() <= MAX_NAME_LENGTH;
    }

    public static List<Integer> flagColors() {
        return FLAG_COLORS;
    }

    public static boolean validFlagColor(int color) {
        return FLAG_COLORS.contains(color);
    }

    private boolean canUseColor(Member member, int color) {
        return validFlagColor(color)
                && members.values().stream().noneMatch(other -> other != member && other.flagColor == color);
    }

    private void changeRole(Member member, Role role) {
        member.role = role;
        member.flagColor = role == Role.PARTICIPANT
                ? FLAG_COLORS.stream().filter(color -> canUseColor(member, color)).findFirst().orElseThrow()
                : 0;
        member.startId = null;
        member.ready = false;
        clearSwap(member);
        stopCountdown();
    }

    private void clearSwap(Member member) {
        member.swapTargetId = null;
        for (Member other : members.values()) {
            if (member.id.equals(other.swapTargetId)) {
                other.swapTargetId = null;
            }
        }
    }

    private void unready(Member member) {
        if (member.ready) {
            member.ready = false;
            stopCountdown();
        }
    }

    private void stopCountdown() {
        countdownSeconds = 0;
    }

    private static final class Member {
        private final UUID id;
        private String playerName;
        private Role role = Role.UNDECIDED;
        private String nationName;
        private String capitalName;
        private int flagColor;
        private String startId;
        private boolean ready;
        private UUID swapTargetId;

        private Member(UUID id, String playerName) {
            this.id = id;
            this.playerName = playerName;
            this.nationName = playerName.length() < MAX_NAME_LENGTH ? playerName + "国" : playerName;
            this.capitalName = playerName.length() < MAX_NAME_LENGTH ? playerName + "城" : playerName;
        }

        private boolean participating() {
            return role == Role.PARTICIPANT;
        }

        private Player toPlayer() {
            return new Player(id, playerName, role, nationName, capitalName, flagColor, startId, ready, swapTargetId);
        }
    }
}
