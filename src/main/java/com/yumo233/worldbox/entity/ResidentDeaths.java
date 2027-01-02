package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sim.SimHazardRules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * 居民死亡账本（Item 110 B3 / G211-6）。
 *
 * <p>居民一死，名册里就查不到他了；但玩家 / 门禁要知道「他是怎么死的、谁打死的」，
 * 所以死亡记录单独落一份存档：{@link #get} 按编号查最近一次死亡。</p>
 *
 * <p>死因 / 凶手<b>不自己造词</b>。实体层死因取原版 {@code DamageSource} 的伤害类型注册名
 * （{@code fall} / {@code player_attack} / {@code in_fire} …，见 {@code ResidentDeathHandler}），
 * 凶手取 {@code getEntity()} 的名字；模拟层摘名册记 {@code SimResidentDeath.Cause#id()}
 * （{@code old_age} / {@code battle_loss} / {@code beast_attack}，环境危害沿用 {@code SimHazardRules.Kind#id()}）。
 * 两边都按原值保存；同一环境危害的两种写法用 {@link Death#canonicalCause()} 归并后再统计。</p>
 *
 * <p>只留最近 {@link #LIMIT} 条：这是诊断账本，不是家族史（A3 才做战史）。超了从最老的开始丢，
 * 免得存档无限膨胀。</p>
 */
public final class ResidentDeaths extends SavedData {

    public static final String NAME = "worldbox_resident_deaths";

    /** 最多留多少条死亡记录。 */
    public static final int LIMIT = 512;

    /**
     * 一条死亡记录。
     *
     * @param residentId 模拟层居民编号
     * @param cityId     死时所属城
     * @param raceKey    种族键（human / zombie / skeleton，{@code /summon} 散兵可能为空）
     * @param duty       死时职务
     * @param day        死在第几天（模拟日；模拟核心没起来时记 0）
     * @param cause      死因原值：实体层为原版伤害类型注册名，模拟层为 {@code SimResidentDeath.Cause#id()}
     * @param killer     凶手名；没有实体凶手时是空串
     */
    public record Death(int residentId, int cityId, String raceKey, String duty,
                        long day, String cause, String killer) {

        /**
         * 统计 / 展示归类用的死因：环境危害的实体伤害别名与模拟 Kind id 折成同一个 Kind id，
         * 其余死因原样返回。账本里保存和 {@link #cause()} 暴露的仍是原值。
         */
        public String canonicalCause() {
            return SimHazardRules.canonicalCause(this.cause);
        }

        /**
         * 一行诊断文本，{@code /worldbox residents info} / {@code list} 直接用。
         *
         * <p>门禁 grep 的字面量都在这：{@code died=true} / {@code deathCause=} / {@code killer=}。
         * {@code duty} 用小写（{@code duty=soldier}），跟 {@code entity.worldbox.*} 那套小写键对得上。</p>
         */
        public String describe() {
            return "died=true deathCause=" + this.cause
                    + " killer=" + (this.killer.isEmpty() ? "-" : this.killer)
                    + " day=" + this.day
                    + " race=" + (this.raceKey.isEmpty() ? "?" : this.raceKey)
                    + " city=" + this.cityId
                    + " duty=" + this.duty.toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** 按死亡先后（插入顺序）存，{@code LinkedHashMap} 的迭代顺序就是丢老记录的顺序。 */
    private final Map<Integer, Death> deaths = new LinkedHashMap<>();

    public static ResidentDeaths get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(ResidentDeaths::new, ResidentDeaths::load), NAME);
    }

    private static ResidentDeaths load(CompoundTag tag, HolderLookup.Provider registries) {
        ResidentDeaths data = new ResidentDeaths();
        ListTag list = tag.getList("deaths", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag d = list.getCompound(i);
            data.deaths.put(d.getInt("id"), new Death(
                    d.getInt("id"),
                    d.getInt("city"),
                    d.getString("race"),
                    d.getString("duty"),
                    d.getLong("day"),
                    d.getString("cause"),
                    d.getString("killer")));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (Death death : this.deaths.values()) {
            CompoundTag d = new CompoundTag();
            d.putInt("id", death.residentId());
            d.putInt("city", death.cityId());
            d.putString("race", death.raceKey());
            d.putString("duty", death.duty());
            d.putLong("day", death.day());
            d.putString("cause", death.cause());
            d.putString("killer", death.killer());
            list.add(d);
        }
        tag.put("deaths", list);
        return tag;
    }

    /** 记一条死亡。同编号重复死（散兵被重复 summon）时以后一次为准。 */
    public void record(Death death) {
        this.deaths.put(death.residentId(), death);
        while (this.deaths.size() > LIMIT) {
            Integer eldest = this.deaths.keySet().iterator().next();
            this.deaths.remove(eldest);
        }
        this.setDirty();
    }

    /** 某个居民编号的死亡记录；没死过或已被挤出账本时返回 null。 */
    @Nullable
    public Death get(int residentId) {
        return this.deaths.get(residentId);
    }

    /** 全部死亡记录，按死亡先后。 */
    public List<Death> all() {
        return new ArrayList<>(this.deaths.values());
    }

    public int size() {
        return this.deaths.size();
    }
}
