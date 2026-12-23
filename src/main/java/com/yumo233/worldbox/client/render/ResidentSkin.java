package com.yumo233.worldbox.client.render;

import java.util.Locale;
import java.util.UUID;

import com.mojang.authlib.GameProfile;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;

/**
 * 居民实体按「属主玩家 UUID」取皮肤（Item 110 B3 / G211-7）。
 *
 * <p>居民是模拟名册派生出来的，自己没有账号；G211-7 要求的人形皮肤 = 这个人所属王国
 * {@code polity.playerUuid} 那个玩家的皮肤，服务端把人所属王国的 UUID 落到实体的
 * {@code ownerUuid} 字段上（{@code AbstractResident#getOwnerUuid}），客户端只认这一条规则。</p>
 *
 * <p>纸片层（{@link ResidentRenderer}）和真身渲染器（{@link ResidentMobRenderer}）都从这取，
 * 免得出现「远处纸片是玩家皮肤、走到近处实体变 Steve」这种两套皮肤对不上的画面——皮肤来源
 * 只有这一处。</p>
 *
 * <p>只查本地皮肤缓存，不发阻塞请求：{@code getInsecureSkin} 本地没命中就立刻返回默认皮并顺手
 * 排一个异步加载，加载完下一帧自然换成真皮肤（第一帧看到默认皮属正常，不是 bug）。</p>
 */
public final class ResidentSkin {

    private ResidentSkin() {}

    /** 一个居民该用什么皮肤；{@code real=false} 表示还没拿到真皮肤，现在是默认皮。 */
    public record Skin(String uuid, ResourceLocation texture, boolean real, boolean slim) {}

    /**
     * 兜底皮肤：{@code DefaultPlayerSkin.getDefaultTexture()}（离线 / 未缓存 / UUID 坏了都走这）。
     *
     * <p>体形跟贴图走：默认皮是细臂就报细臂、是粗臂就报粗臂——贴图与几何必须同一套配对，
     * 配错手臂会取到相邻像素（526 返工根因之一）。判定只看贴图路径里的 {@code /slim/}，不写 UV 数值。</p>
     */
    public static Skin fallback(String uuidText) {
        ResourceLocation texture = DefaultPlayerSkin.getDefaultTexture();
        return new Skin(uuidText, texture, false, isSlimPath(texture));
    }

    /** 贴图路径带 {@code /slim/} 即细臂（Alex）布局；原版粗 / 细两套默认皮都在，按路径判最稳。 */
    private static boolean isSlimPath(ResourceLocation texture) {
        return texture.getPath().contains("/slim/");
    }

    /**
     * 该不该走默认皮肤：空串 / 空白 / 解析不了的 UUID 一律 {@code true}。
     *
     * <p>纯判定、不碰 {@code Minecraft}、不查任何缓存，所以能无头单测（{@link Skin} 里那张
     * 贴图是 {@code ResourceLocation}，单测 classpath 上没有 Minecraft 类）。</p>
     */
    public static boolean usesFallback(String uuidText) {
        if (uuidText == null || uuidText.isBlank()) {
            return true;
        }
        try {
            UUID.fromString(uuidText);
            return false;
        } catch (IllegalArgumentException broken) {
            return true;
        }
    }

    /** 按 UUID 字符串取皮肤；空串 / 解析失败 / 本地没缓存 → 默认皮（{@code real=false}）。 */
    public static Skin skin(String uuidText) {
        if (uuidText == null || uuidText.isBlank()) {
            return fallback("");
        }
        UUID uuid;
        try {
            uuid = UUID.fromString(uuidText);
        } catch (IllegalArgumentException broken) {
            // 手改档 / 老版本存档里的坏 UUID：按默认皮画，不抛异常也不发网络请求
            return fallback(uuidText);
        }
        PlayerSkin skin = Minecraft.getInstance().getSkinManager().getInsecureSkin(new GameProfile(uuid, ""));
        boolean real = !skin.texture().equals(DefaultPlayerSkin.getDefaultTexture());
        return new Skin(uuidText, skin.texture(), real, skin.model() == PlayerSkin.Model.SLIM);
    }

    /** 渲染器只要贴图时用这个：永远返回一张能画的贴图，不会返回 null 让渲染炸掉。 */
    public static ResourceLocation texture(String uuidText) {
        return skin(uuidText).texture();
    }

    /**
     * {@code /worldbox debug skin <residentId>} 的读数行（G211-7 门禁 grep 这行）：
     * {@code 居民 #3 skin=<贴图路径> real=true slim=false 属主=<uuid>}。
     */
    public static String describeLine(String residentIdText, Skin skin) {
        return String.format(Locale.ROOT, "居民 %s skin=%s real=%s slim=%s 属主=%s",
                residentIdText,
                skin.texture(),
                skin.real(),
                skin.slim(),
                skin.uuid().isBlank() ? "-" : skin.uuid());
    }
}