package com.yumo233.worldbox.sim.internal;

import java.util.List;

import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;

/** 家庭传承和城内交往。师承、熟练度和习得的文化随个人迁徙。 */
public final class ResidentSociety {
    private static final int TRAIT_MASK = 7;
    private static final int TRADE_SHIFT = 9;
    private static final int RANK_SHIFT = 13;
    private static final int TURN_SHIFT = 15;
    private static final int DAY_SHIFT = 17;
    private static final long DAY_MASK = (1L << 46) - 1;
    private static final int MAX_RANK = 3;
    private static final int CONTACTS_PER_CITY = 8;
    private static final int PEER_CONTACT = 0x534F4349;

    private ResidentSociety() {}

    public record Culture(int language, int custom, int belief) {}

    public static Culture culture(Resident resident) {
        long code = resident.socialCode;
        if ((code & ((1 << TRADE_SHIFT) - 1)) == 0) {
            // 旧档按编号分批赋予方言，亲本编号和出身不随迁居改变。
            int family = resident.parentA > 0 ? resident.parentA
                    : resident.parentB > 0 ? resident.parentB : resident.id;
            return new Culture(1 + Math.floorMod((family - 1) / 16, TRAIT_MASK),
                    1 + Math.floorMod(Integer.rotateLeft(family * 0x9e3779b9, 9), TRAIT_MASK),
                    1 + Math.floorMod(Integer.rotateLeft(family * 0x9e3779b9, 19), TRAIT_MASK));
        }
        return new Culture((int) code & TRAIT_MASK, (int) (code >>> 3) & TRAIT_MASK,
                (int) (code >>> 6) & TRAIT_MASK);
    }

    public static ResidentJob vocation(Resident resident, int tier) {
        ResidentJob training = training(resident);
        return training.canTrainAt(tier) ? training : ResidentJob.vocation(resident.id, tier);
    }

    static void inherit(Resident child, Resident first, Resident second, int tier) {
        Resident speakingParent = (child.id & 1) == 0 ? first : second;
        Resident otherParent = speakingParent == first ? second : first;
        Culture household = culture(speakingParent);
        Culture other = culture(otherParent);
        Resident mentor = speakingParent.duty == ResidentDuty.CITIZEN ? speakingParent : otherParent;
        ResidentJob trade = mentor.duty == ResidentDuty.CITIZEN && Math.floorMod(child.id, 3) != 1
                ? vocation(mentor, tier) : ResidentJob.NONE;
        child.socialCode = encode(new Culture(household.language(), other.custom(), household.belief()),
                trade, trade == ResidentJob.NONE ? 0 : 1, 0, 0);
    }

    /** 名册已有随机访问顺序。每城每天轮换八个居民，至多各抽一个同城同伴。 */
    static void exchange(List<Resident> roster, int tier, long day) {
        int size = roster.size();
        if (size < 2) return;
        int start = (int) (Math.floorMod(day, (long) size) * CONTACTS_PER_CITY % size);
        long dayTag = (day & DAY_MASK) + 1;
        for (int i = 0; i < Math.min(size, CONTACTS_PER_CITY); i++) {
            int index = Math.floorMod((long) start + i, size);
            Resident learner = roster.get(index);
            if (learner.duty != ResidentDuty.CITIZEN || learner.hazardHealth <= 0
                    || learner.socialCode >>> DAY_SHIFT == dayTag) continue;
            int offset = 1 + Math.floorMod(SimRandom.bits(day, learner.id, PEER_CONTACT, 0), size - 1);
            Resident peer = roster.get(Math.floorMod((long) index + offset, size));
            if (peer.duty != ResidentDuty.CITIZEN || peer.hazardHealth <= 0) continue;
            learnFrom(learner, peer, tier, day, dayTag);
        }
    }

    private static void learnFrom(Resident learner, Resident peer, int tier, long day, long dayTag) {
        Culture own = culture(learner);
        Culture shared = culture(peer);
        boolean family = parentOf(peer, learner) || parentOf(learner, peer)
                || hasParent(peer, learner.parentA) || hasParent(peer, learner.parentB);
        boolean understands = own.language() == shared.language();
        boolean sharedCustom = own.custom() == shared.custom();
        boolean sharedBelief = own.belief() == shared.belief();
        boolean growing = learner.childAt(day);
        // 按实际接触次数轮换话题，间隔多日才轮到的人也能接触三种文化。
        int topic = learner.socialCode >>> DAY_SHIFT == 0 ? Math.floorMod(day + learner.id, 3)
                : (int) (learner.socialCode >>> TURN_SHIFT) & 3;
        Culture learned = switch (topic) {
            case 0 -> growing || family || sharedCustom && sharedBelief
                    ? new Culture(shared.language(), own.custom(), own.belief()) : own;
            case 1 -> understands || family
                    ? new Culture(own.language(), shared.custom(), own.belief()) : own;
            default -> family || understands && sharedCustom
                    ? new Culture(own.language(), own.custom(), shared.belief()) : own;
        };

        ResidentJob trade = training(learner);
        int rank = rank(learner);
        if (!peer.childAt(day) && (family || understands && (sharedCustom || sharedBelief))) {
            ResidentJob offered = vocation(peer, tier);
            if (trade == ResidentJob.NONE && growing && learner.ageAt(day) >= Resident.CHILD_DAYS / 3) {
                trade = offered;
                rank = 1;
            } else if (trade == offered && rank < MAX_RANK) {
                rank++;
            }
        }
        learner.socialCode = encode(learned, trade, rank, (topic + 1) % 3, dayTag);
    }

    /** 熟练者更快完成同样的操作，产量和物资扣减仍由实际工单负责。 */
    public static int workTicks(Resident resident, ResidentJob job, int ticks) {
        if (resident == null || resident.duty != ResidentDuty.CITIZEN || resident.job == ResidentJob.CHILD
                || job == ResidentJob.NONE || job != training(resident) || ticks <= 1) return ticks;
        return Math.max(1, ticks - (int) ((long) ticks * rank(resident) / 8));
    }

    private static boolean parentOf(Resident parent, Resident child) {
        return hasParent(child, parent.id);
    }

    private static boolean hasParent(Resident child, int id) {
        return id > 0 && (child.parentA == id || child.parentB == id);
    }

    private static ResidentJob training(Resident resident) {
        return ResidentJob.decode((int) (resident.socialCode >>> TRADE_SHIFT) & 15);
    }

    private static int rank(Resident resident) {
        return (int) (resident.socialCode >>> RANK_SHIFT) & MAX_RANK;
    }

    private static long encode(Culture culture, ResidentJob trade, int rank, int nextTopic, long dayTag) {
        return dayTag << DAY_SHIFT | (long) nextTopic << TURN_SHIFT | (long) rank << RANK_SHIFT
                | (long) trade.ordinal() << TRADE_SHIFT
                | culture.belief() << 6 | culture.custom() << 3 | culture.language();
    }
}
