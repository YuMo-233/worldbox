package com.yumo233.worldbox.entity;

/** 近景战兵代表多人时，共用一条伤亡和耐力计算路径。 */
final class RealmSoldierStrength {
    static final float HEALTH_PER_UNIT = 12.0f;
    private static final double MAX_MINECRAFT_HEALTH = 1024.0;
    private static final float DAMAGE_PER_UNIT = 3.0f;

    private RealmSoldierStrength() {}

    static double capacity(int units) {
        return units * (double) HEALTH_PER_UNIT;
    }

    static double healthScale(int units) {
        return Math.min(1.0, MAX_MINECRAFT_HEALTH / capacity(units));
    }

    static int survivors(double health, int previousUnits) {
        if (health <= 0.0) return 0;
        return Math.min(previousUnits, (int) Math.ceil(health / HEALTH_PER_UNIT));
    }

    static double resizeHealth(double health, int previousUnits, int units) {
        double wounds = Math.max(0.0, capacity(previousUnits) - health);
        return capacity(units) - Math.min(wounds, Math.nextDown((double) HEALTH_PER_UNIT));
    }

    static float attackDamage(int units) {
        // 多人从同一处接敌，前后挤在同一路径上，攻击增益低于人数增幅。
        return (float) (DAMAGE_PER_UNIT * Math.sqrt(units));
    }
}
