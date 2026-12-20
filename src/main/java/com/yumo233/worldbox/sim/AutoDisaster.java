package com.yumo233.worldbox.sim;

/**
 * 模拟层自动调度出来、等着服务器侧落地的一条天灾（Item 493）。
 *
 * <p>模拟层只负责「哪天、哪种、落在哪座城、多大半径多强」，<b>不碰任何死亡 / 方块 / 记账</b>：
 * 这些一律由服务器侧 {@code god/DisasterService} 用玩家放灾的同一条 {@code start} 入口落地，
 * 保证「玩家放的灾」和「天自己来的灾」走同一套死亡管线、同一份事件日志，不另开第二套账。</p>
 *
 * @param day      调度出来的那一天（模拟日）
 * @param kindId   灾害种类键（{@code god/DisasterKind#id()}），服务器侧用它解析回枚举
 * @param cityId   落点城市编号
 * @param x        落点世界 X（格）
 * @param z        落点世界 Z（格）
 * @param radius   影响半径（格）
 * @param strength 强度（目前只有地震用得上）
 */
public record AutoDisaster(long day, String kindId, int cityId, int x, int z, int radius, int strength) {
}
