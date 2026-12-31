"""Silver river dragon for the underside of Star Isle. Coordinates are east, up, south."""

import numpy as np
from scipy.interpolate import CubicSpline
from scipy.spatial import cKDTree


_PALETTE = (
    None, "smooth_quartz", "quartz_block", "white_concrete", "calcite",
    "clay", "purpur_block", "light_blue_terracotta", "pearlescent_froglight",
    "sea_lantern", "prismarine_bricks", "waxed_oxidized_copper", "gold_block",
    "yellow_terracotta", "black_concrete", "blue_terracotta", "nether_wart_block",
    "warped_wart_block", "diamond_block",
)
(_, SNOW, IVORY, SILVER, PEARL, MIST, LILAC, SHADE, MOON, ICE, JADE, TEAL,
 GOLD, OCHRE, INK, INDIGO, RED, IRIS, AQUA) = range(len(_PALETTE))

# Chord controls run away from the head. The last two bends pass under the falls.
_SPINE = np.array([
    (-94, 6, 150, 10), (-111, 18, 131, 11), (-140, 35, 108, 11),
    (-166, 29, 82, 10), (-179, 2, 44, 9.5), (-165, -16, -6, 9),
    (-146, 9, -64, 9), (-119, 26, -98, 9.5), (-72, 12, -121, 9),
    (-12, -13, -138, 9), (50, -10, -132, 9), (109, 21, -108, 9.5),
    (153, 32, -74, 10), (175, 16, -29, 10), (175, -7, 22, 10),
    (160, -4, 58, 9), (132, 13, 86, 9), (100, 8, 105, 8.5),
    (69, -11, 117, 8), (31, -23, 120, 7.5), (-3, -17, 114, 7),
    (-34, 3, 104, 6), (-62, 6, 95, 5), (-87, -5, 88, 4),
    (-114, -24, 76, 2.8), (-132, -15, 65, 1.7),
], dtype=float)


def _spline(controls):
    steps = np.linalg.norm(np.diff(controls[:, :3], axis=0), axis=1)
    return CubicSpline(np.r_[0, steps.cumsum()], controls, bc_type="natural")


def _unit(a):
    return a / np.linalg.norm(a, axis=-1, keepdims=True)


def _frame(path, s):
    tangent = _unit(path(s, 1)[..., :3])
    side = _unit(np.cross(tangent, [0, 1, 0]))
    return tangent, side, np.cross(side, tangent)


class _Sculpture:
    # Extra margin makes out-of-bounds brush strokes detectable on export.
    low = np.array([-230, -80, -215])

    def __init__(self):
        self.blocks = np.zeros((461, 181, 431), np.uint8)

    def oval(self, position, radii, material, axes=None):
        """Solid ellipsoid, optionally in an orthonormal local frame (axes as rows)."""
        center = np.asarray(position) - self.low
        r = np.asarray(radii)
        pad = np.sqrt((r ** 2) @ (axes ** 2)) if axes is not None else r
        start = np.ceil(center - pad).astype(int)
        stop = np.floor(center + pad).astype(int) + 1
        box = tuple(map(slice, start, stop))
        x, y, z = (np.arange(a, b) - c for a, b, c in zip(start, stop, center))
        x, y = x[:, None, None], y[:, None]
        if axes is None:
            inside = x*x + y*y + z*z <= r*r
        else:
            inside = sum(((a*x + b*y + c*z)/d)**2 for (a, b, c), d in zip(axes, r)) <= 1
        self.blocks[box][inside] = material

    def stroke(self, material, *controls):
        """Spline brush. Each knot gives a 3D centre and a variable radius."""
        path = _spline(np.asarray(controls, dtype=float))
        length = path.x[-1]
        for x, y, z, radius in path(np.linspace(0, length, int(length * 2) + 2)):
            self.oval((x, y, z), max(1.0, radius), material)

    def emit(self, put, palette=_PALETTE):
        x, y, z = self.low.tolist()
        for i, plane in enumerate(self.blocks):
            j, k = plane.nonzero()
            for by, bz, mat in zip((j+y).tolist(), (k+z).tolist(), plane[j, k].tolist()):
                put(i + x, by, bz, palette[mat])


def _scales(model, path):
    """Project each voxel onto the spine so the scales follow the bends without seams."""
    s = np.linspace(0, path.x[-1], int(path.x[-1] * 2) + 1)
    knots = path(s)
    tree = cKDTree(knots[:, :3])
    tangent, side, up = _frame(path, s)
    # A coarse tube bounds the expensive nearest-point queries.
    for x, y, z, r in knots[::8]:
        model.oval((x, y, z), r + 2.5, SILVER)
    for start in range(0, len(model.blocks), 24):
        slab = model.blocks[start:start+24]
        indices = slab.nonzero()
        points = np.column_stack(indices) + model.low + [start, 0, 0]
        if not len(points):
            continue
        distance, near = tree.query(points)
        diff = points - knots[near, :3]
        dot = lambda axis: np.einsum("ij,ij->i", diff, axis[near])
        along = s[near] + dot(tangent)
        radius = knots[near, 3]
        angle = np.arctan2(dot(side), dot(up))
        height = np.cos(angle)
        # Alternating rows of overlapping, round-tipped scales with raised rims.
        row = angle * (6 / np.pi)
        band = np.floor(row + 0.5)
        across = (row - band) * 2
        step = along / 5.7 - band * 0.5 + 0.35 * across**2
        phase = step % 1
        seam = (phase < 0.135) | (np.abs(across) > 0.90)
        relief = np.where(seam, -0.08, 0.35 + 0.48 * phase - 0.32 * across**2)
        belly = height < -0.53
        scute = ((along + 2.5 * height) / 4.7) % 1
        relief[belly] = 0.55 * np.sin(scute[belly] * np.pi)
        base = np.where(height > 0.28, IVORY, SILVER)
        base[seam] = MIST
        base[(phase > 0.71) & ~seam] = SNOW
        base[(height < -0.1) & seam] = LILAC
        base[belly] = np.where(scute[belly] < 0.20, SHADE, MIST)
        base[(height < -0.84) & (scute > 0.27)] = SILVER
        # Paired luminous stripes with gilded accents on every fourth scale.
        stripe = np.abs(np.abs(row) - 2.02 + 0.14*np.cos(phase * 2*np.pi))
        base[stripe < 0.23] = JADE
        base[stripe < 0.125] = ICE
        base[(stripe < 0.20) & (step % 4 < 0.43)] = GOLD
        base[distance < radius - 1.8] = SILVER
        base[distance > radius + relief] = 0
        slab[indices] = base


def _crest(model, path):
    for i, s in enumerate(np.arange(19, path.x[-1] - 4, 8.5)):
        x, y, z, r = path(s)
        center = np.array([x, y, z])
        back, side, top = _frame(path, s)
        h = r * (0.50 + 0.24 * (i % 3 == 0) + 0.08 * np.sin(s / 18))
        bend = np.sin(s * 0.12) * 1.6

        def fin(u, v, w, width):
            p = center + back*u + top*(r + v*h) + side*w
            return (*p, width)

        model.stroke(TEAL, fin(-1, -0.2, 0, 2.8), fin(2, 0.27, 0, 2), fin(7, 0.63, bend, 1))
        model.stroke(AQUA if i % 3 else GOLD, fin(-2, 0, 0, 1.8),
                     fin(0.6, 0.63, bend/2, 1.55), fin(5, 1, bend, 1))
        model.oval(fin(-2, 0.10, 0, 0)[:3], 1.25, ICE)


def _head(model):
    # Head-local +z is the muzzle. Pitch down and yaw east of south.
    yaw, pitch = np.deg2rad([42, 12])
    right = np.array([np.cos(yaw), 0, -np.sin(yaw)])
    forward = np.array([np.sin(yaw)*np.cos(pitch), -np.sin(pitch), np.cos(yaw)*np.cos(pitch)])
    up = np.cross(forward, right)
    axes = np.stack((right, up, forward))
    center = np.array([-92, 5, 153])

    def point(x, y, z):
        return center + [x, y, z] @ axes

    def oval(mat, xyz, r):
        model.oval(point(*xyz), r, mat, axes)

    def brush(mat, *knots):
        model.stroke(mat, *((*point(x, y, z), w) for x, y, z, w in knots))

    oval(MIST, (0, -1, -2), (14.2, 12.5, 14))
    oval(SNOW, (0, 3, 0), (13.7, 11.6, 14))
    oval(IVORY, (0, 1, 10), (10.4, 8.6, 13))
    # Inner mouth, lower jaw, red tongue, upper jaw and nose leather.
    oval(INDIGO, (0, -5, 14), (9.5, 5.3, 11))
    oval(LILAC, (0, -10.5, 14), (8.5, 3.9, 15))
    oval(SILVER, (0, -11.3, 17), (8.2, 3.7, 13.4))
    oval(INDIGO, (0, -8.8, 19), (7.7, 1.65, 10.1))
    oval(RED, (0, -8.2, 20), (5.5, 1.5, 8.8))
    oval(SHADE, (0, -2, 18), (9.4, 3.7, 12.4))
    oval(SNOW, (0, 0, 18), (9.5, 4.8, 13))
    oval(PEARL, (0, 2.8, 25), (9.2, 4.3, 7))
    oval(TEAL, (0, 3.4, 29.4), (7.9, 3.25, 3.8))
    brush(IVORY, (0, -13, 23, 3.2), (0, -18, 19, 2.4), (0, -20, 10, 1.6), (0, -17, 4, 1))
    for sign in (-1, 1):
        def plume(mat, *knots):
            brush(mat, *((sign*x, y, z, w) for x, y, z, w in knots))

        # Flame-shaped cheek mane, pointed ears, and three chin tendrils.
        for i in range(5):
            level = 10 - 4.6*i
            drift = 11 - 5.6*i
            reach = 20 + 4*np.sin(i*1.6)
            plume(JADE if i % 2 == 0 else LILAC,
                  (9, level-1, 0, 4.5), (15, level-1, -5, 3.9),
                  (reach, level+drift*0.52-2, -13, 2.8), (reach+1, level+drift-1, -23, 1))
            plume(IVORY if i % 2 == 0 else SILVER,
                  (10, level, 2, 3.9), (16, level, -3, 3.5),
                  (reach+1, level+drift*0.52, -12, 2.3), (reach, level+drift+1, -23, 1))
        plume(MIST, (10, 7, -3, 4), (17, 13, -7, 3.3), (23, 19, -10, 1))
        plume(TEAL, (13, 8, -1, 1.8), (17, 13, -4.5, 1.8), (22, 18, -9, 1))
        plume(ICE, (5, -12, 22, 1.8), (6, -17, 18, 1.65), (8, -22, 12, 1.3), (7, -22, 6, 1))
        plume(SILVER, (7, -11, 16, 2.8), (11, -15, 11, 2.1), (12, -16, 1, 1.4), (9, -19, -4, 1))

        # Branching deer antlers with gilded bases, forks and tips.
        plume(OCHRE, (7, 10, -3, 4.6), (9, 16, -6, 3.8))
        plume(GOLD, (8, 13, -4, 4.3), (10, 17, -7, 3.7))
        plume(IVORY, (10, 17, -7, 3.1), (14, 24, -14, 2.85), (16, 27, -22, 2.35),
              (21, 38, -29, 1.85), (22, 48, -34, 1))
        plume(IVORY, (13, 22, -12, 2.6), (12, 33, -10, 2), (9, 41, -12, 1))
        plume(PEARL, (15, 26, -21, 2.4), (23, 27, -21, 1.9), (29, 32, -25, 1))
        plume(IVORY, (20, 36, -28, 1.8), (18, 41, -27, 1.3), (17, 45, -25, 1))
        plume(GOLD, (22, 46, -32, 1.5), (22, 51, -35, 1))
        plume(GOLD, (10, 39, -11, 1.5), (9, 43, -13, 1))
        plume(GOLD, (27, 30, -23, 1.45), (31, 33, -25, 1))

        # Eyes face diagonally out so both are visible in a three-quarter view.
        normal = _unit(0.63 * sign * right + 0.78 * forward)
        eye_axes = np.stack((np.cross(up, normal), up, normal))
        eye = point(9.7*sign, 4.7, 10.5)
        for depth, radius, mat in (
            (0, (6.6, 4.8, 3.4), INDIGO), (1.3, (5.9, 4, 2.9), GOLD),
            (2, (5, 3.65, 2.55), INK), (2.7, (4.1, 2.85, 2.3), IRIS),
            (3.4, (3.2, 2.45, 2), ICE), (4.25, (1.2, 2.5, 1.6), INK),
        ):
            model.oval(eye + depth * normal, radius, mat, eye_axes)
        model.oval(eye + 5.25*normal + 1.15*up - 0.85*right, 1, MOON)
        plume(TEAL, (4, 6.7, 14, 2.3), (9, 9.1, 13, 2.1), (15, 11, 9, 1.9), (20, 15, 5, 1))
        plume(SNOW, (4, 8, 14, 2), (9, 10.7, 13, 2.4), (16, 12.9, 9, 1.9), (23, 19, 3, 1))
        plume(ICE, (5, 9.5, 13, 1.3), (10, 13, 10, 1.65), (14, 17, 5, 1))
        plume(SILVER, (8, 0, 12, 1.8), (14, 1.1, 10, 2.1), (18, 4, 5, 1.9), (23, 6, -1, 1))

        # Paired nostrils, swept moustaches and interlocking canine teeth.
        oval(JADE, (4.5*sign, 4.6, 30.5), (3.8, 3.1, 3.25))
        oval(INK, (4.8*sign, 5.45, 32.5), (2.4, 1.9, 1.85))
        plume(IVORY, (6.8, -3, 23, 1.85), (6.9, -6, 23, 1.45), (6.3, -8, 22.5, 1))
        plume(SNOW, (6.4, -10, 27, 1.55), (6.4, -7, 27.6, 1.25), (6.2, -6, 27, 1))
        plume(GOLD, (7.7, 0, 26, 1.8), (11, 0.1, 28, 1.6), (14, 1, 28, 1.25))
        if sign < 0:
            plume(GOLD, (14, 0.8, 29, 1.25), (22, 3, 30, 1.25), (30, 5, 28, 1.1),
                  (42, 4, 19, 1), (50, 5, 7, 1), (53, 12, -3, 1), (50, 15, -12, 1))
        else:
            plume(GOLD, (14, 0.8, 28, 1.2), (19, 2.4, 24, 1.1), (26, 3, 15, 1),
                  (33, 6, 5, 1), (39, 13, -3, 1), (38, 17, -12, 1), (36, 16, -19, 1))
        plume(ICE, (9, -1.6, 24, 1.2), (15, -3.1, 22, 1.1), (21, -8, 16, 1),
              (27, -13, 11, 1), (28, -15, 1, 1), (26, -14, -6, 1))

    # Gilded brow plate with a moonstone centre.
    brush(GOLD, (0, 7, 14, 1), (0, 11, 10, 3.3), (0, 14.2, 4, 1))
    oval(AQUA, (0, 12.5, 11.4), (2.15, 2.75, 2.25))
    oval(ICE, (0, 13.4, 12), (1.25, 1.75, 2))


def _limbs(model):
    # Opposing pairs recoil at the elbow. Fingers spread across the camera plane.
    poses = [
        ((-139, 34, 109), (-165, 21, 118), (-155, 4, 137), (-162, 0, 144), -1),
        ((-124, 26, 118), (-110, 9, 97), (-92, 0, 106), (-86, 0, 115), 1),
        ((136, 12, 82), (154, -4, 98), (132, -18, 106), (122, -18, 115), -1),
        ((166, 0, 45), (156, -11, 26), (176, -16, 20), (183, -17, 26), 1),
    ]
    for shoulder, elbow, wrist, palm, turn in poses:
        model.stroke(MIST, (*shoulder, 7.2), (*elbow, 5), (*wrist, 3.5), (*palm, 4.3))
        a, b, c, d = np.asarray([shoulder, elbow, wrist, palm], float)
        model.stroke(IVORY, (*(a+[0, 2, 0]), 6.5), (*(b+[0, 1, 1]), 4.7),
                     (*(c+[0, 1, 1]), 3), (*(d+[0, 1, 0]), 4))
        model.stroke(TEAL, (*(a+[0, 3, 4]), 2.4), (*(b+[0, 1, 4]), 2), (*(c+[0, 1, 3]), 1.25))
        model.stroke(ICE, (*(b+[0, 2, 0]), 2.8), (*(b+[-6*turn, 6, 0]), 1.9),
                     (*(b+[-11*turn, 11, -4]), 1))
        model.oval(c, 4.5, GOLD)
        model.oval(c+[0, 1, 3.6], 1.95, ICE)
        for i in (-1, 0, 1):
            toe = d + [(5 + 6*i)*turn, -2 - 3*abs(i), 8 - 3*i*i]
            model.stroke(SNOW, (*(d + [3*i*turn, 0, 0]), 2.25),
                         (*(toe + [-turn, 1, -3]), 1.95), (*toe, 1.6))
            model.stroke(GOLD, (*toe, 1.6), (*(toe + [turn, -2, 2]), 1.25),
                         (*(toe + [0, -5, 2]), 1))
        thumb = d + [-6*turn, 1, 3]
        model.stroke(IVORY, (*d, 2.6), (*thumb, 2.1))
        model.stroke(GOLD, (*thumb, 1.7), (*(thumb + [-3*turn, -2, 2]), 1.3),
                     (*(thumb + [-3*turn, -4, 3]), 1))


def _tail(model):
    model.stroke(JADE, (-121, -22, 72, 2.7), (-139, -13, 63, 3.2),
                 (-144, -2, 59, 2.3), (-151, 1, 57, 1))
    model.stroke(IVORY, (-124, -22, 74, 2.25), (-138, -15, 66, 2.7),
                 (-149, -12, 60, 2.3), (-159, -4, 57, 1))
    model.stroke(ICE, (-125, -20, 72, 2), (-133, -11, 68, 2.15),
                 (-134, 0, 66, 1.4), (-139, 7, 62, 1))
    model.stroke(GOLD, (-132, -17, 68, 1.45), (-141, -11, 66, 1.5), (-145, -5, 64, 1))


def build(put):
    """Place the sculpture with one put(x, y, z, block) call per occupied voxel."""
    model = _Sculpture()
    path = _spline(_SPINE)
    _scales(model, path)
    _crest(model, path)
    _tail(model)
    _limbs(model)
    _head(model)
    model.emit(put)
