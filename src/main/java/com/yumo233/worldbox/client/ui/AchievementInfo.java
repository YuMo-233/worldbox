package com.yumo233.worldbox.client.ui;

/**
 * 一条成就的状态（契约：{@code achievements[]{id, unlocked, unlockedDay}}）。
 *
 * <p>{@code id} 只认 {@link AchievementCatalog} 里那 5 个；{@code unlockedDay} 只在
 * {@code unlocked=true} 时有意义（界面写「已达成 · 第 N 天」，没解锁时不读这个数）。</p>
 */
public record AchievementInfo(String id, boolean unlocked, int unlockedDay) {}
