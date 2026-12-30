#!/usr/bin/env bash
# 907 合成场景的定向 JUnit 诊断。正式 Visual 继续运行完整 build。
set -euo pipefail

scenario_dir=ci/visual/scenario/worldbox
scene="${GITHUB_REF_NAME#YuMo-233/field907-visual-diag/}"
gate="$scene-gate.sh"
prep=prep-yumoai.sh
minutes=45
case "$scene" in
    item373-strategic)
        tests=(advisor.RealmAlertTest client.ui.RoyalBulletinTest)
        ;;
    pixel-bands)
        tests=(client.pixel.PixelBandTest client.ui.OverviewTiltTest)
        ;;
    terrain-occlusion)
        tests=(far.VoxelTerrainWallTest client.render.TreeSiteStoreTest)
        ;;
    far-tint)
        tests=(far.VoxelFarColorsTest)
        ;;
    residents-paper)
        tests=(client.render.ResidentSpriteArtTest client.render.ResidentSkinTest)
        ;;
    item296)
        tests=(client.pixel.CreaturePixelLayerBuildTest)
        ;;
    war-visuals)
        tests=(client.pixel.WarArtGeometryTest client.pixel.WarTraceBookTest)
        gate=war-gate.sh
        minutes=60
        ;;
    god-panel)
        tests=(client.ui.GodPanelLayoutTest client.ui.GodIconAssetTest)
        prep=prep-godpanel.sh
        minutes=60
        ;;
    *) echo "未知诊断场景：$scene" >&2; exit 2 ;;
esac

build="assemble test"
classes=()
for test_class in "${tests[@]}"; do
    class="com.yumo233.worldbox.$test_class"
    src="src/test/java/${class//.//}.java"
    test -f "$src"
    classes+=("$class")
    build+=" --tests $class"
done

if [[ ${1:-} == plan ]]; then
    test -f "$scenario_dir/$scene.sh"
    test -f "$scenario_dir/$gate"
    test -f "$scenario_dir/$prep"
    printf '%s\n' "scene=$scene" "prep=$scenario_dir/$prep" "build=$build" "minutes=$minutes"
    exit 0
fi

# 工具层在失败时也会调用这里。保留原画面判据的退出码，并保存已经生成的测试证据。
gate_status=0
bash "$scenario_dir/$gate" || gate_status=$?
evidence_status=0
python3 - "$VB_OUT_DIR/junit" "${classes[@]}" <<'PY' || evidence_status=$?
import hashlib
import os
import shutil
import subprocess
import sys
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

destination = Path(sys.argv[1])
destination.mkdir(parents=True, exist_ok=True)
paths = [Path("build/libs/worldbox-1.0.0.jar")]
paths.extend(Path(f"build/test-results/test/TEST-{name}.xml") for name in sys.argv[2:])
errors = []
with (destination / "provenance.txt").open("w", encoding="utf-8") as receipt:
    for key in ("GITHUB_SHA", "GITHUB_RUN_ID", "GITHUB_RUN_ATTEMPT", "VB_SCENE", "VB_WORLD_SEED"):
        print(f"{key}={os.environ[key]}", file=receipt)
    print("worldbox_source_sha=07c482ffc70a8a530798d1ca8cfeb0c2e649b647", file=receipt)
    for label, repo, expected in (
        ("worldbox", ".", os.environ["GITHUB_SHA"]),
        ("yumoai", "yumoai-src", "753ef4a04a1f142910f2c17e9b7f419036f41c88"),
        ("scaffold", "ci-visual", "db19db3f90ac481b3ce3c981d06eaaa30b34b2b4"),
    ):
        result = subprocess.run(["git", "-C", repo, "rev-parse", "HEAD"], text=True, capture_output=True)
        actual = result.stdout.strip()
        print(f"{label}_checkout_sha={actual}", file=receipt)
        if result.returncode or actual != expected:
            errors.append(f"{label} 提交不匹配：{actual} != {expected}")
    for path in paths:
        if not path.is_file():
            errors.append(f"缺少 {path}")
            continue
        target = Path(shutil.copy2(path, destination))
        with target.open("rb") as handle:
            print(hashlib.file_digest(handle, "sha256").hexdigest(), target.name, file=receipt)
        if target.suffix == ".jar":
            with ZipFile(target) as archive:
                if "META-INF/neoforge.mods.toml" not in archive.namelist():
                    errors.append(f"{target.name} 缺 NeoForge 元数据")
        else:
            suite = ElementTree.parse(target).getroot()
            expected_name = target.stem.removeprefix("TEST-")
            count = int(suite.get("tests", "0"))
            if suite.get("name") != expected_name or count < 1 or len(suite.findall("testcase")) != count:
                errors.append(f"{target.name} 缺真实用例：{suite.attrib}")
            if any(suite.get(key) != "0" for key in ("failures", "errors", "skipped")):
                errors.append(f"{target.name} 存在失败、错误或跳过：{suite.attrib}")
            print(f"{expected_name}: {suite.attrib}")
if errors:
    raise SystemExit("\n".join(errors))
PY

if [[ $gate_status != 0 ]]; then
    exit "$gate_status"
fi
exit "$evidence_status"
