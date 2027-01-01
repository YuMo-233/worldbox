package com.yumo233.worldbox.advisor;

import java.lang.ref.WeakReference;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.TreeSitesInbox;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.yumoai.PhotoAim;
import com.yumo233.yumoai.PhotoAttachment;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;

/** 在客户端提交指令时，将玩家实际指明的地点固定为世界格。 */
public final class CivicTarget {
    private static final long SELECTION_LIFETIME = TimeUnit.MINUTES.toNanos(2);
    private static final Pattern POINT = Pattern.compile("点击|点过|点选|我点的|我点了|我点中|所点|刚点|选中的点");
    private static final Pattern HERE = Pattern.compile(
            "这里|这儿|这边|那里|那儿|那边|此处|该处|这块|那块|这片|那片|这个地方|那个地方|这个位置|那个位置"
                    + "|这个点|那个点|这一格|那一格|这格|那格|这个区域|那个区域"
                    + "|就在[这那](?=$|[\\s\\p{P}建造盖修搭开挖采种砍伐收放设])");
    private static final Pattern OTHER_PLACE = Pattern.compile("(?:别的|其他|另外的)(?:地方|地点|位置|区域)|另一个地方|别处");
    private static final Pattern UNSUPPORTED_PLACE = Pattern.compile("坐标|标点|指定地点|指定位置|指定区域|那座城|这座城|(?:去|在|往|到).{0,6}(?:[东西南北](?:边|面|侧|部)|城外|河边|山脚)");
    private static final List<Shot> SHOTS = new ArrayList<>();
    private static Selection point;

    private CivicTarget() {}

    public static CivicArea capture(String words, List<PhotoAttachment> photos) {
        return capture(words, photos, CivicTarget::currentBoard, point, System.nanoTime());
    }

    static CivicArea capture(String words, List<PhotoAttachment> photos, Supplier<Board> currentBoard,
                             Selection selection, long now) {
        String text = Normalizer.normalize(words == null ? "" : words, Normalizer.Form.NFKC);
        if (removedSelection(text)) {
            throw new IllegalArgumentException("圈地功能已取消，请在地图上点选地面，或拍下目标格。");
        }
        text = PlayerGoals.CITY_REFERENCE.matcher(text).replaceAll("");
        String source = requestedSource(text);
        boolean hasPhotos = photos != null && !photos.isEmpty();
        boolean here = HERE.matcher(text).find();
        if (!hasPhotos && !"PHOTO".equals(source) && OTHER_PLACE.matcher(text).find()
                && !CivicOrders.explicitPoint(text).find()) {
            if (source == null && !here) return null;
            throw conflictingTargets();
        }
        if (source == null && !hasPhotos && !here) {
            if (UNSUPPORTED_PLACE.matcher(text).find()) {
                throw new IllegalArgumentException("地点还不明确，请在地图上点选地面，或拍下目标格。");
            }
            return null;
        }
        if ("PHOTO".equals(source) && !hasPhotos) {
            throw new IllegalArgumentException("请把要取地点的照片附在这条消息里。");
        }
        Board board = currentBoard.get();
        if (board == null) throw new IllegalArgumentException("当前沙盘还没准备好，请稍后重新指定地点。");
        if (hasPhotos) {
            if (source != null && !source.equals("PHOTO")) throw conflictingTargets();
            return photoArea(photos, board);
        }
        if ("POINT".equals(source)) {
            CivicArea coordinate = coordinates(text, board.size());
            if (coordinate != null) return coordinate;
        }
        CivicArea selected = selectedPoint(board, selection, now);
        if (selected != null) return selected;
        throw new IllegalArgumentException("没有可用的地块，请在地图上点选地面，或拍下目标格。");
    }

    /** 返回当前沙盘最近点选的地面格，供客户端手动面板直接使用。 */
    public static CivicArea selectedPoint() {
        return selectedPoint(currentBoard(), point, System.nanoTime());
    }

    private static CivicArea selectedPoint(Board board, Selection selection, long now) {
        if (selection == null || !selection.board().equals(board)) return null;
        return now - selection.selectedAt() < SELECTION_LIFETIME ? selection.area() : null;
    }

    public static boolean removedSelection(String words) {
        return words != null && CivicOrders.removedSelection(words);
    }

    private static String requestedSource(String text) {
        boolean coordinates = CivicOrders.explicitPoint(text).find();
        boolean point = POINT.matcher(text).find();
        boolean photo = CivicOrders.mentionsPhoto(text);
        if ((coordinates ? 1 : 0) + (point ? 1 : 0) + (photo ? 1 : 0) > 1) {
            throw conflictingTargets();
        }
        if (photo) return "PHOTO";
        return point || coordinates ? "POINT" : null;
    }

    private static CivicArea coordinates(String text, int size) {
        var match = CivicOrders.explicitPoint(text);
        if (!match.find()) return null;
        int x;
        int z;
        try {
            x = CivicOrders.pointCoordinate(match, 0);
            z = CivicOrders.pointCoordinate(match, 1);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("坐标超出了沙盘范围，请重新标点。");
        }
        if (match.find()) throw conflictingTargets();
        if (!inside(x, z, size)) throw new IllegalArgumentException("坐标超出了沙盘范围，请重新标点。");
        return new CivicArea("POINT", x, z, x, z);
    }

    private static CivicArea photoArea(List<PhotoAttachment> photos, Board board) {
        PhotoAim target = null;
        SHOTS.removeIf(shot -> shot.aim().get() == null);
        for (PhotoAttachment photo : photos) {
            PhotoAim aim = photo.aim();
            if (aim == null || !aim.hasPoint()) {
                throw new IllegalArgumentException("有照片没对准地图地面，请重新拍摄目标格。");
            }
            boolean sameBoard = SHOTS.stream().anyMatch(shot -> shot.aim().get() == aim && shot.board().equals(board));
            if (!sameBoard) throw new IllegalArgumentException("有照片的取景格无法在当前沙盘确认，请重新对准地面拍摄。");
            if (target != null && (target.x() != aim.x() || target.z() != aim.z())) throw conflictingTargets();
            target = aim;
        }
        return new CivicArea("PHOTO", target.x(), target.z(), target.x(), target.z());
    }

    public static void recordPhoto(PhotoAim aim) {
        Board board = currentBoard();
        if (board == null || !aim.hasPoint() || !inside(aim.x(), aim.z(), board.size())) return;
        SHOTS.removeIf(shot -> shot.aim().get() == null || !shot.board().equals(board));
        // 每次快门都有自己的取景对象。同坐标的旧照片不能借用新照片的盘面。
        SHOTS.add(new Shot(new WeakReference<>(aim), board));
    }

    public static void recordPoint(int x, int z) {
        Board board = currentBoard();
        point = board != null && inside(x, z, board.size())
                ? new Selection(board, new CivicArea("POINT", x, z, x, z), System.nanoTime()) : null;
    }

    public static void clearPoint() {
        point = null;
    }

    public static void clearWorld() {
        clearPoint();
        SHOTS.clear();
    }

    private static Board currentBoard() {
        Minecraft minecraft = Minecraft.getInstance();
        long id = TreeSitesInbox.boardId();
        var snapshot = SimClientState.snapshot();
        if (minecraft == null || !SandboxDimension.isSandbox(minecraft.level) || snapshot == null
                || id == 0 || FarTerrainClient.boardId() != id) return null;
        return new Board(minecraft.level, id, snapshot.size());
    }

    private static boolean inside(int x, int z, int size) {
        return x >= 0 && z >= 0 && x < size && z < size;
    }

    private static IllegalArgumentException conflictingTargets() {
        return new IllegalArgumentException("这条消息指向多个地点，请只指定一个点或附上一张目标照片。");
    }

    record Board(ClientLevel level, long id, int size) {}
    record Selection(Board board, CivicArea area, long selectedAt) {}
    private record Shot(WeakReference<PhotoAim> aim, Board board) {}
}
