package com.yumo233.worldbox.net;

import com.yumo233.worldbox.build.BuildGrowth;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 网络线程按序合并各包，客户端 tick 只取最近一次完整合并的结果。 */
public final class BuildGrowthInbox {
    public static final BuildGrowthInbox CLIENT = new BuildGrowthInbox();

    public record CityState(BuildGrowth.City city, long appearance) {}

    public record Frame(long revision, long gameTimeMillis, List<CityState> cities) {}

    private final Map<Integer, CityState> cities = new TreeMap<>();
    private Object connection;
    private long viewId;
    private long revision;
    private int nextPart;
    private boolean based;
    private long appearance;
    private Frame pending;

    /** 连接按实例比较。换维度、断开或关闭后旧观看编号的在途包不能复活视图。 */
    public synchronized void watch(Object connection, long viewId) {
        this.connection = connection;
        this.viewId = viewId;
        cities.clear();
        based = false;
        revision = 0;
        nextPart = 0;
        pending = null;
    }

    public synchronized boolean accepts(Object connection, long viewId) {
        return this.connection != null && this.connection == connection && this.viewId == viewId;
    }

    public synchronized void offer(Object connection, long viewId, BuildGrowth.Update update) {
        if (!accepts(connection, viewId)) {
            return;
        }
        if (update.part() == 0) {
            if (update.reset()) {
                if (update.revision() <= revision) {
                    return;
                }
                cities.clear();
                based = false;
                nextPart = 0;
            } else if (!based || nextPart != 0 || update.revision() != revision + 1) {
                return;
            }
            revision = update.revision();
        } else if (update.part() != nextPart || update.revision() != revision) {
            return;
        }

        for (int id : update.removed()) {
            cities.remove(id);
        }
        for (BuildGrowth.City city : update.cities()) {
            CityState previous = cities.get(city.cityId());
            long age = previous == null ? ++appearance : previous.appearance();
            cities.put(city.cityId(), new CityState(city, age));
        }
        if (update.last()) {
            nextPart = 0;
            based = true;
            pending = new Frame(revision, update.gameTimeMillis(), List.copyOf(cities.values()));
        } else {
            nextPart++;
        }
    }

    public synchronized Frame poll() {
        Frame frame = pending;
        pending = null;
        return frame;
    }
}
