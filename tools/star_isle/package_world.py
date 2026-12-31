"""Package the finished island. Arguments are the world folder and the delivery folder."""
from pathlib import Path
from tempfile import TemporaryDirectory
import sys
import zipfile

import nbtlib
import numpy as np
from PIL import Image, ImageOps
from scipy.ndimage import label

import anvil
import island
import world


def validate(folder):
    data = nbtlib.load(folder / "level.dat")["Data"]
    assert data["DataVersion"] == 3955 and data["Version"]["Name"] == "1.21.1"
    assert data["Player"]["Pos"] == anvil._entity_position(world.spawn)
    v, states, spawn = anvil.load(folder)
    assert spawn == world.spawn
    residents = []
    for file in (folder / "entities").glob("r.*.mca"):
        for chunk, root in anvil._read_region(file, *map(int, file.name.split(".")[1:3])):
            assert tuple(root["Position"]) == chunk
            for actor in root["Entities"]:
                assert actor["id"] == "minecraft:villager" and actor["NoAI"]
                residents.append(tuple(int(np.floor(i)) for i in actor["Pos"]))
    assert sorted(residents) == sorted(world.villagers)
    occupancy = np.array([s.split("[")[0] not in {"air", "water", "lava"} for s in states])
    paths, _ = label(occupancy[v[148]] & (v[149] == 0) & (v[150] == 0))
    start = paths[spawn[2]+224, spawn[0]+272]
    assert start
    island.land()
    targets = island.doors + [(7, 30), (-14, -9), (3, 112)]
    for x, z in targets:
        assert paths[z+224, x+272] == start, (x, z)
    for x, y, z in residents:
        assert occupancy[v[y+63,z+224,x+272]] and not v[y+64:y+66,z+224,x+272].any()
    for x, z, kind, turn in world.plots:
        def verify(a, y, c, block):
            actual = states[v[y+64, c+224, a+272]]
            expected = anvil._state_name(anvil._block_state(block))
            assert actual == expected, (a, y, c, actual, expected)
        import halls
        halls.build(verify, x, 84, z, kind, turn)
    print("Non-air blocks", np.count_nonzero(v), "residents", len(residents), "verified buildings", len(world.plots))


def package(folder, output, name="StarIsle"):
    archive = output / f"{name}-Java-1.21.1.zip"
    with TemporaryDirectory() as temp:
        icon = Path(temp) / "icon.png"
        with Image.open(output / "previews" / "cover.png") as cover:
            ImageOps.fit(cover, (64, 64), method=Image.Resampling.LANCZOS).save(icon)
        files = [folder / "level.dat", *sorted(folder.glob("region/r.*.mca")),
                 *sorted(folder.glob("entities/r.*.mca"))]
        with zipfile.ZipFile(archive, "x", compression=zipfile.ZIP_DEFLATED) as bundle:
            for file in files:
                bundle.write(file, name + "/" + file.relative_to(folder).as_posix())
            bundle.write(icon, name + "/icon.png")
        with zipfile.ZipFile(archive) as bundle:
            assert bundle.testzip() is None
            bundle.extractall(temp)
        unpacked = Path(temp) / name
        for file in files:
            assert file.read_bytes() == (unpacked / file.relative_to(folder)).read_bytes()
        validate(unpacked)
    print(archive, archive.stat().st_size)


if __name__ == "__main__":
    package(Path(sys.argv[1]), Path(sys.argv[2]), *sys.argv[3:])
