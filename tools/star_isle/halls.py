"""Star Isle timber buildings. Local +Z faces the entrance, +Y is up."""

from functools import lru_cache


_CARDINAL = ("north", "east", "south", "west")
_WOOD = "dark_oak_planks"
_BEAM = "stripped_dark_oak_log"
_RED = "mangrove_planks"
_JADE = "dark_prismarine"
_GOLD = "gold_block"
_WHITE = "smooth_quartz"
_LIGHT = "ochre_froglight"


@lru_cache(maxsize=512)
def _rotate(block, turn):
    if not turn or "[" not in block:
        return block
    name, properties = block[:-1].split("[")
    result = []
    for prop in properties.split(","):
        key, value = prop.split("=")
        if key in _CARDINAL:
            key = _CARDINAL[(_CARDINAL.index(key) + turn) % 4]
        if key == "facing" and value in _CARDINAL:
            value = _CARDINAL[(_CARDINAL.index(value) + turn) % 4]
        if key == "axis" and value in ("x", "z") and turn % 2:
            value = "z" if value == "x" else "x"
        result.append(f"{key}={value}")
    return name + "[" + ",".join(result) + "]"


def _stairs(material, facing, half="bottom"):
    return f"{material}_stairs[facing={facing},half={half},shape=straight,waterlogged=false]"


def _slab(material, half="bottom"):
    return f"{material}_slab[type={half},waterlogged=false]"


def _line(axis, material=_BEAM):
    return f"{material}[axis={axis}]"


def _edges(rx, rz, cx=0, cz=0):
    """Perimeter with outward unit normal, horizontal axis and bay offset."""
    for s in (-1, 1):
        for i in range(-rx, rx + 1):
            yield cx + i, cz + s * rz, 0, s, "x", i
        for i in range(1 - rz, rz):
            yield cx + s * rx, cz + i, s, 0, "z", i


class _House(dict):
    """Compose intersecting roofs and timber joints before emitting each voxel once."""

    def post(self, x, z, bottom, top, block=_BEAM):
        for y in range(bottom, top + 1):
            self[x, y, z] = block

    def deck(self, rx, rz, y, cx=0, cz=0, *, stone=False, clip=0):
        for dx in range(-rx, rx + 1):
            for dz in range(-rz, rz + 1):
                edge = min(rx - abs(dx), rz - abs(dz), rx + rz - abs(dx) - abs(dz) - clip)
                if edge < 0:
                    continue
                x, z = cx + dx, cz + dz
                if stone:
                    self.post(x, z, 1, y - 1, "stone_bricks")
                rim = "polished_andesite" if stone else _WOOD
                self[x, y, z] = rim if not edge else "spruce_planks"

    def entry(self, front, floor, width):
        for step in range(1, floor + 1):
            z = front + floor + 1 - step
            for x in range(-width, width + 1):
                self.post(x, z, 1, step - 1, "stone_bricks")
                if abs(x) == width:
                    self[x, step, z] = "chiseled_stone_bricks"
                    self[x, step + 1, z] = _slab("polished_andesite")
                else:
                    self[x, step, z] = _stairs("stone_brick", "north")
        return front + floor + 1

    def lamp(self, x, top, z, *, red=True):
        self[x, top, z] = "chain[axis=y,waterlogged=false]"
        if red:
            self[x, top - 1, z] = "red_wool"
            top -= 1
        self[x, top - 1, z] = "lantern[hanging=true,waterlogged=false]"

    def rail(self, rx, rz, y, gap=0, cx=0, cz=0):
        for x, z, nx, nz, axis, offset in _edges(rx, rz, cx, cz):
            if nz == 1 and abs(x) < gap:
                continue
            if (x, y, z) in self:
                continue
            span = rx if axis == "x" else rz
            if abs(offset) == span or (nz == 1 and gap and abs(x) == gap):
                self[x, y, z] = _RED
                self[x, y + 1, z] = _slab("dark_oak")
            else:
                self[x, y, z] = _slab("mangrove", "top")

    def walls(self, rx, rz, floor, beam, cx=0, cz=0, *, door=2, red=False, head=1):
        """Recessed paper screens, projecting sills and open central portal."""
        for x, z, nx, nz, axis, i in _edges(rx, rz, cx, cz):
            span = rx if axis == "x" else rz
            front = nz == 1
            dist = abs(x) if front else abs(i)
            corner = abs(i) == span
            jamb = front and dist == door
            stud = dist % 4 == (door if front else 0) and span - abs(i) > 1
            # Fill to the sloping soffit. The roof cuts back the top of each panel.
            self.post(x, z, beam + 1, beam + head, _BEAM if corner or jamb or stud else _WHITE)
            self[x, beam, z] = _line(axis)
            self[x, beam - 1, z] = _RED if front and dist < door else _line(axis, "stripped_spruce_log")
            if front and dist < door:
                if not x:
                    self[x, beam - 1, z + 1] = _GOLD
                continue
            if corner or jamb or stud:
                self.post(x, z, floor + 1, beam - 1, "stripped_mangrove_log" if red else _BEAM)
                if jamb:
                    self[x, floor + 1, z + 1] = "chiseled_stone_bricks"
                    self.post(x, z + 1, floor + 2, beam - 2, _RED)
                    self[x, beam - 1, z + 1] = _JADE
                continue
            self[x, floor + 1, z] = _line(axis)
            self.post(x, z, floor + 2, beam - 2, _WHITE)
            if span - abs(i) > 1 or span <= 4:
                self.post(x, z, floor + 2, beam - 2, "white_stained_glass")
                self[x + nx, floor + 1, z + nz] = _slab("spruce", "top")
                if dist % 2 == 0:
                    self.post(x + nx, z + nz, floor + 2, beam - 2, "dark_oak_fence")

    def arcade(self, xs, zs, floor, eave, *, red=False):
        """Columns, cross beams and three steps of interlocking dougong."""
        for axis in ("x", "z"):
            run, cross = (xs, zs) if axis == "x" else (zs, xs)
            for side, s in ((cross[0], -1), (cross[-1], 1)):
                for i in range(run[0], run[-1] + 1):
                    x, z = (i, side) if axis == "x" else (side, i)
                    nx, nz = (0, s) if axis == "x" else (s, 0)
                    self[x, eave - 1, z] = _line(axis)
                    self[x + nx, eave - 1, z + nz] = _RED
                    if i not in run:
                        continue
                    self.post(x, z, floor + 1, eave - 3, "stripped_mangrove_log" if red else _BEAM)
                    self[x, floor + 1, z] = "chiseled_stone_bricks"
                    self[x, eave - 2, z] = _JADE
                    self[x + nx, eave - 2, z + nz] = _GOLD
                    self[x + 2 * nx, eave - 1, z + 2 * nz] = _line("z" if nx == 0 else "x")
                    for a in (-1, 1):
                        inward = ("west" if a > 0 else "east") if not nx else ("north" if a > 0 else "south")
                        self[x + a * abs(nz), eave - 2, z + a * abs(nx)] = _stairs("dark_oak", inward, "top")
                        self[x + nx + a * abs(nz), eave - 1, z + nz + a * abs(nx)] = _JADE

    def roof(self, rx, rz, eave, cx=0, cz=0, *, cut=None, gable=None, cross=False):
        """Half-block pitch, swept corners and raised hips. A cut leaves an upper storey."""
        def put(u, y, v, block):
            dx, dz = (v, u) if cross else (u, v)
            self[cx + dx, y, cz + dz] = block

        def rise(d):
            return round(0.52 * d + 0.07 * d * d)

        for u in range(-rx, rx + 1):
            for v in range(-rz, rz + 1):
                a, b = rx - abs(u), rz - abs(v)
                d = min(a, b)
                if cut is not None and d >= cut:
                    continue
                hip = a == b
                verge = gable is not None and a == gable and b > gable
                if gable is not None and a >= gable:
                    d = b
                    hip = hip and a <= gable
                sweep = (7, 5, 3, 2, 1, 1, 0)[min(6, max(a, b))]
                seam = (u if b < a or gable is not None and a >= gable else v) % 4 == 0
                h = rise(d) + sweep + int(hip or verge or (seam and d > 0))
                y = eave + h // 2
                tile = "dark_prismarine" if hip or verge else "deepslate_tile"
                if not d and not hip:
                    tile = "polished_blackstone_brick"
                cap = tile if tile == _JADE else tile + "s"
                if verge:
                    # White gable wall between the hip and the upper pitched roof.
                    for k in range(eave + rise(gable - 1) // 2, y - 1):
                        put(u, k, v, _BEAM if not v else _WHITE)
                put(u, y - 1, v, "deepslate_bricks" if d else _WOOD)
                put(u, y, v, cap if h % 2 else _slab(tile))
                if a == b == 0:
                    put(u, y, v, _slab("dark_prismarine"))
                    put(u, y - 1, v, _GOLD)
                    put(u, y - 2, v, _WOOD)
                elif a == b == 2:
                    put(u, y, v, _GOLD)
        if cut is not None:
            return
        peak = eave + (rise(rz) + 1) // 2
        end = rx - (gable if gable is not None else rz)
        for u in range(-end, end + 1):
            tip = end - abs(u)
            put(u, peak - 1, 0, "deepslate_tiles")
            put(u, peak, 0, _JADE)
            put(u, peak + 1, 0, _GOLD if tip == 0 else _slab("polished_blackstone_brick"))
            if not tip and end:
                s = 1 if u > 0 else -1
                put(u + s, peak + 1, 0, _JADE)
                put(u + s, peak + 2, 0, _slab("dark_prismarine"))
                put(u, peak + 2, 0, _slab("polished_blackstone_brick"))
        return peak

    def table(self, x, floor, z):
        self[x, floor + 1, z] = _slab("dark_oak", "top")
        for s in (-1, 1):
            self[x + s, floor + 1, z] = _stairs("spruce", "east" if s < 0 else "west", "top")
            self[x, floor + 1, z + s * 2] = _slab("mangrove")
        self[x, floor + 2, z] = "lantern[hanging=false,waterlogged=false]"

    def hall(self):
        self.deck(16, 12, 2, stone=True, clip=2)
        self.walls(12, 8, 2, 9, door=3, head=3)
        self.arcade((-15, -10, -5, 5, 10, 15), (-11, -6, 0, 6, 11), 2, 10, red=True)
        self.roof(19, 15, 10, cut=8)
        self.deck(11, 7, 14)
        self.walls(8, 4, 14, 20, head=4)
        self.arcade((-11, -6, -3, 3, 6, 11), (-7, -3, 3, 7), 14, 21)
        self.rail(11, 7, 15)
        self.roof(15, 11, 21, gable=6)
        for x in range(-7, 8):
            self[x, 20, 0] = _line("x")
        self.lamp(0, 19, 0, red=False)
        for s in (-1, 1):
            for x in (-15, -10, -5, 5, 10, 15):
                self.lamp(x, 7, s * 12)
            for x in (-11, -3, 3, 11):
                self.lamp(x, 18, s * 8)
            for x in (-6, 6):
                self.post(x, s * 4, 3, 13, "stripped_mangrove_log")
                self[x, 3, s * 4] = "chiseled_stone_bricks"
                self[x, 12, s * 4] = _GOLD
            for x in range(-11, 12):
                self[x, 13, s * 4] = _line("x")
            for x in (-4, 0, 4):
                self.lamp(x, 12, s * 4)
            self.table(s * 9, 2, 2)
            self.table(s * 4, 14, 0)
            for x in (-9, 9):
                for j in range(-2, 3):
                    self.post(x + j, s * 7, 3, 5, "bookshelf")
        # Twin-width stair behind the central dais, with standing room below the joists.
        for x in range(-6, 6):
            step = x + 9
            for z in (-2, -1):
                self[x, step - 1, z] = _WOOD
                self[x, step, z] = _stairs("dark_oak", "east")
                for k in range(step + 1, step + 4):
                    self.pop((x, k, z), None)
        for z in range(1, 12):
            for x in range(-2, 3):
                self[x, 3, z] = "yellow_carpet" if abs(x) == 2 else "red_carpet"
        for x in range(-3, 4):
            self[x, 3, 0] = _line("x")
            self[x, 4, 0] = _slab("mangrove")
        for x in (-3, 3):
            self[x, 4, 0] = _LIGHT
            self[x, 5, 0] = _slab("dark_prismarine")
        return self.entry(12, 2, 4)

    def residence(self):
        # Deep main range and a lower, perpendicular tea room to the east.
        self.deck(9, 8, 1, -2, -2, stone=True)
        self.deck(4, 5, 1, 8, 4, stone=True)
        self.walls(7, 5, 1, 7, -2, -2, head=2)
        self.arcade((-11, -7, -3, 3, 7), (-8, -4, 0, 5), 1, 8)
        self.roof(11, 8, 8, -2, -2, gable=4)
        self.walls(3, 4, 1, 6, 8, 4, door=0)
        self.roof(7, 5, 7, 8, 4, cross=True)
        for z in (1, 2):
            for x in range(4, 8):
                for y in range(2, 6):
                    self.pop((x, y, z), None)
        for x in (-11, -3, 3):
            self.lamp(x, 5, 6)
        self[8, 6, 9] = _line("z")
        self.lamp(8, 5, 9)
        self.table(8, 1, 5)
        self.table(0, 1, -2)
        for x in range(-8, -4):
            self.post(x, -6, 2, 4, "bookshelf")
            self[x, 2, -4] = _line("x", "stripped_spruce_log")
            self[x, 3, -4] = "white_carpet" if x == -8 else "cyan_carpet"
        for z in range(-6, 2):
            self[-4, 7, z] = _line("z")
        self.lamp(-4, 6, -2, red=False)
        return self.entry(6, 1, 3)

    def pavilion(self):
        self.deck(6, 6, 1, stone=True, clip=2)
        self.arcade((-5, -2, 2, 5), (-5, 0, 5), 1, 7, red=True)
        self.rail(5, 5, 2, gap=2)
        peak = self.roof(8, 8, 7)
        self[0, peak + 2, 0] = "lightning_rod[facing=up,powered=false,waterlogged=false]"
        for s in (-1, 1):
            for x in (-5, 5):
                self.lamp(x, 4, s * 6, red=False)
            for i in range(-4, 5):
                self[i, 6, s * 2] = _line("x")
            self.lamp(s * 2, 5, -2, red=False)
        self.table(0, 1, -1)
        return self.entry(6, 1, 2)

    def tower(self):
        self.deck(7, 7, 2, stone=True, clip=2)
        for level in range(5):
            y = 2 + 7 * level
            r = 6 - level
            if level:
                self.deck(r + 2, r + 2, y)
            self.walls(r, r, y, y + 5, door=min(2, r - 1), red=True, head=2 if level == 4 else 1)
            a = r + (2 if level else 1)
            span = (-a, -2, 2, a)
            self.arcade(span, span, y, y + 6, red=True)
            if level:
                self.rail(a, a, y + 1)
            peak = self.roof(r + 5, r + 5, y + 6, cut=4 if level < 4 else None)
            for s in (-1, 1):
                for x in (-a, a):
                    self.lamp(x, y + 3, s * (a + 1), red=False)
            for x in (-1, 1):
                self[x, y, 0] = _LIGHT
        # A continuous heart column carries both the ladder and the finial.
        self.post(0, 0, 3, peak - 1, "stripped_mangrove_log")
        self.post(0, -1, 3, 32, "ladder[facing=north,waterlogged=false]")
        for i, block in enumerate((_GOLD, _JADE, _LIGHT, _GOLD, "lightning_rod[facing=up,powered=false,waterlogged=false]")):
            self[0, peak + 1 + i, 0] = block
        return self.entry(7, 2, 3)


def build(put, x, y, z, kind, turn):
    """Place a hall, residence, pavilion or pagoda and return its ground path (x,z).

    (x,y,z) is the centre of an already level, clear site. Doors face S,W,N,E
    for turns 0,1,2,3. Only occupied voxels above the ground are emitted.
    """
    house = _House()
    approach = (house.hall, house.residence, house.pavilion, house.tower)[kind]()
    turn %= 4
    c, s = ((1, 0), (0, 1), (-1, 0), (0, -1))[turn]
    for (u, h, v), block in house.items():
        put(x + c * u - s * v, y + h, z + s * u + c * v, _rotate(block, turn))
    return x - s * approach, z + c * approach
