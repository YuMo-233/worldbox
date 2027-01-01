package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.DiplomacyOffice;
/**
 * 沙盘里的一座城。契约 §「城市」定稿。
 *
 * <p>字段含义：</p>
 * <ul>
 *   <li>{@link #id} —— 城的编号，1 起自增，0 表示「没有」；世界生命周期内不复用。</li>
 *   <li>{@link #polityId} —— 归属王国。攻陷会改写它（所以不是 final，见 REPORT 合同改动）。</li>
 *   <li>{@link #x} / {@link #z} —— 城中心在沙盘上的格坐标，一格 = 一个 Minecraft 方块。</li>
 *   <li>{@link #name} —— 显示名，确定性生成，玩家城可以自己起。</li>
 *   <li>{@link #population} —— 人口，恒 &ge; 1。</li>
 *   <li>{@link #food} —— 粮食库存，可以记成负数表示饥荒。</li>
 *   <li>{@link #troops} —— 驻军，每天按人口重算（人口 / 10）。</li>
 *   <li>{@link #happiness} —— 幸福度，0..100，影响人口增长与科技。</li>
 *   <li>{@link #tech} —— 科技点，到阈值后粮食产出 +10%。</li>
 *   <li>{@link #tier} —— 城市等级 1..4（部落/村镇/城邦/大城），由人口决定。</li>
 *   <li>{@link #walls} —— 城墙道数 0..3，M3 拿它盖墙，战斗里给防守加成。</li>
 *   <li>{@link #foundedDay} —— 建城那一天。</li>
 * </ul>
 *
 * <p>这些字段由模拟核心在 {@code tick()} 里直接改；外部（指令、界面）通过
 * {@link SimView#snapshot()} 拿只读快照，别持有这个对象跨线程读。</p>
 */
public final class City {

    public final int id;

    /** 归属王国。攻陷后会被改成攻击方的 id，所以这里不是 final。 */
    public int polityId;

    /** 整城迁居落地时，模拟在同一刻更换城心，保留身份和名册。 */
    public int x;
    public int z;

    public String name;
    public int population;
    public int food;
    public int troops;
    public int happiness;
    public int tech;
    public int tier;
    public int walls;
    public long foundedDay;

    /**
     * 城策：征兵 / 扩张 / 守城，三选一互斥。默认 {@link CityPolicy#EXPAND}（等于改造前的行为）。
     *
     * <p>这里只存枚举，系数全在 {@link SimRules}；改政策不动任何已有状态，下一次每日结算自动按新系数走。</p>
     */
    public CityPolicy policy = CityPolicy.DEFAULT;

    /** Item 402：城所在格是不是隘口（地形静态属性，建城 / 读档时算一次）。 */
    public boolean pass = false;

    /**
     * 附庸上缴的常备扣减（{@link DiplomacyOffice} 记的持久项，存盘）。
     *
     * <p>附庸城每缴一次兵就往下扣（负数），宗主都城收到的那一份往上加（正数）；每天的驻军重算
     * 都把它算进去（{@link SimRules#garrisonWithTribute}），所以「上缴掉的兵」不会第二天被
     * 人口重算补回来。不再是附庸之后这个数照旧留着 —— 交出去的兵是真的走了，人口越多占比越小。</p>
     */
    public int tributeDelta = 0;

    /**
     * 人口增长的小数余量（0 &le; 余量 &lt; 1），存盘。
     *
     * <p>日增量是 {@code pop × GROWTH_RATE × 幸福/100 × 余量} 这种连续量，大多数城一天算出来不足 1 人。
     * 以前每天向上取整，等于「不管城多大、每天至少 +1 人」，把本来该有的「人多长得快」抹平成一条直线，
     * 开局的 3 倍兵力差因此被线性追平、三国再也不可能拉开到开战门槛。改成把不足 1 人的零头攒在这里，
     * 攒够一天才 +1，曲线的形状就回来了。</p>
     *
     * <p>余量必须跟着城一起存盘：读档后长势要和存档前接得上，不然读一次档人口曲线就断一截。</p>
     */
    public double growthResidue = 0.0d;
    public DevelopmentFocus developmentFocus = DevelopmentFocus.BALANCED;

    static final int INITIAL_WOOD = 1;
    static final int INITIAL_STONE = 1;

    /** 施工库存，按城市对象持有并随城市快照复制。 */
    public int wood = INITIAL_WOOD;
    public int stone = INITIAL_STONE;
    public int coal = 0;
    public int iron = 0;
    public int diamond = 0;

    /** 模拟读档已恢复库存，建造账本只需为旧档补木石。 */
    public boolean hasSavedMaterials;

    /** 最近一次按模拟日采集施工材料的日期。 */
    public long lastConstructionCollectionDay = Long.MIN_VALUE;

    /** 模拟核心内部构造用。 */
    public City(int id, int polityId, int x, int z, String name, int population,
         int food, int happiness, int tech, long foundedDay) {
        this.id = id;
        this.polityId = polityId;
        this.x = x;
        this.z = z;
        this.name = name;
        this.population = Math.max(1, population);
        this.food = food;
        this.happiness = SimRules.clampHappiness(happiness);
        this.tech = tech;
        this.tier = SimRules.tierForPopulation(this.population);
        this.walls = SimRules.wallsForTier(this.tier);
        this.troops = SimRules.garrisonForPopulation(this.population);
        this.foundedDay = foundedDay;
        this.policy = CityPolicy.DEFAULT;
    }

    /** 深拷贝，给 {@link SimView#snapshot()} 用。 */
    public City(City other) {
        this.id = other.id;
        this.polityId = other.polityId;
        this.x = other.x;
        this.z = other.z;
        this.name = other.name;
        this.population = other.population;
        this.food = other.food;
        this.troops = other.troops;
        this.happiness = other.happiness;
        this.tech = other.tech;
        this.tier = other.tier;
        this.walls = other.walls;
        this.foundedDay = other.foundedDay;
        this.policy = other.policy;
        this.pass = other.pass;
        this.tributeDelta = other.tributeDelta;
        this.growthResidue = other.growthResidue;
        this.developmentFocus = other.developmentFocus;
        this.wood = other.wood;
        this.stone = other.stone;
        this.coal = other.coal;
        this.iron = other.iron;
        this.diamond = other.diamond;
        this.hasSavedMaterials = other.hasSavedMaterials;
        this.lastConstructionCollectionDay = other.lastConstructionCollectionDay;
    }

    /** 按城市周边林地和岩矿确定性补充一天的施工材料。 */
    public void collectConstructionResources(SiteResources resources) {
        SiteResources site = resources == null ? SiteResources.NONE : resources;
        wood = Math.min(4096, wood + 2 + site.woodlandPercent() / 20);
        stone = Math.min(4096, stone + 1 + site.mineralPercent() / 20);
    }

    /** 扣除一个施工阶段的固定材料成本，库存不足时不产生任何扣除。 */
    public boolean consumeConstructionResources(int woodCost, int stoneCost) {
        if (woodCost < 0 || stoneCost < 0 || wood < woodCost || stone < stoneCost) {
            return false;
        }
        wood -= woodCost;
        stone -= stoneCost;
        return true;
    }

    /** 疆域半径（格），由等级决定。M3 画领土范围也用它。 */
    public int territoryRadius() {
        return SimRules.territoryRadiusForTier(tier);
    }

    /**
     * 一行文字描述，给调试指令、日志、测试断言用。字段顺序固定，便于逐字比对。
     */
    public String describe() {
        return "#" + id + " " + name
                + " 国" + polityId
                + " @" + x + "," + z
                + " 人口" + population
                + " 等级" + tier
                + " 粮" + food
                + " 幸福" + happiness
                + " 科技" + tech
                + " 兵" + troops
                + " 墙" + walls
                + " 策" + CityPolicy.orDefault(policy).displayName();
    }

    @Override
    public String toString() {
        return describe();
    }
}
