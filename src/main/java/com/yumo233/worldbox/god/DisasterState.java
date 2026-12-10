package com.yumo233.worldbox.god;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * 三种灾害的可存档状态（工单 B）。
 *
 * <p>只有<b>要跨对局保留的东西</b>在这里：烧着的格子集合、瘟疫感染名单。
 * 地震是一次性动作，改完就完，不进存档（跟 {@link SculptService} 的排队一样是瞬时队列）。</p>
 *
 * <p>存档走 {@code /worldbox save} 那一路：{@link com.yumo233.worldbox.game.GameSavedData}
 * 把这个对象整个写进自己的 tag，读档时整个还原 —— 不新开 SavedData。</p>
 */
public final class DisasterState {

    private static final String TAG_FIRE = "fire";
    private static final String TAG_PLAGUE = "plague";
    private static final String TAG_PLAGUE_DAY = "plagueDay";
    private static final String TAG_KEY = "key";
    private static final String TAG_VALUE = "value";

    /** 烧着的格子：格子键 → 剩余燃烧 tick（到 0 就烧尽变空气）。 */
    private final Map<Long, Integer> fireCells = new LinkedHashMap<>();
    /** 感染名单：居民编号 → 感染天数（够久就进入 sick / 死 / 康复）。 */
    private final Map<Integer, Integer> infected = new LinkedHashMap<>();
    /** 最近一次瘟疫是按哪个模拟日结算的（-1 = 还没结算过）。 */
    private long plagueDay = -1L;
    /** 火已经烧到第几 tick（瞬态：只用来数「20 tick 一圈」，不进存档）。 */
    private int fireTick;
    /**
     * 已经烧尽的格子（瞬态）：扩散时跳过它们，免得平地上的火在原地反复复燃、永远不灭。
     * 显式点火不受它限制；火全灭时清空，大小因此被这一场火的面积夹住。
     */
    private final Set<Long> burntCells = new HashSet<>();

    public Map<Long, Integer> fireCells() {
        return this.fireCells;
    }

    public boolean wasBurnt(long key) {
        return this.burntCells.contains(key);
    }

    public void markBurnt(long key) {
        this.burntCells.add(key);
    }

    public void clearBurntCells() {
        this.burntCells.clear();
    }

    public int fireTick() {
        return this.fireTick;
    }

    public void bumpFireTick() {
        this.fireTick++;
    }

    public void resetFireTick() {
        this.fireTick = 0;
    }

    public Map<Integer, Integer> infected() {
        return this.infected;
    }

    public long plagueDay() {
        return this.plagueDay;
    }

    public void setPlagueDay(long day) {
        this.plagueDay = day;
    }

    /**
     * 格子键：x / y / z 各占一段，方便按位拆。
     *
     * <p>沙盘是 {@code 0..size}（{@code size} ≤ 2048，12 位够用），y 到 320（10 位）。</p>
     */
    public static long cellKey(int x, int y, int z) {
        return ((long) (x & 0xFFFF) << 32) | ((long) (y & 0x3FF) << 22) | (long) (z & 0x3FFFFF);
    }

    public static int cellX(long key) {
        return (int) (key >> 32);
    }

    public static int cellY(long key) {
        return (int) ((key >> 22) & 0x3FF);
    }

    public static int cellZ(long key) {
        return (int) (key & 0x3FFFFF);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.put(TAG_FIRE, longIntList(this.fireCells));
        tag.put(TAG_PLAGUE, intIntList(this.infected));
        tag.putLong(TAG_PLAGUE_DAY, this.plagueDay);
        return tag;
    }

    /**
     * 读档：缺键就当没有（老档升级不会炸）。数值越界 / 重复键只跳过，不抛。
     */
    public static DisasterState load(CompoundTag tag) {
        DisasterState state = new DisasterState();
        if (tag == null || tag.isEmpty()) {
            return state;
        }
        readLongIntList(tag.getList(TAG_FIRE, Tag.TAG_COMPOUND), state.fireCells);
        readIntIntList(tag.getList(TAG_PLAGUE, Tag.TAG_COMPOUND), state.infected);
        state.plagueDay = tag.getLong(TAG_PLAGUE_DAY);
        return state;
    }

    private static ListTag longIntList(Map<Long, Integer> source) {
        ListTag out = new ListTag();
        for (Map.Entry<Long, Integer> entry : source.entrySet()) {
            CompoundTag cell = new CompoundTag();
            cell.putLong(TAG_KEY, entry.getKey());
            cell.putInt(TAG_VALUE, entry.getValue());
            out.add(cell);
        }
        return out;
    }

    private static ListTag intIntList(Map<Integer, Integer> source) {
        ListTag out = new ListTag();
        for (Map.Entry<Integer, Integer> entry : source.entrySet()) {
            CompoundTag cell = new CompoundTag();
            cell.putInt(TAG_KEY, entry.getKey());
            cell.putInt(TAG_VALUE, entry.getValue());
            out.add(cell);
        }
        return out;
    }

    private static void readLongIntList(ListTag list, Map<Long, Integer> target) {
        for (int i = 0; i < list.size(); i++) {
            CompoundTag cell = list.getCompound(i);
            if (!cell.contains(TAG_KEY)) {
                continue;
            }
            long key = cell.getLong(TAG_KEY);
            int value = cell.contains(TAG_VALUE) ? cell.getInt(TAG_VALUE) : 0;
            if (value > 0 && !target.containsKey(key)) {
                target.put(key, value);
            }
        }
    }

    private static void readIntIntList(ListTag list, Map<Integer, Integer> target) {
        for (int i = 0; i < list.size(); i++) {
            CompoundTag cell = list.getCompound(i);
            if (!cell.contains(TAG_KEY)) {
                continue;
            }
            int key = cell.getInt(TAG_KEY);
            int value = cell.contains(TAG_VALUE) ? cell.getInt(TAG_VALUE) : 0;
            if (value >= 0 && !target.containsKey(key)) {
                target.put(key, value);
            }
        }
    }

    static List<String> describe(DisasterState state) {
        List<String> lines = new ArrayList<>();
        lines.add("fire=" + state.fireCells.size());
        lines.add("plague=" + state.infected.size());
        lines.add("plagueDay=" + state.plagueDay);
        return lines;
    }
}
