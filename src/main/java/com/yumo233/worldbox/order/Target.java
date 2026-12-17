package com.yumo233.worldbox.order;

import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 定位段产出的目标：地图上真实存在的东西。只能从 {@link SimSnapshot} 里造，模型不许编 id。
 */
public sealed interface Target permits Target.City, Target.Polity, Target.Army, Target.Cell, Target.Area, Target.None {

    record City(int cityId) implements Target {
        public City {
            if (cityId <= 0) {
                throw new IllegalArgumentException("城 id 必须是正整数：" + cityId);
            }
        }
    }

    record Polity(int polityId) implements Target {
        public Polity {
            if (polityId <= 0) {
                throw new IllegalArgumentException("国家 id 必须是正整数：" + polityId);
            }
        }
    }

    record Army(int armyId) implements Target {
        public Army {
            if (armyId <= 0) {
                throw new IllegalArgumentException("军队 id 必须是正整数：" + armyId);
            }
        }
    }

    record Cell(int x, int z) implements Target {}

    record Area(int x0, int z0, int x1, int z1) implements Target {}

    record None() implements Target {}

    /** 目标编号；没有编号的（格子 / 区域 / 无）返回 0。 */
    default int id() {
        return switch (this) {
            case City c -> c.cityId();
            case Polity p -> p.polityId();
            case Army a -> a.armyId();
            default -> 0;
        };
    }

    /** 给人看的短标签：城名 / 国名 / 第几军 / 坐标。 */
    default String label(SimSnapshot snapshot) {
        return switch (this) {
            case City c -> {
                SimSnapshot.CityInfo info = snapshot == null ? null : snapshot.city(c.cityId());
                yield info == null ? "#" + c.cityId() : info.name();
            }
            case Polity p -> {
                SimSnapshot.PolityInfo info = snapshot == null ? null : snapshot.polity(p.polityId());
                yield info == null ? "#" + p.polityId() : info.name();
            }
            case Army a -> {
                SimSnapshot.ArmyInfo info = snapshot == null ? null : snapshot.army(a.armyId());
                yield info == null ? "#" + a.armyId() + " 军" : "第" + a.armyId() + "军";
            }
            case Cell c -> "(" + c.x() + ", " + c.z() + ")";
            case Area a -> "(" + a.x0() + "," + a.z0() + ")-(" + a.x1() + "," + a.z1() + ")";
            case None ignored -> "无";
        };
    }
}
