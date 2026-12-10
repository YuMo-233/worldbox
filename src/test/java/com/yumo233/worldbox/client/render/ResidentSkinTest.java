package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Item 188 §一.1：名牌头像「取不到皮肤就用默认皮肤」这条兜底规则。
 *
 * <p>名牌上那颗头用的是城所属王国的 {@code polity.playerUuid}，取皮肤走的就是
 * {@link ResidentSkin}，规则和居民实体一模一样。要钉死的是<b>别因为没皮肤就不画头</b>：
 * 空串 / 空白 / 坏 UUID 一律按 {@code DefaultPlayerSkin.getDefaultTexture()} 画。</p>
 *
 * <p>为什么只测 {@link ResidentSkin#usesFallback}：{@link ResidentSkin.Skin} 里的贴图是
 * {@code ResourceLocation}，而单测 classpath 不带 Minecraft（见 {@code build.gradle} 的
 * {@code testImplementation} 段），能无头跑的只有「该不该走兜底」这条判定。真贴图落到
 * 哪张皮由 {@code ResidentSkin.skin()} 实现固定，出图由云端门禁复核。</p>
 */
class ResidentSkinTest {

    /** 空串（AI 王国 / 无主城）：走默认皮肤，牌上照样有头。 */
    @Test
    void blankUuidUsesDefaultSkin() {
        assertTrue(ResidentSkin.usesFallback(""), "空 UUID 必须走默认皮肤");
        assertTrue(ResidentSkin.usesFallback("   "), "空白 UUID 同空串");
    }

    /** null 也不许抛。 */
    @Test
    void nullUuidUsesDefaultSkin() {
        assertTrue(ResidentSkin.usesFallback(null), "null 归一成走默认皮肤，不许崩");
    }

    /** 手改档 / 老存档里的坏 UUID：按默认皮画，不发网络请求（抛了整块名牌就消失）。 */
    @Test
    void brokenUuidUsesDefaultSkin() {
        assertTrue(ResidentSkin.usesFallback("not-a-uuid"), "解析不了的 UUID 走默认皮肤");
        assertTrue(ResidentSkin.usesFallback("坏掉的-uuid"), "非 ASCII 的坏串同样兜底");
    }

    /** 正常 UUID 不兜底：交给皮肤缓存（缓存没命中时 {@code getInsecureSkin} 自己会给默认皮）。 */
    @Test
    void validUuidDoesNotForceFallback() {
        assertFalse(ResidentSkin.usesFallback("069a79f4-44e9-4726-a5be-fca90e38aaf5"), "合法 UUID 不提前兜底");
        assertFalse(ResidentSkin.usesFallback("00000000-0000-0000-0000-000000000000"), "全零 UUID 也是合法格式");
    }
}
