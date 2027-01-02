package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.net.CivicInspectionNetwork.CityReading;
import com.yumo233.worldbox.sim.SimHazardRules;

/** 详情面板的短文案，读数缺失时保留未知状态。 */
final class CivicInspectionText {
    private CivicInspectionText() {}

    static String label(String zh, String en) {
        return HudText.language().startsWith("zh") ? zh : en;
    }

    static String count(int value) {
        return value < 0 ? label("未核实", "Unknown") : Integer.toString(value);
    }

    static String harvest(CityReading reading) {
        if (reading == null || reading.fieldCargo() < 0) return "-";
        int carried = reading.fieldCargo();
        if (carried > 0) return label(carried + " 粮在途", carried + " in transit");
        if (reading.reapers() > 0) return label(reading.reapers() + " 人赴田收麦", "Harvest crew " + reading.reapers());
        return label("暂无收麦人手在外", "No harvest crew out");
    }

    static String works(CityReading reading) {
        if (reading.wood() > 0 && reading.stone() > 0) {
            return label("缺木 " + reading.wood() + "、石 " + reading.stone(),
                    "Need wood " + reading.wood() + ", stone " + reading.stone());
        }
        if (reading.wood() > 0) return label("缺木 ", "Need wood ") + reading.wood();
        if (reading.stone() > 0) return label("缺石 ", "Need stone ") + reading.stone();
        return switch (reading.site()) {
            case MOVING -> label("迁居中", "Relocating");
            case SURVEY -> label("工地未登记", "Site pending");
            case RESERVED -> label("工位被其他工单占用", "Site reserved");
            case UNLOADED -> label("工位区块未载入", "Site unloaded");
            case NORMAL -> {
                var stage = reading.stage();
                yield stage == null ? label("无待建项目", "No queued work") : switch (stage) {
                    case PLATFORM -> label("地基排队中", "Foundations queued");
                    case CAMPFIRE -> label("营火排队中", "Campfire queued");
                    case HOUSE -> label("住宅排队中", "Homes queued");
                    case ROAD -> label("道路排队中", "Roads queued");
                    case WALL -> label("旧工地清理中", "Clearing old site");
                    case FARM -> label("农田排队中", "Fields queued");
                    case ANNEX -> label("扩建排队中", "Expansion queued");
                };
            }
        };
    }

    static String cause(String source) {
        // 先折成规范 Kind id：实体伤害链的 in_fire / drown / fall / explosion / dragon_breath …
        // 与模拟层的 fire / water / cliff / tnt / ender_dragon … 显示同一套文案。
        return switch (SimHazardRules.canonicalCause(source)) {
            case "cliff" -> label("坠落", "Fall");
            case "water" -> label("溺水", "Drowning");
            case "lava" -> label("岩浆", "Lava");
            case "fire" -> label("火焰", "Fire");
            case "starve", "starvation" -> label("饥饿", "Starvation");
            case "old_age" -> label("寿终", "Old age");
            case "plague" -> label("瘟疫", "Plague");
            case "overcapacity" -> label("人口超出承载量", "Overcrowding");
            case "battle_loss" -> label("战死", "Killed in battle");
            case "beast_attack" -> label("被野兽咬死", "Killed by a beast");
            case "player_attack", "mob_attack" -> label("遭到攻击", "Attack");
            case "tnt" -> label("爆炸", "Explosion");
            case "ender_dragon" -> label("末影龙", "Ender dragon");
            case "wither" -> label("凋零", "Wither");
            case "generic" -> label("通用伤害", "Generic damage");
            default -> source.isBlank() ? label("未确认", "Unknown") : source;
        };
    }
}
