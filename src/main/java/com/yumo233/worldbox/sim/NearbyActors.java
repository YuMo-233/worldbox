package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.ResidentPlacement;
import java.util.HashMap;
import java.util.Map;

/** 单局、仅服务端。近景由原版实体报告脚下位置，日结只给方向，不再挪动同一个身体。 */
public final class NearbyActors {
    private static final double RESIDENT_RETURN_STEP = 2;

    private final TrialLifeState life;
    private final Map<Integer, Body> residents = new HashMap<>();
    private final Map<Integer, Body> creatures = new HashMap<>();
    private final Map<Integer, Double> reach = new HashMap<>();
    private long generation;
    private long residentSampleVersion;
    private long creaturePositionVersion;

    public NearbyActors() { this(null); }

    public NearbyActors(TrialLifeState life) { this.life = life; }

    private TrialLifeState.RefugeJourney refuge(City city) {
        return life == null || city == null ? null : life.refuge(city.id);
    }

    public long generation() { return generation; }
    public long residentSampleVersion() { return residentSampleVersion; }
    public long creaturePositionVersion() { return creaturePositionVersion; }

    /** 名册内容、居民水平坐标或行动变化后，服务端需重新取样。 */
    public void invalidateResidentSample() { residentSampleVersion++; }

    private static final class Body {
        final Object source;
        int owner;
        double x, z;
        double feet = Double.NaN;
        float yaw;
        SimControl.Point goal;
        ResidentActivity residentActivity = ResidentActivity.UNKNOWN;
        boolean itinerary;

        Body(Object source) { this.source = source; }

        boolean update(int id, double x, double z, float yaw) {
            if (id == 0 || (owner != 0 && owner != id) || !Double.isFinite(x) || !Double.isFinite(z)) return false;
            this.owner = id;
            this.x = x;
            this.z = z;
            if (Float.isFinite(yaw)) this.yaw = yaw;
            return true;
        }
    }

    public void clear() {
        generation++;
        residents.clear();
        creatures.clear();
        reach.clear();
    }

    public boolean trackResident(Resident resident, City city, int entityId, double x, double z, float yaw) {
        return trackResident(resident, city, entityId, x, Double.NaN, z, yaw);
    }

    public boolean trackResident(Resident resident, City city, int entityId, double x, double feet, double z, float yaw) {
        return trackResident(resident, city, entityId, x, feet, z, yaw, ResidentActivity.RESTING);
    }

    public boolean trackResident(Resident resident, City city, int entityId, double x, double feet, double z, float yaw,
                                 ResidentActivity activity) {
        if (city == null || resident.cityId != city.id) return false;
        Body body = residents.get(resident.id);
        boolean changed = body == null || body.source != resident || body.x != x || body.z != z
                || body.owner == 0 || body.residentActivity != activity;
        if (body == null || body.source != resident) {
            body = new Body(resident);
            if (!body.update(entityId, x, z, yaw)) return false;
            residents.put(resident.id, body);
        } else if (!body.update(entityId, x, z, yaw)) return false;
        body.feet = feet;
        body.residentActivity = activity;
        expand(city, body);
        if (changed) invalidateResidentSample();
        return true;
    }

    /** 推进没有实体真身的居民；激活实体仍有位置写权限。 */
    public boolean moveUnobservedResident(City city, Resident resident, double x, double feet, double z,
                                          ResidentActivity activity) {
        if (resident.cityId != city.id || !Double.isFinite(x) || !Double.isFinite(z)) return false;
        Body body = residents.get(resident.id);
        if (body != null && body.source == resident && body.owner != 0) return false;
        if (body == null || body.source != resident) {
            body = new Body(resident);
            residents.put(resident.id, body);
        }
        if (body.x != x || body.z != z) body.yaw = (float) Math.toDegrees(Math.atan2(body.x - x, z - body.z));
        body.x = x;
        body.z = z;
        body.feet = feet;
        body.residentActivity = activity;
        body.itinerary = true;
        expand(city, body);
        invalidateResidentSample();
        return true;
    }

    /** 读档时从在途账恢复脚位，供地图取样和随后激活的真身共用。 */
    public void restoreHuntCarrier(City city, Resident resident, CivicFood.HuntCargo cargo) {
        if (city == null || resident == null || cargo.owner() != city.polityId || cargo.worker() != resident.id
                || !Double.isFinite(cargo.lastY())) return;
        moveUnobservedResident(city, resident, cargo.lastX(), cargo.lastY(), cargo.lastZ(), ResidentActivity.CARRYING);
    }

    public void finishUnobservedMovement(Resident resident) {
        Body body = residents.get(resident.id);
        if (body != null && body.source == resident && body.itinerary) {
            body.itinerary = false;
            invalidateResidentSample();
        }
    }

    private void expand(City city, Body body) {
        double limit = residentReach(city);
        double dx = body.x - city.x, dz = body.z - city.z;
        if (dx * dx + dz * dz > limit * limit) reach.put(city.id, Math.ceil(Math.hypot(dx, dz)));
    }

    public double residentReach(City city) {
        Double radius = reach.get(city.id);
        return radius == null ? ResidentPlacement.MAX_OFFSET : radius;
    }

    public boolean hasResident(int id) {
        return residentEntityId(id) != 0;
    }

    public int residentEntityId(int id) {
        Body body = residents.get(id);
        return body == null ? 0 : body.owner;
    }

    public double residentX(City city, Resident resident) {
        var journey = refuge(city);
        if (journey != null) return ResidentPlacement.x(city.id, resident.id, journey.currentX() + 0.5, city.territoryRadius());
        Body body = residents.get(resident.id);
        return body != null && body.source == resident ? body.x
                : ResidentPlacement.x(city.id, resident.id, city.x, city.territoryRadius());
    }

    public double residentZ(City city, Resident resident) {
        var journey = refuge(city);
        if (journey != null) return ResidentPlacement.z(city.id, resident.id, journey.currentZ() + 0.5, city.territoryRadius());
        Body body = residents.get(resident.id);
        return body != null && body.source == resident ? body.z
                : ResidentPlacement.z(city.id, resident.id, city.z, city.territoryRadius());
    }

    /** 只在原地交接时沿用脚底高度。移动过的远景居民须重新找地面。 */
    public double residentFeet(Resident resident) {
        if (resident == null || life != null && life.refuge(resident.cityId) != null) return Double.NaN;
        Body body = residents.get(resident.id);
        return body != null && body.source == resident ? body.feet : Double.NaN;
    }

    public float facing(Resident resident, float fallback) {
        Body body = residents.get(resident.id);
        return body != null && body.source == resident ? body.yaw : fallback;
    }

    public void releaseResident(int id, int owner) {
        Body body = residents.get(id);
        if (body != null && body.owner == owner) {
            body.owner = 0;
            invalidateResidentSample();
        }
    }

    public ResidentActivity residentActivity(City city, Resident resident) {
        if (refuge(city) != null) return ResidentActivity.GOING_HOME;
        Body body = residents.get(resident.id);
        if (body == null || body.source != resident || city == null) return ResidentActivity.RESTING;
        if (body.owner != 0 || body.itinerary) return body.residentActivity;
        return distanceToResidentAnchor(city, resident, body) > RESIDENT_RETURN_STEP
                ? ResidentActivity.GOING_HOME : ResidentActivity.RESTING;
    }

    /** 脚下已无安全落位，下一次激活从名册位置重新找地面。 */
    public void forgetResidentPosition(int id, int owner) {
        Body body = residents.get(id);
        if (body != null && body.owner == owner) {
            residents.remove(id);
            invalidateResidentSample();
        }
    }

    private static double distanceToResidentAnchor(City city, Resident resident, Body body) {
        return Math.hypot(ResidentPlacement.x(city.id, resident.id, city.x, city.territoryRadius()) - body.x,
                ResidentPlacement.z(city.id, resident.id, city.z, city.territoryRadius()) - body.z);
    }

    /** 离场后的居民每模拟日最多走两格回家。暂停时从任何视角看都停在离场位置。 */
    public void advance(SimControl sim) {
        if (residents.isEmpty() && creatures.isEmpty() && reach.isEmpty()) return;
        reach.clear();
        residents.values().removeIf(body -> {
            Resident r = (Resident) body.source;
            City city = sim.city(r.cityId);
            if (city == null || sim.resident(r.id) != r) return true;
            var cargo = sim.civic().huntCargo(city.id);
            boolean carryingHunt = cargo != null && cargo.owner() == city.polityId && cargo.worker() == r.id;
            if (body.owner == 0 && !body.itinerary && sim.civic().worker(r.id) == null && !carryingHunt) {
                double dx = ResidentPlacement.x(city.id, r.id, city.x, city.territoryRadius()) - body.x;
                double dz = ResidentPlacement.z(city.id, r.id, city.z, city.territoryRadius()) - body.z;
                double distance = Math.hypot(dx, dz);
                if (distance <= RESIDENT_RETURN_STEP) return true;
                body.feet = Double.NaN;
                body.x += RESIDENT_RETURN_STEP * dx / distance;
                body.z += RESIDENT_RETURN_STEP * dz / distance;
                body.yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            }
            expand(city, body);
            return false;
        });
        creatures.values().removeIf(body -> {
            Creature c = (Creature) body.source;
            return sim.creatureById(c.id) != c || (body.owner == 0 && (c.x != body.x || c.z != body.z));
        });
    }

    public boolean trackCreature(Creature creature, int entityId, double x, double z, float yaw) {
        return trackCreature(creature, entityId, x, Double.NaN, z, yaw);
    }

    public boolean trackCreature(Creature creature, int entityId, double x, double feet, double z, float yaw) {
        Body body = creatures.get(creature.id);
        if (body == null || body.source != creature) {
            body = new Body(creature);
            if (!body.update(entityId, x, z, yaw)) return false;
            creatures.put(creature.id, body);
        } else if (!body.update(entityId, x, z, yaw)) return false;
        body.feet = feet;
        if (creature.x != x || creature.z != z) creaturePositionVersion++;
        creature.x = x;
        creature.z = z;
        return true;
    }

    /** 远景走过一步后，高度就不代表当前脚下的位置。 */
    public double creatureFeet(Creature creature) {
        Body body = creatures.get(creature.id);
        return body != null && body.source == creature && body.x == creature.x && body.z == creature.z
                ? body.feet : Double.NaN;
    }

    public boolean hasCreature(Creature creature) {
        Body body = creatures.get(creature.id);
        return body != null && body.source == creature && body.owner != 0;
    }

    public boolean steer(Creature creature, double x, double z) {
        Body body = creatures.get(creature.id);
        if (body == null || body.source != creature || body.owner == 0) return false;
        body.goal = new SimControl.Point(x, z);
        return true;
    }

    public SimControl.Point destination(Creature creature) {
        Body body = creatures.get(creature.id);
        return body != null && body.source == creature ? body.goal : null;
    }

    public void releaseCreature(int id, int owner) {
        Body body = creatures.get(id);
        if (body != null && body.owner == owner) {
            Creature creature = (Creature) body.source;
            if (creature.state == CreatureState.WANDER) creature.heading = Math.toRadians(body.yaw + 90.0);
            body.owner = 0;
            body.goal = null;
        }
    }
}
