"""Read and write Java 1.21.1 overworlds as fixed-size YZX voxel arrays."""

from __future__ import annotations

import gzip
import io
import operator
import re
import shutil
import struct
import time
import uuid
import zlib
from collections import defaultdict
from collections.abc import Iterable, Iterator
from pathlib import Path

import nbtlib
import numpy as np
from nbtlib import Byte, Compound, Double, Float, Int, IntArray, List, Long, LongArray, Short, String

DATA_VERSION = 3955
SHAPE = (384, 448, 544)
Y_MIN, Z_MIN, X_MIN = -64, -224, -272
WORLD_NAME = "星槎 · 建木天阙"
BIOME = "minecraft:forest"
YAW, PITCH = 172.0, -23.0

SECTION_SIZE = 16
SECTION_VOLUME = 16**3
HEIGHT_SECTIONS, Z_CHUNKS, X_CHUNKS = (axis // SECTION_SIZE for axis in SHAPE)
Y_SECTION_MIN, Z_CHUNK_MIN, X_CHUNK_MIN = (axis // SECTION_SIZE for axis in (Y_MIN, Z_MIN, X_MIN))
SECTOR_SIZE = 4096
REGION_HEADER_SIZE = 2 * SECTOR_SIZE
REGION_WIDTH = 32
ZLIB_COMPRESSION = 2
EXTERNAL_PAYLOAD = 0x80

_BLOCK_STATE = re.compile(r"(?:minecraft:)?([a-z0-9_]+)(?:\[([^\[\]]+)\])?")
_PROPERTY = re.compile(r"([a-z0-9_]+)=([a-z0-9_]+)")
_REGION_NAME = re.compile(r"r\.(-?\d+)\.(-?\d+)\.mca")
_SPECIAL_BLOCK_SUFFIXES = (
    "_banner", "_bed", "_concrete_powder", "_shulker_box", "_sign", "_skull",
)
_SPECIAL_BLOCKS = frozenset({
    "anvil", "barrel", "beacon", "bee_nest", "beehive", "bell", "blast_furnace",
    "brewing_stand", "calibrated_sculk_sensor", "campfire", "chain_command_block",
    "chest", "chipped_anvil", "chiseled_bookshelf", "command_block", "comparator",
    "conduit", "crafter", "creeper_head", "creeper_wall_head", "damaged_anvil",
    "daylight_detector", "decorated_pot", "dispenser", "dragon_egg", "dragon_head",
    "dragon_wall_head", "dropper", "enchanting_table", "end_gateway", "end_portal",
    "ender_chest", "furnace", "gravel", "hopper", "jigsaw", "jukebox", "lectern",
    "moving_piston", "piglin_head", "piglin_wall_head", "player_head",
    "player_wall_head", "pointed_dripstone", "red_sand", "repeating_command_block",
    "sand", "scaffolding", "sculk_catalyst", "sculk_sensor", "sculk_shrieker",
    "shulker_box", "smoker", "soul_campfire", "spawner", "structure_block",
    "suspicious_gravel", "suspicious_sand", "trapped_chest", "trial_spawner",
    "vault", "zombie_head", "zombie_wall_head",
})
_VILLAGER_PROFESSIONS = ("librarian", "mason", "cartographer", "cleric", "fletcher")

Position = tuple[int, int, int]
ChunkPosition = tuple[int, int]


def _block_state(name: str) -> Compound:
    match = _BLOCK_STATE.fullmatch(name) if isinstance(name, str) else None
    if match is None:
        raise ValueError(f"Invalid Java block state: {name!r}")
    block, assignments = match.groups()
    if block in _SPECIAL_BLOCKS or block.endswith(_SPECIAL_BLOCK_SUFFIXES):
        raise ValueError(f"Block requires a block entity or is affected by gravity: {block}")

    properties = {}
    if assignments:
        for assignment in assignments.split(","):
            prop = _PROPERTY.fullmatch(assignment)
            if prop is None or prop[1] in properties:
                raise ValueError(f"Invalid Java block properties: {name!r}")
            properties[prop[1]] = String(prop[2])
    if block.endswith("_leaves"):
        properties["persistent"] = String("true")

    state = Compound({"Name": String(f"minecraft:{block}")})
    if properties:
        state["Properties"] = Compound(sorted(properties.items()))
    return state


def _state_name(state: Compound) -> str:
    name = str(state["Name"]).removeprefix("minecraft:")
    properties = state.get("Properties")
    if properties:
        assignments = ",".join(f"{key}={properties[key]}" for key in sorted(properties))
        return f"{name}[{assignments}]"
    return name


def _check_position(position: Iterable[int], label: str) -> Position:
    x, y, z = (operator.index(value) for value in position)
    height, depth, width = SHAPE
    if not (X_MIN <= x < X_MIN + width and Y_MIN <= y < Y_MIN + height and Z_MIN <= z < Z_MIN + depth):
        raise ValueError(f"{label} is outside the voxel volume: {(x, y, z)}")
    return x, y, z


def _chunk_position(position: Position) -> ChunkPosition:
    x, _, z = position
    return x // SECTION_SIZE, z // SECTION_SIZE


def _entity_position(position: Position) -> List[Double]:
    x, y, z = position
    return List[Double]([x + 0.5, y, z + 0.5])


def _dimension(kind: str, generator: Compound) -> Compound:
    return Compound({"type": String(f"minecraft:{kind}"), "generator": generator})


def _player(spawn: Position) -> Compound:
    return Compound({
        "Dimension": String("minecraft:overworld"),
        "Pos": _entity_position(spawn),
        "Motion": List[Double]([0, 0, 0]),
        "Rotation": List[Float]([YAW, PITCH]),
        "OnGround": Byte(1),
        "FallDistance": Float(0),
        "Air": Short(300),
        "Fire": Short(-20),
        "Health": Float(20),
        "foodLevel": Int(20),
        "foodSaturationLevel": Float(5),
        "playerGameType": Int(1),
        "previousPlayerGameType": Int(-1),
        "Inventory": List[Compound](),
        "EnderItems": List[Compound](),
        "SelectedItemSlot": Int(0),
        "abilities": Compound({
            "invulnerable": Byte(1), "flying": Byte(0), "mayfly": Byte(1),
            "instabuild": Byte(1), "mayBuild": Byte(1),
            "flySpeed": Float(0.05), "walkSpeed": Float(0.1),
        }),
    })


def _level(spawn: Position, timestamp: int) -> Compound:
    x, y, z = spawn
    flat = Compound({
        "type": String("minecraft:flat"),
        "settings": Compound({
            "biome": String(BIOME), "features": Byte(0), "lakes": Byte(0),
            "layers": List[Compound]([Compound({"height": Int(1), "block": String("minecraft:air")})]),
        }),
    })
    nether = Compound({
        "type": String("minecraft:noise"), "settings": String("minecraft:nether"),
        "biome_source": Compound({
            "type": String("minecraft:multi_noise"), "preset": String("minecraft:nether"),
        }),
    })
    end = Compound({
        "type": String("minecraft:noise"), "settings": String("minecraft:end"),
        "biome_source": Compound({"type": String("minecraft:the_end")}),
    })
    rules = {
        "disableRaids": "true", "doDaylightCycle": "false", "doFireTick": "false",
        "doInsomnia": "false", "doMobSpawning": "false", "doPatrolSpawning": "false",
        "doTraderSpawning": "false", "doWeatherCycle": "false", "mobGriefing": "false",
        "randomTickSpeed": "0", "spawnRadius": "0",
    }
    return Compound({"Data": Compound({
        "DataVersion": Int(DATA_VERSION),
        "version": Int(19133),
        "Version": Compound({
            "Name": String("1.21.1"), "Id": Int(DATA_VERSION),
            "Series": String("main"), "Snapshot": Byte(0),
        }),
        "LevelName": String(WORLD_NAME), "LastPlayed": Long(timestamp),
        "GameType": Int(1), "allowCommands": Byte(1), "hardcore": Byte(0),
        "Difficulty": Byte(0), "DifficultyLocked": Byte(1),
        "initialized": Byte(1),
        "SpawnX": Int(x), "SpawnY": Int(y), "SpawnZ": Int(z), "SpawnAngle": Float(YAW),
        "Time": Long(0), "DayTime": Long(9000),
        "clearWeatherTime": Int(2_147_483_647), "rainTime": Int(0), "thunderTime": Int(0),
        "raining": Byte(0), "thundering": Byte(0),
        "GameRules": Compound({key: String(value) for key, value in rules.items()}),
        "enabled_features": List[String](["minecraft:vanilla"]),
        "DataPacks": Compound({"Enabled": List[String](["vanilla"]), "Disabled": List[String]()}),
        "WorldGenSettings": Compound({
            "seed": Long(0), "generate_features": Byte(0), "bonus_chest": Byte(0),
            "dimensions": Compound({
                "minecraft:overworld": _dimension("overworld", flat),
                "minecraft:the_nether": _dimension("the_nether", nether),
                "minecraft:the_end": _dimension("the_end", end),
            }),
        }),
        "Player": _player(spawn),
    })})


def _villager(position: Position, index: int) -> Compound:
    profession = _VILLAGER_PROFESSIONS[index % len(_VILLAGER_PROFESSIONS)]
    return Compound({
        "id": String("minecraft:villager"),
        "UUID": IntArray(struct.unpack(">4i", uuid.uuid4().bytes)),
        "Pos": _entity_position(position),
        "Motion": List[Double]([0, 0, 0]),
        "Rotation": List[Float]([180, 0]),
        "OnGround": Byte(1), "NoGravity": Byte(1), "NoAI": Byte(1),
        "Invulnerable": Byte(1), "PersistenceRequired": Byte(1), "Silent": Byte(1),
        "Health": Float(20), "Age": Int(0), "Xp": Int(10),
        "VillagerData": Compound({
            "type": String("minecraft:plains"), "profession": String(f"minecraft:{profession}"),
            "level": Int(2),
        }),
    })


def _packed_bits(palette_size: int) -> int:
    return max(4, (palette_size - 1).bit_length())


def _pack_blocks(indices: np.ndarray, palette_size: int) -> LongArray:
    bits = _packed_bits(palette_size)
    per_word = 64 // bits
    shifts = np.arange(per_word, dtype=np.uint64) * bits
    padding = (-indices.size) % per_word
    values = np.pad(indices.astype(np.uint64), (0, padding)).reshape(-1, per_word)
    words = np.bitwise_or.reduce(values << shifts, axis=1)
    return LongArray(words.view(np.int64))


def _unpack_blocks(data: LongArray, palette_size: int) -> np.ndarray:
    bits = _packed_bits(palette_size)
    per_word = 64 // bits
    expected_words = (SECTION_VOLUME + per_word - 1) // per_word
    if len(data) != expected_words:
        raise ValueError(f"Expected {expected_words} packed block words, got {len(data)}")
    words = np.asarray(data, dtype=np.uint64)
    shifts = np.arange(per_word, dtype=np.uint64) * bits
    indices = ((words[:, None] >> shifts) & ((1 << bits) - 1)).ravel()[:SECTION_VOLUME]
    if indices.max() >= palette_size:
        raise ValueError("Packed block data refers to a missing palette entry")
    return indices


def _section(blocks: np.ndarray, palette: list[Compound], remap: np.ndarray) -> Compound:
    flat = remap[blocks.ravel()]
    if np.all(flat == flat[0]):
        return Compound({"palette": List[Compound]([palette[int(flat[0])]])})
    unique, indices = np.unique(flat, return_inverse=True)
    return Compound({
        "palette": List[Compound]([palette[int(index)] for index in unique]),
        "data": _pack_blocks(indices, len(unique)),
    })


def _terrain_chunk(
    chunk: ChunkPosition, vox: np.ndarray, palette: list[Compound],
    remap: np.ndarray, occupied: np.ndarray,
) -> Compound:
    cx, cz = chunk
    ix, iz = cx - X_CHUNK_MIN, cz - Z_CHUNK_MIN
    z0, x0 = iz * SECTION_SIZE, ix * SECTION_SIZE
    sections = List[Compound]()
    air = Compound({"palette": List[Compound]([palette[0]])})
    biomes = Compound({"palette": List[String]([BIOME])})
    for iy, has_blocks in enumerate(occupied[:, iz, ix]):
        states = air
        if has_blocks:
            y0 = iy * SECTION_SIZE
            blocks = vox[y0:y0 + SECTION_SIZE, z0:z0 + SECTION_SIZE, x0:x0 + SECTION_SIZE]
            states = _section(blocks, palette, remap)
        sections.append(Compound({
            "Y": Byte(iy + Y_SECTION_MIN), "block_states": states, "biomes": biomes,
        }))
    # Missing heightmaps and uninitialized light are recomputed by the vanilla chunk loader.
    return Compound({
        "DataVersion": Int(DATA_VERSION),
        "xPos": Int(cx), "yPos": Int(Y_SECTION_MIN), "zPos": Int(cz),
        "Status": String("minecraft:full"), "LastUpdate": Long(0), "InhabitedTime": Long(0),
        "isLightOn": Byte(0), "Heightmaps": Compound(), "sections": sections,
        "block_entities": List[Compound](), "block_ticks": List[Compound](),
        "fluid_ticks": List[Compound](), "PostProcessing": List[List[Short]](),
        "structures": Compound({"starts": Compound(), "References": Compound()}),
    })


def _nbt_bytes(root: Compound) -> bytes:
    stream = io.BytesIO()
    nbtlib.File(root).write(stream)
    return stream.getvalue()


def _region_groups(chunks: Iterable[ChunkPosition]) -> dict[ChunkPosition, list[ChunkPosition]]:
    groups = defaultdict(list)
    for cx, cz in sorted(chunks, key=lambda chunk: (chunk[1], chunk[0])):
        groups[cx // REGION_WIDTH, cz // REGION_WIDTH].append((cx, cz))
    return groups


def _write_region(
    path: Path, chunks: Iterable[tuple[ChunkPosition, Compound]], timestamp: int
) -> None:
    header = bytearray(REGION_HEADER_SIZE)
    sector = 2
    with path.open("xb") as stream:
        stream.write(header)
        for (cx, cz), root in chunks:
            slot = (cx % REGION_WIDTH) + (cz % REGION_WIDTH) * REGION_WIDTH
            compressed = zlib.compress(_nbt_bytes(root))
            sector_count = (len(compressed) + 5 + SECTOR_SIZE - 1) // SECTOR_SIZE
            if sector_count > 255:
                path.with_name(f"c.{cx}.{cz}.mcc").write_bytes(compressed)
                payload = struct.pack(">IB", 1, ZLIB_COMPRESSION | EXTERNAL_PAYLOAD)
                sector_count = 1
            else:
                payload = struct.pack(">IB", len(compressed) + 1, ZLIB_COMPRESSION) + compressed
            struct.pack_into(">I", header, slot * 4, (sector << 8) | sector_count)
            struct.pack_into(">I", header, SECTOR_SIZE + slot * 4, timestamp // 1000)
            stream.write(payload)
            stream.write(bytes(sector_count * SECTOR_SIZE - len(payload)))
            sector += sector_count
        stream.seek(0)
        stream.write(header)


def save(
    folder: Path, vox: np.ndarray, names: list[str], spawn: Position, villagers: Iterable[Position]
) -> None:
    """Create a new world in an absent or empty folder. Coordinates are (x, y, z)."""
    folder = Path(folder)
    if vox.shape != SHAPE or vox.dtype != np.uint16:
        raise ValueError(f"Expected a uint16 voxel array of shape {SHAPE}")
    if not 1 <= len(names) <= 65536 or names[0] != "air" or vox.max() >= len(names):
        raise ValueError("Voxel IDs must refer to a uint16 palette beginning with air")
    if folder.exists() and any(folder.iterdir()):
        raise FileExistsError(f"World folder must be empty: {folder}")

    palette = []
    canonical_ids = {}
    remap = np.empty(len(names), dtype=np.uint16)
    for index, name in enumerate(names):
        state = _block_state(name)
        block_id = canonical_ids.setdefault(_state_name(state), len(palette))
        if block_id == len(palette):
            palette.append(state)
        remap[index] = block_id
    spawn = _check_position(spawn, "Spawn")
    villagers_by_chunk = defaultdict(list)
    for index, position in enumerate(villagers):
        position = _check_position(position, "Villager")
        villagers_by_chunk[_chunk_position(position)].append(_villager(position, index))

    sections = vox.reshape(HEIGHT_SECTIONS, 16, Z_CHUNKS, 16, X_CHUNKS, 16)
    occupied = sections.any(axis=(1, 3, 5))
    chunks = {(int(ix) + X_CHUNK_MIN, int(iz) + Z_CHUNK_MIN) for iz, ix in np.argwhere(occupied.any(axis=0))}
    chunks.add(_chunk_position(spawn))
    chunks.update(villagers_by_chunk)
    timestamp = time.time_ns() // 1_000_000

    region = folder / "region"
    entities = folder / "entities"
    pending_level = folder / "level.dat.tmp"
    folder.mkdir(parents=True, exist_ok=True)
    region.mkdir()
    created_entities = False
    try:
        entities.mkdir()
        created_entities = True
        for (rx, rz), positions in _region_groups(chunks).items():
            terrain = ((chunk, _terrain_chunk(chunk, vox, palette, remap, occupied)) for chunk in positions)
            _write_region(region / f"r.{rx}.{rz}.mca", terrain, timestamp)
        for (rx, rz), positions in _region_groups(villagers_by_chunk).items():
            mobs = (
                (chunk, Compound({
                    "DataVersion": Int(DATA_VERSION), "Position": IntArray(chunk),
                    "Entities": List[Compound](villagers_by_chunk[chunk]),
                }))
                for chunk in positions
            )
            _write_region(entities / f"r.{rx}.{rz}.mca", mobs, timestamp)
        with pending_level.open("xb") as stream:
            stream.write(gzip.compress(_nbt_bytes(_level(spawn, timestamp)), mtime=0))
        pending_level.replace(folder / "level.dat")
    except BaseException:
        shutil.rmtree(region)
        if created_entities:
            shutil.rmtree(entities)
        pending_level.unlink(missing_ok=True)
        raise


def _read_region(path: Path, rx: int, rz: int) -> Iterator[tuple[ChunkPosition, nbtlib.File]]:
    cx0 = max(X_CHUNK_MIN, rx * REGION_WIDTH)
    cz0 = max(Z_CHUNK_MIN, rz * REGION_WIDTH)
    cx1 = min(X_CHUNK_MIN + X_CHUNKS, (rx + 1) * REGION_WIDTH)
    cz1 = min(Z_CHUNK_MIN + Z_CHUNKS, (rz + 1) * REGION_WIDTH)
    if cx0 >= cx1 or cz0 >= cz1:
        return

    with path.open("rb") as stream:
        file_size = stream.seek(0, io.SEEK_END)
        stream.seek(0)
        header = stream.read(REGION_HEADER_SIZE)
        if len(header) != REGION_HEADER_SIZE:
            raise ValueError(f"Truncated region header: {path}")
        for cz in range(cz0, cz1):
            for cx in range(cx0, cx1):
                slot = (cx % REGION_WIDTH) + (cz % REGION_WIDTH) * REGION_WIDTH
                location, = struct.unpack_from(">I", header, slot * 4)
                if not location:
                    continue
                start = (location >> 8) * SECTOR_SIZE
                allocation = (location & 0xFF) * SECTOR_SIZE
                if start < REGION_HEADER_SIZE or allocation == 0 or start + allocation > file_size:
                    raise ValueError(f"Invalid sector allocation for chunk {(cx, cz)} in {path}")
                stream.seek(start)
                length, compression = struct.unpack(">IB", stream.read(5))
                if not 1 <= length <= allocation - 4:
                    raise ValueError(f"Invalid chunk length for chunk {(cx, cz)} in {path}")
                if compression & EXTERNAL_PAYLOAD:
                    if length != 1:
                        raise ValueError(f"Invalid external chunk marker for chunk {(cx, cz)} in {path}")
                    data = path.with_name(f"c.{cx}.{cz}.mcc").read_bytes()
                    compression &= ~EXTERNAL_PAYLOAD
                else:
                    data = stream.read(length - 1)
                if compression == 1:
                    data = gzip.decompress(data)
                elif compression == ZLIB_COMPRESSION:
                    data = zlib.decompress(data)
                elif compression != 3:
                    raise ValueError(f"Unsupported Anvil compression {compression} in {path}")
                yield (cx, cz), nbtlib.File.parse(io.BytesIO(data))


def _load_chunk(
    vox: np.ndarray, names: list[str], ids: dict[str, int], chunk: ChunkPosition, root: Compound
) -> None:
    cx, cz = chunk
    if (int(root["xPos"]), int(root["zPos"])) != chunk:
        raise ValueError(f"Anvil header and NBT coordinates disagree for chunk {chunk}")
    z0, x0 = (cz - Z_CHUNK_MIN) * SECTION_SIZE, (cx - X_CHUNK_MIN) * SECTION_SIZE
    for section in root.get("sections", ()):
        y0 = int(section["Y"]) * SECTION_SIZE - Y_MIN
        states = section.get("block_states")
        if not 0 <= y0 < SHAPE[0] or states is None:
            continue
        palette = states["palette"]
        if not 1 <= len(palette) <= SECTION_VOLUME:
            raise ValueError(f"Invalid block palette length in chunk {chunk}")
        block_ids = []
        for entry in palette:
            name = _state_name(entry)
            idx = ids.get(name)
            if idx is None:
                idx = len(names)
                if idx > np.iinfo(np.uint16).max:
                    raise ValueError("The world contains more block states than a uint16 palette can hold")
                ids[name] = idx
                names.append(name)
            block_ids.append(idx)
        if len(palette) == 1:
            if block_ids[0] == 0:
                continue
            blocks = block_ids[0]
        else:
            indices = _unpack_blocks(states["data"], len(palette))
            blocks = np.asarray(block_ids, dtype=np.uint16)[indices].reshape((16, 16, 16))
        vox[y0:y0 + SECTION_SIZE, z0:z0 + SECTION_SIZE, x0:x0 + SECTION_SIZE] = blocks


def load(folder: Path) -> tuple[np.ndarray, list[str], Position]:
    """Read Java 1.21.1 terrain within SHAPE and return vox, palette, and world spawn."""
    folder = Path(folder)
    level = nbtlib.load(folder / "level.dat", gzipped=True)["Data"]
    if int(level["DataVersion"]) != DATA_VERSION:
        raise ValueError(f"Expected Java 1.21.1 DataVersion {DATA_VERSION}, got {level['DataVersion']}")
    spawn = int(level["SpawnX"]), int(level["SpawnY"]), int(level["SpawnZ"])
    vox = np.zeros(SHAPE, dtype=np.uint16)
    names = ["air"]
    ids = {"air": 0}
    for path in sorted((folder / "region").glob("r.*.*.mca")):
        match = _REGION_NAME.fullmatch(path.name)
        if match is None:
            continue
        rx, rz = map(int, match.groups())
        for chunk, root in _read_region(path, rx, rz):
            _load_chunk(vox, names, ids, chunk, root)
    return vox, names, spawn
