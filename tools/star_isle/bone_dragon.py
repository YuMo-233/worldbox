"""Convert a fresh StarIsle release into a separate skeletal dragon world.

python bone_dragon.py <unpacked StarIsle folder> <new world folder>
"""
from pathlib import Path
import sys

import nbtlib
import numpy as np
from scipy.interpolate import CubicSpline
from scipy.ndimage import binary_dilation, find_objects, label

import anvil
import dragon
import island
import world


MATERIALS = (None, "bone_block[axis=y]", "calcite", "smooth_sandstone",
             "dripstone_block", "smooth_quartz", "polished_basalt[axis=y]",
             "blackstone", "shroomlight", "ochre_froglight[axis=y]",
             "orange_concrete", "red_concrete", "magma_block")
AIR, BONE, CHALK, AGED, ROOT, FANG, ASH, VOID, FIRE, LIGHT, AMBER, RED, COAL = range(len(MATERIALS))


def route():
    # Local bends clear the stone spurs and pass outside the side waterfall.
    p = dragon._spline(dragon._SPINE)
    s = np.linspace(0, p.x[-1], 240)
    knots = p(s)
    for station, width, delta in ((88, 23, (-6, -2, 4)), (158, 41, (-22, 0, 0)),
                                   (270, 37, (-6, -2, 0)), (817, 33, (-6, 0, -6)),
                                   (1010, 39, (0, -9, 10))):
        knots[:, :3] += np.exp(-((s-station)/width)**2)[:, None] * np.array(delta)
    return CubicSpline(s, knots, bc_type="natural")


def backbone(model):
    # A narrow centrum joins the vertebrae. Each pair of ribs has its own moving
    # frame so even the turns have open gaps between successive arches.
    path = route()
    end = path.x[-1]
    for x, y, z, r in path(np.arange(0, end, .75)):
        model.oval((x, y, z), max(1.15, .235*r), ROOT)
    s = 14.
    pairs = 0
    while s < end:
        tangent, side, up = dragon._frame(path, s)
        center = path(s)[:3]
        k = path(s)[3] / 10
        roll = .22*np.sin(s/44) + .12*np.cos(s/27)
        cs, sn = np.cos(roll), np.sin(roll)
        side, up = cs*side + sn*up, cs*up - sn*side
        axes = np.stack((side, up, tangent))

        def pos(x, y, z):
            return center + k * (x*side + y*up + z*tangent)

        def arc(mat, *knots):
            model.stroke(mat, *((*pos(x, y, z), r*k) for x, y, z, r in knots))

        model.oval(center, np.maximum(1.5, k*np.array([4.3, 4.1, 4.4])), BONE, axes)
        model.oval(pos(0, 0, -2.35), np.maximum(1.2, k*np.array([4.7, 4.6, 1.65])), CHALK, axes)
        arc(AGED, (0, 2, 0, 3.2), (0, 7, 1, 2.45), (0, 12, 4, 1.35), (0, 14, 6, 1))
        arc(BONE, (0, 3, 0, 2), (0, 7, 1, 1.7), (0, 11, 3, 1.3))
        if k > .45:
            for a in (-1, 1):
                arc(CHALK, (a*2, 1, 0, 2.8), (a*6, 2, 1, 2.3), (a*9, 3, 3, 1.1))
        if s < end-112:
            length = min(1., (s+16)/85, (end-s-80)/130)
            for a in (-1, 1):
                # Rib heads, the bowed shaft and the narrow free tip never meet at a sternum.
                arc(AGED, (a*3, 0, 0, 2.6), (a*7, 0, 0, 2.35), (a*10, -1, 0, 1.85))
                arc(BONE, (a*7, 0, 0, 2.15), (a*12, -2, .5, 1.95),
                    (a*15, -8*length, 2, 1.85), (a*14, -16*length, 5, 1.6),
                    (a*10, -23*length, 8, 1.3), (a*5, -26*length, 11, 1))
            pairs += 1
        s += max(5.5, 10.9*k)
    print("Rib pairs", pairs)


def limbs(model):
    # Ball joints, split forearms, carpal bones and four articulated hooked digits.
    for shoulder, elbow, wrist, palm, sign in (
        ((-140, 35, 108), (-169, 19, 127), (-152, 3, 144), (-159, -1, 152), -1),
        ((-119, 23, 124), (-111, 6, 95), (-91, -6, 105), (-85, -8, 114), 1),
        ((128, 13, 82), (158, -4, 87), (158, -20, 113), (147, -22, 119), -1),
        ((167, -6, 45), (150, -15, 23), (174, -20, 17), (182, -21, 24), 1),
    ):
        a, b, c, d = np.array([shoulder, elbow, wrist, palm], float)
        for joint, r in zip((a, b, c, d), (5, 4, 3.1, 3.5)):
            model.oval(joint, r, AGED)
        model.stroke(BONE, (*a, 4), (*((a+b)/2), 2.2), (*b, 3.35))
        split = dragon._unit(np.cross(c-b, [0, 0, 1])) * 3.4
        for scale in (-1, 1):
            model.stroke(CHALK, (*b, 2.6), (*((b+c)/2 + scale*split), 1.55), (*c, 2.1))
        model.stroke(BONE, (*c, 2.4), (*d, 2.5))
        for i in (-2, -1, 0, 1):
            phalanx = d + [(4 + 6*i)*sign, 1-abs(i), 10-2*i*i]
            tip = phalanx + [(i+1)*sign, -4, 4]
            model.stroke(BONE, (*d, 2.2), (*((d+phalanx)/2), 1.3), (*phalanx, 1.9))
            model.stroke(AGED, (*phalanx, 1.6), (*tip, 1.3), (*(tip+[-sign, -4, -1]), 1))
            model.oval(phalanx, 1.8, CHALK)


def skull(model):
    yaw, pitch = np.deg2rad([33, 9])
    right = np.array([np.cos(yaw), 0, -np.sin(yaw)])
    forward = np.array([np.sin(yaw)*np.cos(pitch), -np.sin(pitch), np.cos(yaw)*np.cos(pitch)])
    axes = np.stack((right, np.cross(forward, right), forward))
    center = np.array([-92, 5, 153])

    def point(x, y, z):
        return center + [x, y, z] @ axes

    def oval(mat, xyz, r):
        model.oval(point(*xyz), r, mat, axes)

    def line(mat, *knots):
        model.stroke(mat, *((*point(x, y, z), w) for x, y, z, w in knots))

    # Hollow occiput and paired maxillae. The jaw is open all the way through.
    oval(AGED, (0, 2, -3), (16, 13, 16))
    oval(BONE, (0, 6, 0), (15.5, 12, 16))
    oval(AIR, (0, 3, -3), (12, 9, 12))
    oval(AIR, (0, -9, 11), (20, 7, 17))
    line(CHALK, (0, 16, -5, 2.7), (0, 16, 3, 3.1), (0, 11, 12, 3.6),
         (0, 7, 20, 3.1), (0, 5, 29, 1.65), (0, 2, 36, 1.45))
    for a in (-1, 1):
        def arc(mat, *points):
            line(mat, *((a*x, y, z, w) for x, y, z, w in points))

        # Horns sweep back from the cranium, tapering to bone points.
        arc(AGED, (10, 11, -3, 5), (17, 19, -10, 4), (23, 24, -23, 3.1),
            (28, 32, -31, 2.1), (31, 40, -29, 1))
        arc(BONE, (11, 14, -4, 3.5), (18, 21, -12, 3), (24, 26, -24, 2.2), (28, 32, -31, 1.5))
        arc(CHALK, (21, 22, -18, 2.8), (20, 28, -20, 2.1), (16, 35, -24, 1))
        arc(AGED, (12, 9, -7, 3.5), (17, 7, -7, 3.3), (24, 7, -13, 2.65), (33, 13, -24, 1))
        arc(BONE, (14, -2, -1, 3.4), (21, -3, -5, 2), (29, -1, -13, 1))
        oval(AIR, (a*15, 5, -5), (5, 5.2, 6))
        arc(BONE, (14, 0, -7, 3), (16, -2, 6, 3), (9, -1, 18, 2.8),
            (8, -1, 29, 2.2), (6, -.5, 36, 2.1), (0, 0, 38, 2))
        arc(AGED, (4, 9, 14, 3), (7, 5, 20, 2.6), (9, 1, 24, 1.8))
        arc(BONE, (5, 6, 17, 2), (5, 4, 25, 1.75), (8, 2, 31, 1.65))
        oval(AIR, (a*4.3, 2.7, 33), (2.55, 4.2, 4.8))
        # A beveled orbit with a dark inner wall surrounds a free flame, no iris.
        oval(ASH, (a*10.4, 6.4, 8.3), (8.35, 7.6, 6.8))
        oval(VOID, (a*10.4, 6.4, 9.2), (7.95, 7.1, 6.8))
        oval(AIR, (a*11.4, 6.5, 12.6), (7.9, 7.1, 8.3))
        arc(CHALK, (3, 10, 13, 2.25), (9, 14, 10, 2.6), (16, 15, 5, 2.6), (22, 18, 0, 1))
        arc(BONE, (7, 0, 15, 1.75), (13, -.2, 11, 2), (17, 2, 7, 1.75), (17, 10, 3, 1.8))
        oval(COAL, (a*11, 5, 9), (3.3, 3.35, 3.1))
        arc(RED, (13, 5, 9, 1.75), (15, 8, 8, 1.3), (15, 10, 7, 1))
        arc(AMBER, (11, 5, 10, 2.95), (11, 8, 9, 2), (12, 11, 8, 1))
        oval(FIRE, (a*11.3, 5.5, 10.1), (2.65, 2.85, 2.6))
        oval(LIGHT, (a*11.35, 5, 11.6), (1.7, 1.9, 1.45))
        arc(AGED, (14, -4, -4, 3.6), (14, -10, -1, 2.8), (11, -15, 10, 2.65),
            (8, -19, 26, 2.2), (5, -20, 34, 2), (0, -20, 36, 2))
        arc(BONE, (14, -6, -2, 2.8), (13, -11, 6, 2), (9, -17, 21, 1.85), (6, -19, 32, 1.8))
        for x, z, h in ((10, 15, 5), (9, 20, 6), (8, 25, 5), (8, 30, 9), (6, 35, 7), (2, 37, 4)):
            arc(FANG, (x, -1, z, 1.85 if h > 6 else 1.45), (x, -h*.62, z, 1.35), (x-1, -h-1, z-1.6, 1))
        for x, z, y, h in ((11, 13, -15, 4), (9, 18, -17, 5), (8, 23, -18, 4),
                           (7, 28, -19, 5), (6, 33, -20, 8), (2, 35, -20, 5)):
            arc(FANG, (x, y, z, 1.6), (x, y+h*.65, z, 1.25), (x-.7, y+h, z-1, 1))


def skeleton():
    model = dragon._Sculpture()
    backbone(model)
    limbs(model)
    skull(model)
    # Cut one air cell around each flame, including the back of its socket.
    fire = model.blocks >= FIRE
    bounds = find_objects(fire.view(np.uint8), 1)[0]
    patch = model.blocks[tuple(slice(s.start-1, s.stop+1) for s in bounds)]
    hot = patch >= FIRE
    patch[binary_dilation(hot) & ~hot] = AIR
    parts, _ = label(model.blocks != AIR)
    sizes = np.bincount(parts.ravel())
    model.blocks[sizes[parts] < 6] = AIR
    solids = np.unique(parts[(model.blocks > AIR) & (model.blocks < FIRE)])
    flames = np.unique(parts[model.blocks >= FIRE])
    assert len(solids) == 1 and len(flames) == 2 and solids[0] not in flames
    print("Connected skeleton and two isolated flames", sizes[solids], sizes[flames])
    return model

def convert(source, dest):
    v, states, spawn = anvil.load(source)
    assert spawn == world.spawn
    lookup = {name: i for i, name in enumerate(states)}
    before = v.copy()

    def remove(x, y, z, mat):
        index = (y+64, z+224, x+272)
        if states[v[index]] != mat:
            raise ValueError(f"Not an unmodified dragon at {(x, y, z)}")
        v[index] = 0

    dragon.build(remove)
    changed = v != before
    # The old sculpture crossed terrain and falling water. Restore the original ground there.
    island.land()
    island.shards()
    for i in np.unique(world.vox[changed]):
        if not i:
            continue
        name = anvil._state_name(anvil._block_state(world.names[i]))
        idx = lookup.setdefault(name, len(lookup))
        v[changed & (world.vox == i)] = idx
    model = skeleton()

    def place(x, y, z, mat):
        assert -64 <= y < 320 and -224 <= z < 224 and -272 <= x < 272
        index = (y+64, z+224, x+272)
        assert not v[index], (x, y, z, list(lookup)[v[index]])
        v[index] = lookup.setdefault(mat, len(lookup))
        changed[index] = True

    model.emit(place, MATERIALS)
    palette = list(lookup)
    anvil.save(dest, v, palette, spawn, world.villagers)
    level = nbtlib.load(source / "level.dat")
    level["Data"]["LevelName"] = nbtlib.String("星槎 · 建木天阙｜骸骨之龙")
    level.save(dest / "level.dat", gzipped=True)
    for region in (source / "entities").glob("r.*.mca"):
        (dest / "entities" / region.name).write_bytes(region.read_bytes())
    exported, actual, _ = anvil.load(dest)
    ids = np.array([lookup[s] for s in actual], np.uint16)
    for old, new, result, mask in zip(before, v, exported, changed):
        assert np.array_equal(new, ids[result])
        assert np.array_equal(old[~mask], new[~mask])
    print("Verified all blocks outside the dragon and all exported states")


if __name__ == "__main__":
    convert(Path(sys.argv[1]), Path(sys.argv[2]))
