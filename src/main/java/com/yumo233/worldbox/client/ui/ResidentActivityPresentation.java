package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.sim.ResidentActivity;

/** 选中详情与气泡共用居民的同步行为解释。 */
final class ResidentActivityPresentation {
    enum Icon {
        // 顺序与 paint_worldbox_icons 中的整枚气泡图集一致。
        FLEE(0), FIGHT(0), MEAL(1), WOOD(2), MINE(2), FARM(2), CARRY(2), HUNT(2), FISH(2);

        final int priority;

        Icon(int priority) {
            this.priority = priority;
        }
    }

    private ResidentActivityPresentation() {}

    static ResidentActivity current(ResidentActivity activity, boolean seekingMeal) {
        return switch (activity) {
            case FLEEING, FIGHTING, EATING, SLEEPING -> activity;
            default -> seekingMeal ? ResidentActivity.SEEKING_FOOD : activity;
        };
    }

    static Icon icon(ResidentActivity activity, boolean seekingMeal) {
        return switch (current(activity, seekingMeal)) {
            case FLEEING -> Icon.FLEE;
            case FIGHTING -> Icon.FIGHT;
            case SEEKING_FOOD -> seekingMeal ? Icon.MEAL : null;
            case WOODCUTTING -> Icon.WOOD;
            case MINING -> Icon.MINE;
            case FARMING -> Icon.FARM;
            case CARRYING -> Icon.CARRY;
            case HUNTING -> Icon.HUNT;
            case FISHING -> Icon.FISH;
            default -> null;
        };
    }
}
