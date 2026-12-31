package com.yumo233.worldbox.client.ui;

import java.util.List;
import java.util.function.Consumer;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.chat.WorldInfoSource;
import com.yumo233.worldbox.net.ColonySurveyNetwork.Request;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.ColonySurvey.Candidate;
import com.yumo233.worldbox.sim.ColonySurvey.Point;
import com.yumo233.worldbox.sim.ColonySurvey.Preference;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.neoforged.neoforge.network.PacketDistributor;

/** 军师与地图共用的客户端入口。由客户端主线程调用。 */
public final class CouncilMap {
    private static final long QUERY_TIMEOUT = 8_000_000_000L;
    private static final long RESULT_LIFETIME = 15_000_000_000L;

    private static ClientLevel level;
    private static long boardId;
    private static long nextRequest;
    private static Survey candidateSurvey;
    private static Survey pointSurvey;
    private static List<Candidate> markers = List.of();
    private static List<Point> route = List.of();
    private static Point focus;

    private CouncilMap() {}

    public static boolean focus(int x, int z) {
        Minecraft minecraft = Minecraft.getInstance();
        updateWorld(minecraft);
        if (level == null || minecraft.player == null || !onBoard(SimClientState.snapshot(), x, z)) return false;
        SandboxInputHandler.focusPoint(minecraft, x, z);
        focus = new Point(x, z);
        return true;
    }

    public static boolean focusCity(int cityId) {
        SimSnapshot snapshot = SimClientState.snapshot();
        var city = snapshot == null ? null : snapshot.city(cityId);
        return city != null && focus(city.x(), city.z());
    }

    public static boolean requestCandidates(int cityId) {
        return requestCandidates(cityId, "ANY");
    }

    public static boolean requestCandidates(int cityId, String preference) {
        return requestCandidates(cityId, preference, null);
    }

    public static boolean requestCandidates(int cityId, String preference, Consumer<ColonySurvey> handler) {
        return request(false, cityId, 0, 0, Preference.parse(preference), handler);
    }

    public static boolean requestSite(int x, int z) {
        return requestSite(x, z, null);
    }

    public static boolean requestSite(int x, int z, Consumer<ColonySurvey> handler) {
        return request(true, 0, x, z, Preference.ANY, handler);
    }

    private static boolean request(boolean point, int cityId, int x, int z, Preference preference,
                                   Consumer<ColonySurvey> handler) {
        Minecraft minecraft = Minecraft.getInstance();
        updateWorld(minecraft);
        var listener = minecraft.getConnection();
        if (level == null || listener == null || !listener.getConnection().isConnected()
                || !listener.hasChannel(Request.TYPE)) return false;
        if (point ? !onBoard(SimClientState.snapshot(), x, z) : cityId <= 0) return false;
        Survey previous = matching(point, cityId, x, z, preference);
        if (handler == null && previous != null && previous.result() == null) return true;
        var request = new Request(++nextRequest, point, cityId, x, z, preference);
        var pending = new Survey(request, null, handler, System.nanoTime() + QUERY_TIMEOUT, 0);
        if (point) {
            pointSurvey = pending;
            route = List.of();
        } else {
            candidateSurvey = pending;
            markers = List.of();
            route = List.of();
        }
        PacketDistributor.sendToServer(request);
        return true;
    }

    public static ColonySurvey candidates(int cityId, String preference) {
        Survey survey = matching(false, cityId, 0, 0, Preference.parse(preference));
        return survey == null ? null : survey.result();
    }

    public static ColonySurvey sitePreview(int x, int z) {
        Survey survey = matching(true, 0, x, z, Preference.ANY);
        return survey == null ? null : survey.result();
    }

    public static boolean awaitingCandidates(int cityId, String preference) {
        Survey survey = matching(false, cityId, 0, 0, Preference.parse(preference));
        return survey != null && survey.result() == null;
    }

    public static boolean awaitingSite(int x, int z) {
        Survey survey = matching(true, 0, x, z, Preference.ANY);
        return survey != null && survey.result() == null;
    }

    private static Survey matching(boolean point, int cityId, int x, int z, Preference preference) {
        updateWorld(Minecraft.getInstance());
        Survey survey = point ? pointSurvey : candidateSurvey;
        if (survey == null || survey.expired()) return null;
        Request request = survey.request();
        return request.cityId() == cityId && request.x() == x && request.z() == z
                && request.preference() == preference ? survey : null;
    }

    /** 仅供网络回执调用，过期或已被下一次请求替换的回执直接略过。 */
    public static void acceptSurvey(long id, ColonySurvey result) {
        updateWorld(Minecraft.getInstance());
        Survey pending = pointSurvey != null && pointSurvey.request().id() == id ? pointSurvey : candidateSurvey;
        SimSnapshot snapshot = SimClientState.snapshot();
        if (level == null || snapshot == null || pending == null || pending.request().id() != id
                || pending.result() != null || pending.expired()) return;
        var done = new Survey(pending.request(), result, null, System.nanoTime() + RESULT_LIFETIME, snapshot.day());
        if (pending.request().point()) {
            pointSurvey = done;
            if (!result.candidates().isEmpty()) showRoute(result.candidates().getFirst().route());
        } else {
            candidateSurvey = done;
            showCandidates(result.candidates());
        }
        if (pending.handler() != null) pending.handler().accept(result);
    }

    public static void showCandidates(List<Candidate> candidates) {
        updateWorld(Minecraft.getInstance());
        markers = level == null ? List.of() : List.copyOf(candidates);
        route = List.of();
    }

    public static void showRoute(List<Point> points) {
        updateWorld(Minecraft.getInstance());
        route = level == null ? List.of() : List.copyOf(points);
    }

    public static int[] selectedArea() {
        updateWorld(Minecraft.getInstance());
        return level == null ? null : WorldInfoSource.area();
    }

    /** 读取地图和鼠标点选使用的地界。0 为无主，-1 表示读数缺失或坐标出界。 */
    public static int siteOwner(SimSnapshot snapshot, int x, int z) {
        var map = FarTerrainClient.heightmap();
        var height = TerritoryGround.height();
        if (!onBoard(snapshot, x, z) || map == null || map.size() != snapshot.size()
                || height.surfaceY(x, z) < 0) return -1;
        var city = TerritoryClaim.cityAt(snapshot.cities(), height, map.seaLevel(), x, z);
        return city == null ? 0 : city.polityId();
    }

    /** 退出地图协作，取消待回包的预演以及当前圈地。 */
    public static void clear() {
        candidateSurvey = null;
        pointSurvey = null;
        markers = List.of();
        route = List.of();
        focus = null;
        SimClientState.markSite(null);
        AreaSelectOverlay.clearSilently();
        WorldInfoSource.clearArea();
    }

    static void updateWorld(Minecraft minecraft) {
        ClientLevel current = SandboxDimension.isSandbox(minecraft.level) ? minecraft.level : null;
        long currentBoard = current == null ? 0 : FarTerrainClient.boardId();
        if (level != null && (level != current || boardId != 0 && currentBoard != boardId)) clear();
        level = current;
        boardId = currentBoard;
    }

    static List<Candidate> markers() { return markers; }
    static List<Point> route() { return route; }
    static Point focusPoint() { return focus; }
    static boolean visible() {
        return focus != null || !markers.isEmpty() || !route.isEmpty() || WorldInfoSource.area() != null;
    }

    private static boolean onBoard(SimSnapshot snapshot, int x, int z) {
        return snapshot != null && x >= 0 && z >= 0 && x < snapshot.size() && z < snapshot.size();
    }

    private record Survey(Request request, ColonySurvey result, Consumer<ColonySurvey> handler,
                          long expires, long day) {
        boolean expired() {
            SimSnapshot snapshot = SimClientState.snapshot();
            return System.nanoTime() - expires >= 0 || result != null && (snapshot == null || snapshot.day() != day);
        }
    }
}
