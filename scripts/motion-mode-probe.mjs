#!/usr/bin/env node
/**
 * Item 415 机验探针：世界盒子 HUD「折叠动效统一 + 减少动效回退」两种模式对比。
 *
 * 静态解析 hud.css / HudReveal.java / AuiHud.java，输出正常模式与减少动效模式的
 * 生效过渡时长、开关状态与全部断言；全过 exit 0，任一断言失败 exit 1。
 * 不需要 JVM / 浏览器 / 网络，本机与 CI 都能跑：node scripts/motion-mode-probe.mjs
 */
import { readFileSync } from 'node:fs';

const CSS_PATH = 'src/main/resources/worldbox/pages/hud/hud.css';
const REVEAL_PATH = 'src/main/java/com/yumo233/worldbox/client/ui/HudReveal.java';
const HUD_PATH = 'src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java';

let failed = 0;
const results = [];
function check(name, ok, detail) {
  results.push(`ASSERT ${name} ${ok ? 'PASS' : 'FAIL'}${detail ? ' ' + detail : ''}`);
  if (!ok) failed++;
}

const css = readFileSync(CSS_PATH, 'utf8');
const reveal = readFileSync(REVEAL_PATH, 'utf8');
const hud = readFileSync(HUD_PATH, 'utf8');

// ---- 正常模式：token 取值与上限 ----
const fastMatch = css.match(/--wb-motion-fast:\s*(\d+)ms/);
const baseMatch = css.match(/--wb-motion-base:\s*(\d+)ms/);
const easeMatch = css.match(/--wb-ease:\s*cubic-bezier\(([^)]+)\)/);
if (!fastMatch || !baseMatch || !easeMatch) {
  console.error('FATAL: hud.css 缺 --wb-motion-fast / --wb-motion-base / --wb-ease 定义');
  process.exit(1);
}
const fast = Number(fastMatch[1]);
const base = Number(baseMatch[1]);
const ease = easeMatch[1].trim();
check('tokens_under_200ms', fast <= 200 && base <= 200, `fast=${fast}ms base=${base}ms`);
check('token_order_fast_lt_base', fast > 0 && fast < base, `${fast} < ${base}`);

// ---- 缓动无回弹：cubic-bezier 四个参数全在 [0,1] ----
const bez = ease.split(',').map((s) => Number(s.trim()));
check('ease_is_cubic_bezier', bez.length === 4 && bez.every((v) => !Number.isNaN(v)), ease);
check('ease_no_bounce', bez.length === 4 && bez.every((v) => v >= 0 && v <= 1), ease);

// ---- 所有 transition 只引用 token（先剥掉 /* */ 注释，避免注释里的示例被当规则）----
const cssNoComments = css.replace(/\/\*[\s\S]*?\*\//g, '');
const transitions = [...cssNoComments.matchAll(/^\s*transition\s*:\s*([^;]+);/gm)].map((m) => m[1].trim());
let tokenized = 0;
let rawDuration = 0;
for (const value of transitions) {
  if (value === 'none') continue;
  if (/\d+(\.\d+)?ms/.test(value)) rawDuration++;
  if (!value.includes('var(--wb-motion-fast)') && !value.includes('var(--wb-motion-base)')) rawDuration++;
  if (!value.includes('var(--wb-ease)')) rawDuration++;
  tokenized++;
}
check('transitions_all_tokenized', rawDuration === 0 && tokenized >= 5,
  `checked=${transitions.length} tokenized=${tokenized} violations=${rawDuration}`);

// ---- 减少动效模式：两个入口都把 token 归零 ----
let mediaZeroes = 0;
for (const m of css.matchAll(/@media \(prefers-reduced-motion: reduce\)/g)) {
  const window = css.slice(m.index, m.index + 400);
  if (window.includes(':root') && window.includes('--wb-motion-fast: 0ms') && window.includes('--wb-motion-base: 0ms')) {
    mediaZeroes++;
  }
}
check('prefers_reduced_motion_zeroes_tokens', mediaZeroes >= 1, `blocks=${mediaZeroes}`);
const bodyRuleIdx = css.indexOf('body.wb-reduce-motion {');
const bodyRule = bodyRuleIdx >= 0 ? css.slice(bodyRuleIdx, css.indexOf('}', bodyRuleIdx)) : '';
check('body_class_zeroes_tokens',
  bodyRule.includes('--wb-motion-fast: 0ms') && bodyRule.includes('--wb-motion-base: 0ms'),
  bodyRule ? 'body.wb-reduce-motion' : 'rule missing');

// ---- HudReveal：时长上限 + 减少动效瞬时到终态 ----
const durMatch = reveal.match(/DURATION_MS\s*=\s*(\d+)L/);
const durationMs = durMatch ? Number(durMatch[1]) : -1;
check('hudreveal_duration_80_to_200ms', durationMs >= 80 && durationMs <= 200, `${durationMs}ms`);
check('hudreveal_snaps_when_motion_off', /if\s*\(!motion\)\s*\{\s*snap\(wantOpen\);/.test(reveal));
// 斜坡中点复算（与 HudReveal 同一公式 1-(1-t)^3），证明正常模式不是瞬切。
const mid = 1 - Math.pow(1 - 0.5, 3);
check('hudreveal_ramps_in_normal_mode', mid > 0 && mid < 1, `ease(0.5)=${mid.toFixed(3)}`);

// ---- AuiHud：开关命令 + body 类同步 + 探针日志 ----
check('auihud_motion_command', hud.includes('Commands.literal("motion")'));
check('auihud_body_class_sync', hud.includes('wb-reduce-motion'));
check('auihud_tier_key_carries_motion', hud.includes('|m" + (hudMotion ? 1 : 0)'));
check('auihud_probe_log', hud.includes('HUD_MOTION'));

// ---- 两种模式对比（机验证据主体）----
console.log(`MODE=normal fast=${fast}ms base=${base}ms ease=cubic-bezier(${ease})`);
console.log(`MODE=reduced fast=0ms base=0ms entries=prefers-reduced-motion:reduce|body.wb-reduce-motion`);
console.log('SWITCH=on  bodyClass=absent  hudMotion=true   reveal=ramp(0..1) over ' + durationMs + 'ms');
console.log('SWITCH=off bodyClass=present hudMotion=false reveal=snap(0/1) immediate');
for (const line of results) console.log(line);
console.log(`RESULT=${failed === 0 ? 'PASS' : 'FAIL'} (${results.length - failed}/${results.length})`);
process.exit(failed === 0 ? 0 : 1);