package com.yumo233.worldbox.sim.internal;

/**
 * 确定性中文名生成（ADR 0018）。纯函数，没有全局状态、没有随机源 ——
 * 同样的 {@code (worldSeed, cityId, serial)} 永远得到同样的名字。
 *
 * <p>名字 = 姓（{@link #SURNAMES} 里取一个）+ 一到两个字的名（{@link #GIVEN} 里取一到两个），
 * 所以是两字或三字。A1 不分性别、不分种族，两张表混着用。名字不落盘（v4 存档里存的是生成结果），
 * 但旧档补齐时靠它按 {@code (seed, cityId, 序号)} 现算，所以它必须一辈子保持同一套表、同一个算法。</p>
 *
 * <p>哈希用 SplitMix64 那套位混合（乘法 + 移位异或），三个输入依次混进去，再拿不同的位段去查表 ——
 * 这样相邻的 {@code serial} 和相邻的 {@code cityId} 不会得到成片相同的名字。</p>
 */
public final class ResidentNames {

    private ResidentNames() {}

    /** 姓氏表。80 个常见姓，<b>只许追加</b>（删改会让同一份旧档补出不同的名字）。 */
    private static final String[] SURNAMES = {
            "赵", "钱", "孙", "李", "周", "吴", "郑", "王", "冯", "陈",
            "褚", "卫", "蒋", "沈", "韩", "杨", "朱", "秦", "尤", "许",
            "何", "吕", "施", "张", "孔", "曹", "严", "华", "金", "魏",
            "陶", "姜", "戚", "谢", "邹", "喻", "柏", "水", "窦", "章",
            "苏", "潘", "葛", "奚", "范", "彭", "郎", "鲁", "韦", "昌",
            "马", "苗", "凤", "花", "方", "俞", "任", "袁", "柳", "鲍",
            "史", "唐", "费", "廉", "岑", "薛", "雷", "贺", "倪", "汤",
            "滕", "殷", "罗", "毕", "郝", "邬", "安", "常", "乐", "于",
    };

    /** 名字用字表。80 个常用字，<b>只许追加</b>（原因同上）。 */
    private static final String[] GIVEN = {
            "伟", "芳", "娜", "秀", "敏", "静", "丽", "强", "磊", "军",
            "洋", "勇", "艳", "杰", "娟", "涛", "明", "超", "霞", "平",
            "刚", "桂", "英", "华", "玉", "兰", "萍", "红", "建", "文",
            "辉", "力", "宏", "亮", "鹏", "飞", "宇", "浩", "凯", "鑫",
            "俊", "峰", "毅", "晨", "阳", "琳", "丹", "雪", "梅", "婷",
            "慧", "倩", "楠", "欣", "怡", "佳", "嘉", "诗", "雨", "梦",
            "瑶", "涵", "睿", "泽", "宸", "昊", "轩", "然", "博", "思",
            "远", "天", "佑", "宁", "清", "和", "白", "云", "山", "水",
    };

    /**
     * 生成一个居民名。
     *
     * @param worldSeed 世界种子（{@link SandboxSim#seed()}）
     * @param cityId    所属城 id（同一个序号在不同城会得到不同的名字）
     * @param serial    城内的出生序号（旧档补齐时是 0 起的下标；新出生的人是居民编号）
     * @return 两字或三字中文名，永不为 {@code null}
     */
    public static String name(long worldSeed, int cityId, int serial) {
        long h = mix(worldSeed ^ 0x9E3779B97F4A7C15L);
        h = mix(h + (long) cityId * 0xC2B2AE3D27D4EB4FL);
        h = mix(h + (long) serial * 0x165667B19E3779F9L);

        String surname = SURNAMES[index(h, SURNAMES.length)];
        String first = GIVEN[index(h >>> 21, GIVEN.length)];
        if (((h >>> 12) & 1L) == 0L) {
            return surname + first;
        }
        String second = GIVEN[index(h >>> 43, GIVEN.length)];
        return surname + first + second;
    }

    /** SplitMix64 的位混合：乘法 + 移位异或，输出每一位都受输入每一位影响。 */
    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** 非负取模。{@code mix} 的输出可能是负数，直接 {@code %} 会得到负下标。 */
    private static int index(long hash, int length) {
        return (int) Math.floorMod(hash, (long) length);
    }
}
