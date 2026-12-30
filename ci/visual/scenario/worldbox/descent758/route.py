import math


MODES = ("time", "film")
SITES = ("dry", "water", "slope")
DOWN = (1,) * 10
UP = (-1,) * 11
# 每个样点触及两档。反向在迟滞带回头，要求相邻实际呈现的相机移动方向相反。
LEGS = (
    ("dry.first", DOWN), ("dry.rise", UP),
    ("water.new", DOWN), ("water.rise", UP),
    ("slope.new", DOWN), ("slope.rise", UP),
    ("slope.again", DOWN), ("slope.repeat", UP),
    ("slope.reverse", (1,) * 6 + (-1,) * 6),
)


def require(test, why):
    if not test:
        raise ValueError(why)


def pan(row, site):
    x, _, z = row["camera"]
    a, b = site[0] + .5 - x, site[1] + .5 - z
    yaw = math.radians(row["yaw"])
    scale = 2 * row["half"] / row["height"]
    dx = (a * math.cos(yaw) + b * math.sin(yaw)) / scale
    dy = (-a * math.sin(yaw) + b * math.cos(yaw)) * abs(math.sin(math.radians(row["pitch"]))) / scale
    return dx, dy


def aligned(row, site):
    x, _, z = row["camera"]
    return math.hypot(x - site[0] - .5, z - site[1] - .5) < .15


def stable(row, phase):
    return (row.get("world") == "worldbox:sandbox" and row["clean"] and row["clear"]
            and row["day"] == 6000 and not row["transition"] and row["phase"] == phase
            and abs(row["playerY"] - row["camera"][1]) < .01)
