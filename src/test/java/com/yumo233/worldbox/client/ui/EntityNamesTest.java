package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 专名/通名切分测试：表驱动，不看长度（青禾城 vs 青禾自治领 不能混）。 */
class EntityNamesTest {

    @Test
    void coreLengthFromSuffixTable() {
        assertEquals(2, EntityNames.coreLength("白鹿部"));
        assertEquals(2, EntityNames.coreLength("铁原王国"));
        assertEquals(2, EntityNames.coreLength("青禾城"));
        assertEquals(2, EntityNames.coreLength("青禾自治领"));
        // 整串只有通名（两个字）时不切：留一个字当专名，避免切出空专名。
        assertEquals(2, EntityNames.coreLength("部落"));
    }

    /** 无明确切分的纯地名 → 整个串都是专名，整串加下划线（追加3）。 */
    @Test
    void noSplitUnderlinesWhole() {
        assertTrue(EntityNames.isCore("北岭"));
        assertEquals(2, EntityNames.coreLength("北岭"));
    }

    /** 有通名就不算「纯专名」。 */
    @Test
    void genericSuffixIsNotCore() {
        assertFalse(EntityNames.isCore("铁原王国"));
        assertFalse(EntityNames.isCore("青禾自治领"));
    }

    /** 结尾数字（城名编号）剥掉后再切，且数字不算通名。 */
    @Test
    void trailingDigitIgnored() {
        assertEquals(2, EntityNames.coreLength("青石城3"));
        // 数字剥掉后只剩通名「城」一个字，数字本身不算通名
        assertEquals(1, EntityNames.genericLength("青石城3"));
    }

    /** 生成器出的城名/国名都能被认成有通名（表覆盖生成器词表）。 */
    @Test
    void generatedNamesRecognized() {
        // SimRules.cityName / polityName 的样例形态
        assertTrue(EntityNames.genericLength("雾港城") > 0);
        assertTrue(EntityNames.genericLength("赤岩联盟") > 0);
    }
}
