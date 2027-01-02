package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimStateRecord.Engagement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.LongPredicate;

/** 近景战场只汇总已接收的战损，其他兵力变化由模拟保留。 */
public final class FrontBattle {
    public record View(long id, int x, int z, int attackerPolity, int defenderPolity,
                       int attackers, int defenders, boolean siege) {}

    private final SandboxSim sim;
    private final Map<Long, Contact> active = new LinkedHashMap<>();
    private BiPredicate<Integer, Integer> near = (x, z) -> false;
    private long serial;

    FrontBattle(SandboxSim sim) { this.sim = sim; }

    public static void attach(SandboxSim sim, BiPredicate<Integer, Integer> near) {
        sim.army.fronts.near = near;
    }

    public static List<View> active(SandboxSim sim) {
        FrontBattle owner = sim.army.fronts;
        List<View> views = new ArrayList<>();
        owner.active.forEach((id, entry) -> {
            View view = owner.view(id, entry);
            if (entry.matches(view) && sim.army.contactAllowed(view.attackerPolity(), view.defenderPolity())) {
                views.add(view);
            }
        });
        return views;
    }

    boolean engaged(int armyId) {
        for (Contact contact : active.values()) {
            Engagement e = contact.entry();
            if (e.army() == armyId || e.enemy() == armyId) return true;
        }
        return false;
    }

    boolean besieged(int cityId) {
        for (Contact contact : active.values()) if (contact.entry().city() == cityId) return true;
        return false;
    }

    boolean begin(Army a, Army b, City city, int x, int z) {
        if (engaged(a.id) || (city != null ? besieged(city.id) : engaged(b.id))) return true;
        int defense = city != null ? city.troops : b.strength;
        if (defense <= 0 || a.strength <= 0 || !near.test(x, z)) return false;
        int owner = city != null ? city.polityId : b.polityId;
        a.marching = false;
        if (b != null) b.marching = false;
        var entry = new Engagement(a.id, b == null ? 0 : b.id, city == null ? 0 : city.id,
                owner, x, z, a.strength, defense);
        active.put(++serial, new Contact(entry, a.polityId, a.strength, defense, 0, 0));
        return true;
    }

    private View view(long id, Contact contact) {
        Engagement e = contact.entry();
        Army a = sim.army(e.army());
        if (a == null || a.strength <= 0 || a.polityId != contact.attackerPolity() || a.polityId == e.owner()) return null;
        int count;
        if (e.city() > 0) {
            City city = sim.city(e.city());
            if (city == null || city.polityId != e.owner() || a.targetCityId != city.id || sim.relocating(city.id)) return null;
            count = city.troops;
        } else {
            Army b = sim.army(e.enemy());
            if (b == null || b.polityId != e.owner()) return null;
            count = b.strength;
        }
        if (count <= 0) return null;
        return new View(id, e.x(), e.z(), a.polityId, e.owner(), a.strength, count, e.city() > 0);
    }

    /** 先收本刻最后一击，再交还远景。停战、撤离及不可达时不凭空判胜负。 */
    public static void reconcile(SandboxSim sim, LongPredicate stalled) {
        FrontBattle owner = sim.army.fronts;
        for (long id : List.copyOf(owner.active.keySet())) {
            Contact contact = owner.active.get(id);
            if (contact == null) continue;
            Engagement e = contact.entry();
            View v = owner.view(id, contact);
            boolean nearby = v != null && owner.near.test(v.x(), v.z());
            boolean blocked = nearby && contact.matches(v) && stalled.test(id);
            if (v == null || blocked || !sim.army.contactAllowed(v.attackerPolity(), v.defenderPolity())) {
                owner.active.remove(id);
                sim.army.breakContact(e, contact.attackerPolity(), contact.lostA(), contact.lostB(), blocked);
            } else if (!nearby) {
                owner.active.remove(id);
                sim.army.resolveRemainder(e, contact.lostA(), contact.lostB());
            } else if (!contact.matches(v)) {
                // 调兵、灾害等改过兵额，废弃旧现场编号，拒绝按旧阵容提交的伤亡。
                owner.active.remove(id);
                owner.active.put(++owner.serial, contact.withSurvivors(v.attackers(), v.defenders(), 0, 0));
            }
        }
    }

    public static boolean report(SandboxSim sim, long id, int left, int right) {
        FrontBattle owner = sim.army.fronts;
        Contact contact = owner.active.get(id);
        if (contact == null) return false;
        View v = owner.view(id, contact);
        if (!contact.matches(v) || !sim.army.contactAllowed(v.attackerPolity(), v.defenderPolity())
                || left < 0 || right < 0 || left > v.attackers() || right > v.defenders()
                || left == v.attackers() && right == v.defenders()) return false;
        boolean ended = left == 0 || right == 0;
        int lostA = v.attackers() - left, lostB = v.defenders() - right;
        Contact updated = contact.withSurvivors(left, right, lostA, lostB);
        if (ended) owner.active.remove(id);
        else owner.active.put(id, updated);
        sim.army.applyContact(contact.entry(), lostA, lostB, updated.lostA(), updated.lostB(), ended);
        return true;
    }

    void withdraw(int armyId) {
        for (var entry : List.copyOf(active.entrySet())) {
            Contact contact = entry.getValue();
            Engagement e = contact.entry();
            if (armyId != e.army() && armyId != e.enemy()) continue;
            active.remove(entry.getKey());
            sim.army.breakContact(e, contact.attackerPolity(), contact.lostA(), contact.lostB(), false);
        }
    }

    List<Engagement> save() {
        List<Engagement> entries = new ArrayList<>();
        for (Contact contact : active.values()) {
            View view = view(0, contact);
            if (view == null) continue;
            Engagement e = contact.entry();
            // 存档的入场兵数 = 当前存活 + 已确认伤亡，兼容原有格式。
            entries.add(new Engagement(e.army(), e.enemy(), e.city(), e.owner(), e.x(), e.z(),
                    addCount(view.attackers(), contact.lostA()), addCount(view.defenders(), contact.lostB())));
        }
        return entries;
    }

    void restore(List<Engagement> entries) {
        clear();
        for (Engagement e : entries) {
            Army attacker = sim.army(e.army());
            if (attacker == null) continue;
            if ((e.enemy() > 0) == (e.city() > 0) || e.army() == e.enemy() || e.x() < 0 || e.z() < 0
                    || e.x() >= sim.size() || e.z() >= sim.size() || engaged(e.army())
                    || (e.city() > 0 ? besieged(e.city()) : engaged(e.enemy()))) continue;
            var contact = new Contact(e, attacker.polityId, attacker.strength, 0, 0, 0);
            View view = view(0, contact);
            if (view == null || view.attackers() > e.attack() || view.defenders() > e.defense()) continue;
            active.put(++serial, contact.withSurvivors(view.attackers(), view.defenders(),
                    e.attack() - view.attackers(), e.defense() - view.defenders()));
        }
    }

    void clear() { active.clear(); }

    static int addCount(int current, int extra) {
        return (int) Math.min(Integer.MAX_VALUE, (long) current + extra);
    }

    private record Contact(Engagement entry, int attackerPolity, int attackers, int defenders, int lostA, int lostB) {
        boolean matches(View view) {
            return view != null && attackers == view.attackers() && defenders == view.defenders();
        }

        Contact withSurvivors(int left, int right, int attackerLosses, int defenderLosses) {
            return new Contact(entry, attackerPolity, left, right,
                    addCount(lostA, attackerLosses), addCount(lostB, defenderLosses));
        }
    }
}
