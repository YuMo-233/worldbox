package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.ResidentNames;
import com.yumo233.worldbox.sim.internal.ResidentSociety;
import com.yumo233.worldbox.sim.internal.SandboxSim;
/** 持久身份和亲缘随居民迁移，年龄与职业按模拟日、城级派生。 */
public final class Resident {

    /** 居民编号。1 起自增，世界生命周期内不复用。 */
    public final int id;

    /** 所属城 id。城破易主时整批改归属（重建换城，不原地改）。 */
    public final int cityId;

    /** 显示名。中文，由 {@link ResidentNames} 确定性生成；A1 之后可能被改名指令覆盖。 */
    public String name;

    /** 职业。A1 只有 {@link ResidentDuty#CITIZEN}；A3 会加士兵 / 国王 / 首领。 */
    public ResidentDuty duty;
    public ResidentJob job = ResidentJob.NONE;
    public final ResidentAppearance appearance;
    public int parentA, parentB;
    public long lastBirthDay = -1L;
    public long socialCode;
    private long lastRationDay = -1L;
    private long lastMealDay = -1L;
    public static final int CHILD_DAYS = 18;
    public static final int BIRTH_INTERVAL = 8;

    /** 已从城市日结预扣的份额和最后真正吃到食物的模拟日。 */
    public record MealState(long lastRationDay, long lastMealDay) {}

    public MealState mealState() { return new MealState(lastRationDay, lastMealDay); }

    public void restoreMealState(MealState state) {
        lastRationDay = state.lastRationDay();
        lastMealDay = state.lastMealDay();
    }

    public long lastRationDay() { return lastRationDay; }

    public void reserveRation(long day) { lastRationDay = Math.max(lastRationDay, day); }

    public boolean hasRation(long day) {
        // 跨一次日切仍可领昨天备好的粮，免得走到一半就把餐收走。
        return lastRationDay >= 0 && lastRationDay <= day && day - lastRationDay <= 1
                && lastMealDay < lastRationDay;
    }

    public boolean eatRation(long day) {
        if (!hasRation(day)) return false;
        ateFood(day);
        return true;
    }

    public void ateFood(long day) { lastMealDay = Math.max(lastMealDay, day); }

    public long daysWithoutMeal(long day) {
        return Math.max(0, day - Math.max(Math.max(0, bornDay), lastMealDay));
    }

    public boolean hungry(long day) { return daysWithoutMeal(day) >= 2; }

    public boolean childAt(long day) {
        return ageAt(day) < CHILD_DAYS;
    }

    /** 创城与旧档中的成年人按身份错开年龄，后代从实际生日记龄。 */
    public int ageAt(long day) {
        long elapsed = day <= bornDay ? 0 : day - bornDay;
        int offset = parentA == 0 && parentB == 0 ? CHILD_DAYS + Math.floorMod(lifeSeed, 72) : 0;
        return elapsed < 0 ? Integer.MAX_VALUE : (int) Math.min(elapsed, Integer.MAX_VALUE - offset) + offset;
    }

    public int lifespanDays() {
        return 640 + Math.floorMod(lifeSeed >>> 8, 257);
    }

    public boolean canParentAt(long day) {
        int age = ageAt(day);
        return hazardHealth > 0 && age >= CHILD_DAYS && age < lifespanDays() * 3 / 4
                && (lastBirthDay < 0 || day - lastBirthDay >= temperament().birthInterval());
    }

    /** 发型与性格取自同一位亲本，让已故亲本的性格仍可从旧存档恢复。 */
    public ResidentTemperament temperament() {
        return ResidentTemperament.fromFamily(appearance.hairStyle());
    }

    public void assignJob(long day, int tier) {
        job = childAt(day) ? ResidentJob.CHILD : switch (duty) {
            case SOLDIER -> ResidentJob.WARRIOR;
            case LEADER, KING -> ResidentJob.NONE;
            case CITIZEN -> ResidentSociety.vocation(this, tier);
        };
    }

    public Resident moveTo(int destination) {
        Resident moved = new Resident(id, destination, name, duty, bornDay, appearance);
        moved.hazardHealth = hazardHealth;
        moved.parentA = parentA;
        moved.parentB = parentB;
        moved.lastBirthDay = lastBirthDay;
        moved.socialCode = socialCode;
        moved.job = job;
        moved.restoreMealState(mealState());
        return moved;
    }

    /** 出生那天的 {@link SandboxSim#day()}。没有亲缘记录时另按身份派生初始成年年龄。 */
    public final long bornDay;
    private final int lifeSeed;

    /** 环境危害用的模拟血量（Item 435）；新居民满血，日结按规则扣。 */
    public float hazardHealth = SimHazardRules.RESIDENT_ENV_HEALTH;

    public Resident(int id, int cityId, String name, ResidentDuty duty, long bornDay) {
        this(id, cityId, name, duty, bornDay, ResidentAppearance.founder(id));
    }

    public Resident(int id, int cityId, String name, ResidentDuty duty, long bornDay, ResidentAppearance appearance) {
        this.id = id;
        this.cityId = cityId;
        this.name = name == null ? "" : name;
        this.duty = duty == null ? ResidentDuty.CITIZEN : duty;
        this.bornDay = bornDay;
        this.lifeSeed = lifeSeed(id, bornDay);
        this.appearance = java.util.Objects.requireNonNull(appearance);
    }

    private static int lifeSeed(int id, long bornDay) {
        int value = id * 0x9e3779b9 ^ Long.hashCode(bornDay);
        value = (value ^ value >>> 16) * 0x7feb352d;
        value = (value ^ value >>> 15) * 0x846ca68b;
        return value ^ value >>> 16;
    }

    /** 诊断命令用的一行：{@code #12 王芳 生于第34天}。 */
    public String describe() {
        return "#" + id + " " + name + " 生于第" + bornDay + "天" + (parentA == 0 ? "" : " 双亲 #" + parentA + "、#" + parentB);
    }

    @Override
    public String toString() {
        return describe();
    }
}
