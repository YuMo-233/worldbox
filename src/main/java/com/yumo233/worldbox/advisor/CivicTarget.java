package com.yumo233.worldbox.advisor;

import java.lang.ref.WeakReference;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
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
    private static final Pattern COORDINATES = Pattern.compile("\\(\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*\\)");
    private static final Pattern POINT = Pattern.compile("点击|点过|点选|我点的|我点了|我点中|所点|刚点|选中的点");
    private static final Pattern BOX = Pattern.compile("圈地|圈选|圈起来|圈出来|圈的|圈了|框选|框起来|框出来|框的|框了|选区");
    private static final Pattern PHOTO = Pattern.compile("照片|图里|图中|这张图|取景|拍到|拍的");
    private static final Pattern HERE = Pattern.compile("这里|这儿|这边|那里|那儿|那边|此处|该处|这块|那块|这片|那片|这个地方|那个地方|这个位置|那个位置|这个点|那个点|这个区域|那个区域");
    private static final Pattern UNSUPPORTED_PLACE = Pattern.compile("坐标|标点|指定地点|指定位置|指定区域|那座城|这座城|(?:去|在|往|到).{0,6}(?:[东西南北](?:边|面|侧|部)|城外|河边|山脚)");
    private static final List<Shot> SHOTS = new ArrayList<>();
    private static Selection point;
    private static Selection box;

    private CivicTarget() {}

    public static CivicArea capture(String words, List<PhotoAttachment> photos) {
        String text = Normalizer.normalize(words == null ? "" : words, Normalizer.Form.NFKC);
        String source = requestedSource(text);
        boolean hasPhotos = photos != null && !photos.isEmpty();
        boolean here = HERE.matcher(text).find();
        if (source == null && !hasPhotos && !here) {
            if (UNSUPPORTED_PLACE.matcher(text).find()) {
                throw new IllegalArgumentException("地点还不明确，请点地面、圈地，或写出坐标（x，z）。");
            }
            return null;
        }
        Board board = currentBoard();
        if (board == null) throw new IllegalArgumentException("当前沙盘还没准备好，请稍后重新指定地点。");
        if (hasPhotos) {
            if (source != null && !source.equals("PHOTO")) throw conflictingTargets();
            return photoArea(photos, board);
        }
        if ("PHOTO".equals(source)) throw new IllegalArgumentException("请把要取地点的照片附在这条消息里。");
        if ("BOX".equals(source)) {
            return requiredSelection(box, board, "圈选已失效或缺失，请重新圈地。");
        }
        if ("POINT".equals(source)) {
            CivicArea coordinate = coordinates(text, board.size());
            return coordinate == null ? requiredSelection(point, board, "没有可用的点选，请重新点击地图地面。") : coordinate;
        }
        boolean hasPoint = valid(point, board);
        boolean hasBox = valid(box, board);
        if (hasPoint && hasBox) {
            long difference = point.selectedAt() - box.selectedAt();
            if (difference == 0) throw conflictingTargets();
            return difference > 0 ? point.area() : box.area();
        }
        if (hasPoint) return point.area();
        return requiredSelection(box, board, "这个地方尚未确定，请重新点击地图地面或圈地。");
    }

    private static String requestedSource(String text) {
        boolean coordinates = COORDINATES.matcher(text).find();
        boolean point = POINT.matcher(text).find();
        boolean box = BOX.matcher(text).find();
        boolean photo = PHOTO.matcher(text).find();
        if ((coordinates ? 1 : 0) + (point ? 1 : 0) + (box ? 1 : 0) + (photo ? 1 : 0) > 1) {
            throw conflictingTargets();
        }
        if (box) return "BOX";
        if (photo) return "PHOTO";
        return point || coordinates ? "POINT" : null;
    }

    private static CivicArea coordinates(String text, int size) {
        Matcher match = COORDINATES.matcher(text);
        if (!match.find()) return null;
        int x;
        int z;
        try {
            x = Integer.parseInt(match.group(1));
            z = Integer.parseInt(match.group(2));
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
        point = selection("POINT", x, z, x, z);
    }

    public static void recordBox(int x0, int z0, int x1, int z1) {
        box = selection("BOX", x0, z0, x1, z1);
    }

    public static void clearPoint() {
        point = null;
    }

    public static void clearBox() {
        box = null;
    }

    public static void clearWorld() {
        clearPoint();
        clearBox();
        SHOTS.clear();
    }

    private static Selection selection(String source, int x0, int z0, int x1, int z1) {
        Board board = currentBoard();
        if (board == null || !inside(x0, z0, board.size()) || !inside(x1, z1, board.size())) return null;
        return new Selection(board, new CivicArea(source, x0, z0, x1, z1), System.nanoTime());
    }

    private static CivicArea requiredSelection(Selection selection, Board board, String error) {
        if (!valid(selection, board)) throw new IllegalArgumentException(error);
        return selection.area();
    }

    private static boolean valid(Selection selection, Board board) {
        return selection != null && selection.board().equals(board)
                && System.nanoTime() - selection.selectedAt() < SELECTION_LIFETIME;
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
        return new IllegalArgumentException("这条消息指向多个地点，请只指定一个点、一张目标照片或一个圈选区。");
    }

    private record Board(ClientLevel level, long id, int size) {}
    private record Selection(Board board, CivicArea area, long selectedAt) {}
    private record Shot(WeakReference<PhotoAim> aim, Board board) {}
}
