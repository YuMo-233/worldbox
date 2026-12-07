#!/usr/bin/env bash
# worldbox 专属：G167 像素门禁 + 画面稳定性 + 牌面像素统计。
# 被 .github/workflows/visual.yml 的薄壳通过 mc-ai-scaffold 的 reusable workflow
# （gate_script 输入）调用；环境由通用层备好：VB_SHOT_DIR / VB_OUT_DIR / VB_LIB_DIR。
# 只出数字、不判红绿（spike 期就是靠 exit 0 避免门禁码打断整步）。
# 云端判据口径见 GATES.md G258 与 docs/reports/visual-spike-cloud-runner.md。
mkdir -p "${VB_OUT_DIR}"
set +e
. "$VB_LIB_DIR/lib.sh"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' 'scipy==1.18.1' || echo '【警告】pip 装包有失败，继续'
: >${VB_OUT_DIR}/g167-gate.txt
: >${VB_OUT_DIR}/g167-summary.md
# 本机基线（同一场景、同一工具、同一组图）：
#   01 透视：exit=0，2 块牌 RECTANGLE 226x46 bbox[102,203,327,248] text=324
#                          CAPSULE   247x43 bbox[514,206,760,248] text=287  diff=26544
#   02 正交：exit=0，6 块牌 CAPSULE 202x55 + 5×RECTANGLE 185x50            diff=56492
run_gate() {
  local name="$1" on="$2" off="$3" role="$4" code out
  if [ ! -f "$on" ] || [ ! -f "$off" ]; then
    echo "== $name 缺对照组：$on / $off ==" >>${VB_OUT_DIR}/g167-gate.txt
    echo "| $name | $role | — | 缺图 | 跳过 |" >>${VB_OUT_DIR}/g167-summary.md
    return
  fi
  # 只跑一次：输出同时进汇总文本和逐图的 JSON（plate_stats.py 拿 JSON 里的 bbox 用）。
  out=$(python3 tools/g167_plate_shape.py "$on" --off "$off" --json 2>&1)
  code=$?
  printf '%s\n' "$out" >"${VB_OUT_DIR}/g167-$(basename "$on" .png).json"
  {
    echo "== $name =="
    printf '%s\n' "$out"
  } >>${VB_OUT_DIR}/g167-gate.txt
  echo "-> $name exit=$code" >>${VB_OUT_DIR}/g167-gate.txt
  local plates
  case "$code" in
    0) plates='PASS（与本机同为 GREEN）' ;;
    3) plates='RED：没找到名牌' ;;
    4) plates='RED：判不出形状 / 文字区为空' ;;
    *) plates="RED：退出码 $code" ;;
  esac
  echo "| $name | $role | $code | $plates |" >>${VB_OUT_DIR}/g167-summary.md
}
# 断言画面一律用「干净帧」（AUI 浮层全关）那一对：-clean 与 -clean-labels-off。
# 全量帧（-full）浮层全开，只进 artifact 给人眼观感，不进食门禁。
# 第 4 个参数是归类：01/05/06 是**云端像素门禁**（本机同为 GREEN）；02 记已知差异
# （正交帧在 llvmpipe 下会整块没画完，13% 纯黑，像素门禁不可靠）；09 记已知差异
# （判型对像素差异敏感）；02b/07/08 只是诊断，不作交付。
run_gate 01-透视 "$VB_SHOT_DIR/01-city-and-army-perspective-clean.png" \
                  "$VB_SHOT_DIR/01-city-and-army-perspective-clean-labels-off.png" 云端门禁
run_gate 02-正交 "$VB_SHOT_DIR/02-city-and-army-ortho-clean.png" \
                  "$VB_SHOT_DIR/02-city-and-army-ortho-clean-labels-off.png" 已知差异
# 02b 是 A/B 诊断：同一机位只关 hud（panel 留着）。它只用来把「事件日志」和
# 「选中面板」两层分开，**不作交付**——门禁不能靠拍之前关 HUD 过关。
run_gate 02b-正交只关hud "$VB_SHOT_DIR/02b-city-and-army-ortho-hudoff.png" \
                  "$VB_SHOT_DIR/02b-city-and-army-ortho-hudoff-labels-off.png" 诊断
run_gate 05-透视重拍 "$VB_SHOT_DIR/05-perspective-rewarm-clean.png" \
                  "$VB_SHOT_DIR/05-perspective-rewarm-clean-labels-off.png" 云端门禁
# 06 是 A/B 诊断（关掉像素风合成），不是交付画面：它 PASS 说明「牌本来画得出来，
# 是合成 pass 写坏深度才整块消失」，用来区分「云端渲染能力不足」和「我们自己的深度写入」。
run_gate 06-透视关像素风 "$VB_SHOT_DIR/06-perspective-pixeloff-clean.png" \
                  "$VB_SHOT_DIR/06-perspective-pixeloff-clean-labels-off.png" 云端门禁
# 07 / 08 是距离判别诊断：同一条视线拉近到约 139 格、约 41 格。
# 出现牌 = 远距离深度精度问题；仍为空 = 透视路径本身在 llvmpipe 下不出像素。
run_gate 07-透视中距 "$VB_SHOT_DIR/07-perspective-mid.png" \
                  "$VB_SHOT_DIR/07-perspective-mid-labels-off.png" 诊断
run_gate 08-透视近距 "$VB_SHOT_DIR/08-perspective-near.png" \
                  "$VB_SHOT_DIR/08-perspective-near-labels-off.png" 诊断
# 09 是「贴地低机位」：相机 y≈90、俯仰 8°，牌压在山脊/地面上。
# 旧行为的遮挡剔除会把这些牌整块丢掉，新行为只按可读尺寸剔 → 牌照样画出来。
run_gate 09-贴地低机位 "$VB_SHOT_DIR/09-perspective-groundlevel-clean.png" \
                  "$VB_SHOT_DIR/09-perspective-groundlevel-clean-labels-off.png" 已知差异
cat ${VB_OUT_DIR}/g167-gate.txt
# 画面稳定性：每个干净帧都有一段 3 s 连拍（-clean vs -clean-dup，中间不发任何指令）。
# 这两个数字是 G167 能不能用的**前提**：连拍两帧自己就差很多的话，牌开/牌关的差分
# 掩膜会被背景噪声撑满，门禁读数（牌数、blob 大小、文字区亮像素）全是噪声的函数，
# 不能当渲染差异的证据。--expect 只作参考不判红。
: >${VB_OUT_DIR}/frame-stability.txt
for base in 01-city-and-army-perspective 02-city-and-army-ortho \
            05-perspective-rewarm 06-perspective-pixeloff 09-perspective-groundlevel; do
  a="$VB_SHOT_DIR/${base}-clean.png"
  d="$VB_SHOT_DIR/${base}-clean-dup.png"
  b="$VB_SHOT_DIR/${base}-clean-labels-off.png"
  [ -f "$a" ] || continue
  {
    echo "== ${base} =="
    if [ -f "$d" ]; then
      echo "-- 同状态连拍（3 s 间隔，噪声底）"
      python3 "$VB_LIB_DIR/frame_diff.py" "$a" "$d"
    else
      echo "-- 同状态连拍：缺 -clean-dup.png"
    fi
    if [ -f "$b" ]; then
      echo "-- 牌开 vs 牌关（门禁真正吃的差分）"
      python3 "$VB_LIB_DIR/frame_diff.py" "$a" "$b"
    fi
  } >>${VB_OUT_DIR}/frame-stability.txt 2>&1
done
cat ${VB_OUT_DIR}/frame-stability.txt
{
  echo '### 画面稳定性（同状态连拍是噪声底，门禁差分应明显大于它）'
  echo '```'
  cat ${VB_OUT_DIR}/frame-stability.txt
  echo '```'
} >>"$GITHUB_STEP_SUMMARY"
# 牌面像素统计（只出数字）：同一块牌在 HUD 开 / 关两组里的亮度、RGB、亮像素数。
# 用来区分「整块被上层半透明的东西压暗」（比值处处一致）和「牌本身画成半透明」
# （牌体比值低、背景比值高）。不改 png_stats.py 的输出格式，本步独立写文件。
: >${VB_OUT_DIR}/plate-stats.txt
for base in 01-city-and-army-perspective-clean 02-city-and-army-ortho-clean \
            02b-city-and-army-ortho-hudoff 05-perspective-rewarm-clean \
            06-perspective-pixeloff-clean 09-perspective-groundlevel-clean; do
  on="$VB_SHOT_DIR/${base}.png"
  off="$VB_SHOT_DIR/${base}-labels-off.png"
  json="${VB_OUT_DIR}/g167-${base}.json"
  if [ -f "$on" ] && [ -f "$off" ] && [ -f "$json" ]; then
    {
      echo "== 牌面像素 ${base} =="
      python3 "$VB_LIB_DIR/plate_stats.py" --on "$on" --off "$off" --g167 "$json"
    } >>${VB_OUT_DIR}/plate-stats.txt 2>&1
  else
    echo "== 牌面像素 ${base}：缺图或缺 G167 报告，跳过 ==" >>${VB_OUT_DIR}/plate-stats.txt
  fi
done
cat ${VB_OUT_DIR}/plate-stats.txt
{
  echo '### 牌面像素统计（诊断，只出数字）'
  echo '```'
  cat ${VB_OUT_DIR}/plate-stats.txt
  echo '```'
} >>"$GITHUB_STEP_SUMMARY"
{
  echo '### 二级判据 G167（云端像素门禁 = 01/05/06 三组透视；02/09 记已知差异）'
  echo '| 图 | 归类 | 云端退出码 | 结论 |'
  echo '|---|---|---|---|'
  cat ${VB_OUT_DIR}/g167-summary.md
  echo
  echo '```'
  cat ${VB_OUT_DIR}/g167-gate.txt
  echo '```'
} >>"$GITHUB_STEP_SUMMARY"
exit 0
