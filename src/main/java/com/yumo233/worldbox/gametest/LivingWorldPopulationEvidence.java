package com.yumo233.worldbox.gametest;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.yumo233.worldbox.entity.ResidentDeaths;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.internal.ResidentSociety;
import org.slf4j.Logger;

/** 保存日结名册与正式事件中的人口证据，不改变模拟。 */
final class LivingWorldPopulationEvidence {
    private final Map<Integer, Person> people = new HashMap<>();
    private final Map<Integer, ResidentDeaths.Death> deaths = new HashMap<>();
    private final Map<String, Integer> deathCauses = new TreeMap<>();
    private final Map<Integer, Map<String, Integer>> deathCausesByCity = new TreeMap<>();
    private final Set<Integer> unresolvedDepartures = new HashSet<>();
    private final Map<Integer, Integer> movedOut = new TreeMap<>();
    private final Map<Integer, Integer> movedIn = new TreeMap<>();
    private int births;
    private int relocations;
    private int resettlements;

    void resident(long day, Resident resident) {
        Person person = people.computeIfAbsent(resident.id, id -> {
            boolean observedBirth = resident.parentA > 0 && resident.parentB > 0 && resident.bornDay == day;
            if (observedBirth) births++;
            return new Person(resident, day, observedBirth);
        });
        if (person.city != resident.cityId) {
            movedOut.merge(person.city, 1, Integer::sum);
            movedIn.merge(resident.cityId, 1, Integer::sum);
            person.city = resident.cityId;
        }
        person.lastSeen = day;
        unresolvedDepartures.remove(resident.id);
        if (day > resident.bornDay && !resident.childAt(day) && resident.job != ResidentJob.NONE) {
            person.adultJob = resident.job;
            int skilledTicks = ResidentSociety.workTicks(resident, resident.job, 8);
            if (skilledTicks < 8) person.training = new Training(day, resident.job, 8 - skilledTicks);
        }
    }

    void inTransit(long day, int residentId) {
        Person person = people.get(residentId);
        if (person != null) person.lastSeen = day;
        unresolvedDepartures.remove(residentId);
    }

    void departed(int residentId) {
        if (!deaths.containsKey(residentId)) unresolvedDepartures.add(residentId);
    }

    void work(long day, CivicJob job) {
        if (job.worker <= 0) return;
        boolean underway = job.stage == CivicJob.Stage.WORKING && job.progress > 0;
        if (!underway && !(job.stage == CivicJob.Stage.RETURNING && job.hasCargo())) return;
        Person person = people.get(job.worker);
        if (person != null && person.lastSeen == day && person.city == job.cityId) {
            ResidentJob occupation = switch (job.kind) {
                case FARM -> ResidentJob.FARMER;
                case WOOD -> ResidentJob.WOODCUTTER;
                case ORE, STONE -> ResidentJob.MINER;
            };
            Training training = person.training;
            int saved = training != null && training.day() == day && training.job() == occupation
                    ? training.workTicksSavedPerEight() : 0;
            person.work = new Work(day, job.cityId, job.id, occupation, job.kind, job.stage, job.amount, saved);
            if (job.hasCargo() && saved > 0) person.trainedWorkWithCargo = person.work;
        }
    }

    void event(Logger logger, String group, long seed, SimEvent event) {
        if (event.kind() != SimEventKind.RESIDENT_RELOCATED && event.kind() != SimEventKind.RUIN_RESETTLED) return;
        if (event.kind() == SimEventKind.RESIDENT_RELOCATED) relocations++;
        else resettlements++;
        logger.info("[living-world] migration case={} seed={} day={} kind={} polity={} sourcePolity={} destination=({},{}) values={}",
                group, seed, event.day(), event.kind(), event.polityId(), event.otherPolityId(),
                event.x(), event.z(), java.util.Arrays.toString(event.params()));
    }

    void death(ResidentDeaths.Death death) {
        deaths.put(death.residentId(), death);
        unresolvedDepartures.remove(death.residentId());
        deathCauses.merge(death.canonicalCause(), 1, Integer::sum);
        deathCausesByCity.computeIfAbsent(death.cityId(), id -> new TreeMap<>())
                .merge(death.canonicalCause(), 1, Integer::sum);
    }

    void log(Logger logger, String group, long seed, long day, String at) {
        List<Person> family = List.of();
        int familyScore = -1;
        int lineages = 0;
        for (Person child : people.values()) {
            if (!child.observedBirth) continue;
            for (int parentId : child.parents) {
                Person parent = people.get(parentId);
                if (parent == null || !parent.observedBirth || parent.born >= child.born) continue;
                for (int ancestorId : parent.parents) {
                    Person ancestor = people.get(ancestorId);
                    if (ancestor == null || !ancestor.observedBirth || ancestor.born >= parent.born) continue;
                    lineages++;
                    List<Person> chain = List.of(ancestor, parent, child);
                    int score = chain.stream().mapToInt(member -> (deaths.containsKey(member.id) ? 4 : 0)
                            + (member.training != null ? 2 : 0) + (member.work != null ? 1 : 0)).sum();
                    if (score > familyScore || score == familyScore && child.id < family.getLast().id) {
                        family = chain;
                        familyScore = score;
                    }
                }
            }
        }
        Person skilledWorker = people.values().stream().filter(person -> person.trainedWorkWithCargo != null)
                .min(java.util.Comparator.comparingInt(person -> person.id)).orElse(null);
        logger.info("[living-world] population-evidence case={} seed={} day={} at={} observedBirths={} threeGenerationChains={} "
                        + "family={} observedCityMovesOut={} observedCityMovesIn={} relocationEvents={} resettlementEvents={} "
                        + "recordedDeathsByCause={} recordedDeathsByCityAndCause={} unresolvedDepartures={} skilledWorkerWithCargo={}",
                group, seed, day, at, births, lineages, family.stream().map(person -> describe(person, day)).toList(),
                movedOut, movedIn, relocations, resettlements, deathCauses, deathCausesByCity, unresolvedDepartures.size(),
                skilledWorker == null ? null : "#" + skilledWorker.id + " " + skilledWorker.trainedWorkWithCargo);
    }

    private String describe(Person person, long day) {
        ResidentDeaths.Death death = deaths.get(person.id);
        return "#" + person.id + " " + person.name + " born=" + person.born + " firstCity=" + person.firstCity
                + " parents=" + person.parents + " city=" + person.city + " lastSeen=" + person.lastSeen
                + " death=" + (death != null ? death.day() + "/" + death.canonicalCause()
                        : person.lastSeen == day ? "alive_at_sample" : "no_death_record")
                + " adultJob=" + person.adultJob + " training=" + person.training + " actualWork=" + person.work
                + " trainedWorkWithCargo=" + person.trainedWorkWithCargo;
    }

    private static final class Person {
        final int id, firstCity;
        final String name;
        final long born;
        final List<Integer> parents;
        final boolean observedBirth;
        int city;
        long lastSeen;
        ResidentJob adultJob = ResidentJob.NONE;
        Training training;
        Work work;
        Work trainedWorkWithCargo;

        Person(Resident resident, long day, boolean observedBirth) {
            id = resident.id;
            name = resident.name;
            born = resident.bornDay;
            firstCity = resident.cityId;
            city = resident.cityId;
            lastSeen = day;
            parents = List.of(resident.parentA, resident.parentB);
            this.observedBirth = observedBirth;
        }
    }

    private record Training(long day, ResidentJob job, int workTicksSavedPerEight) {}
    private record Work(long day, int city, int order, ResidentJob occupation, CivicJob.Kind kind, CivicJob.Stage stage,
                        int carried, int workTicksSavedPerEight) {}
}
