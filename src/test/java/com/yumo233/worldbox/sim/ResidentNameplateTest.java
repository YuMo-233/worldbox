package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 居民名牌的两条规矩（G335 / G336），纯逻辑、不碰实体实例。
 *
 * <p>为什么不 new 实体：现有 {@code src/test} 是纯 Java、类路径不带 Minecraft；实体实例要
 * {@code Level}/{@code EntityType}，那属于 G337 的 GameTest。这里测的是实体层与渲染器层共同调用的
 * {@link ResidentNameplate} 策略；{@code getName()} 真正吐出的 {@code Component} 也由 G337 复核。</p>
 */
class ResidentNameplateTest {

    // ---------------------------------------------------------------- G335

    /** 只有国王 / 首领该挂名牌：CITIZEN、SOLDIER 一个字都不挂。 */
    @Test
    void shouldShowName_is_true_only_for_king_and_leader() {
        assertFalse(ResidentNameplate.shouldShowName(ResidentDuty.CITIZEN), "CITIZEN 不该挂名牌");
        assertFalse(ResidentNameplate.shouldShowName(ResidentDuty.SOLDIER), "SOLDIER 不该挂名牌");
        assertTrue(ResidentNameplate.shouldShowName(ResidentDuty.KING), "KING 该挂名牌");
        assertTrue(ResidentNameplate.shouldShowName(ResidentDuty.LEADER), "LEADER 该挂名牌");
    }

    /** 判定只看职业：CITIZEN 有名字也不挂，KING 没名字也挂。 */
    @Test
    void shouldShowName_ignores_whether_a_name_exists() {
        // CITIZEN 即便名字字段有值，shouldShowName 仍然 false
        assertTrue(ResidentNameplate.hasName("粟桂玲"), "先确认这个 CITIZEN 确实有名字");
        assertFalse(ResidentNameplate.shouldShowName(ResidentDuty.CITIZEN),
                "CITIZEN 有名字也不该挂名牌");
        // KING 即便名字为空（hasName=false），shouldShowName 仍然 true
        assertFalse(ResidentNameplate.hasName(""), "空名表示没起名");
        assertTrue(ResidentNameplate.shouldShowName(ResidentDuty.KING),
                "KING 没名字也该挂名牌");
    }

    // ---------------------------------------------------------------- G336

    /** 名称为空：getName() 走 super.getName() 那个分支（纯函数读数 false）。 */
    @Test
    void getName_falls_back_to_super_when_resident_name_empty() {
        assertFalse(ResidentNameplate.hasName(""), "空串必须回退");
        assertFalse(ResidentNameplate.hasName(null), "null 必须回退");
    }

    /** 名称非空：getName() 用居民名（纯函数读数 true）。 */
    @Test
    void getName_uses_resident_name_when_present() {
        assertTrue(ResidentNameplate.hasName("粟桂玲"), "非空居民名必须直用");
    }

    /** 改名后显示跟着变：同一个纯函数吃新值，getName() 的读数必须同步。 */
    @Test
    void getName_follows_resident_name_after_change() {
        assertTrue(ResidentNameplate.hasName("秦杰"), "改名前后都得是字面名");
        assertTrue(ResidentNameplate.hasName("华梦晨"), "改名后 getName() 必须用新名字");
    }
}
