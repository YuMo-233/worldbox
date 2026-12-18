#!/usr/bin/env python3
"""Item 372 P4 云端场景：同一机位拍「平静帧」「交战帧」两张图（后期质感层）。

流程：等客户端 → 跑 g104 setup（造世界 + 两城 + 近景机位）→ 近景机位拍平静帧
→ 宣战（若未宣）→ 攻方出兵 → 逐天推进等到打仗 → 每场仗立刻连拍候选帧
→ 按「四角亮度提升」挑最接近冲击峰值的一张当交战帧（白色暗角只动边缘，脉冲每 300ms 一记，多拍几张取四角提升最大的）
→ 两张图 + 读数交给 post_fx_gate.py 判三条数值。
图只落盘不回看。
"""
import json
import os
import shutil
import subprocess
import sys
import time
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PORT = int(os.environ.get('VB_PORT', '25599'))
BASE = 'http://127.0.0.1:%d' % PORT
OUT = os.environ.get('VB_OUT_DIR', 'build/cloud-post-fx')
SHOT_DIR = os.environ.get('VB_SHOT_DIR', os.path.join(OUT, 'shots'))
LOG_PATH = os.environ.get('VB_RUN_LOG', 'run/client.log')
MAX_CANDIDATES = int(os.environ.get('POST_FX_CANDIDATES', '18'))

os.makedirs(SHOT_DIR, exist_ok=True)
os.environ['G104_SHOT_DIR'] = SHOT_DIR
os.environ['G104_LOG'] = LOG_PATH
sys.path.insert(0, os.path.join(ROOT, 'tools'))
sys.path.insert(0, os.path.join(ROOT, 'ci', 'visual', 'scenario', 'worldbox'))


def log(msg, *args):
    print('[%s] %s' % (time.strftime('%H:%M:%S'), msg % args if args else msg), flush=True)


def http(path, body=None, raw=False, timeout=120):
    data = None if body is None else json.dumps(body).encode('utf-8')
    req = urllib.request.Request(BASE + path, data=data, method='GET' if body is None else 'POST',
                                 headers={'Content-Type': 'application/json'})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        blob = resp.read()
    if raw:
        return blob
    return json.loads(blob.decode('utf-8', 'replace'))


def wait_client():
    ok = False
    for _ in range(90):
        try:
            h = http('/api/health')
            if h.get('client'):
                ok = True
                break
        except Exception:
            pass
        time.sleep(5)
    if not ok:
        raise SystemExit('等不到客户端（/api/health client=true，450s）')


def main():
    wait_client()
    log('客户端就位')

    log('== 1) g104 setup：造世界 + 两城 + 近景机位')
    env = dict(os.environ)
    env['G104_SHOT_DIR'] = SHOT_DIR
    env['G104_LOG'] = LOG_PATH
    rc = subprocess.call([sys.executable, os.path.join(ROOT, 'tools', 'g104_war_gates.py'),
                          'setup', '--port', str(PORT)], cwd=ROOT, env=env)
    state_path = os.path.join(SHOT_DIR, '_state.json')
    if not os.path.isfile(state_path):
        raise SystemExit('g104 setup 没写出 _state.json（rc=%s）' % rc)
    with open(state_path, encoding='utf-8') as fh:
        state = json.load(fh)

    import g104_war_gates as g
    from post_fx_gate import decode, frame_stats

    br = g.Bridge(PORT)
    cam = state['camera']['near']
    anchor = state['anchor']
    front = state['front']

    # 清 HUD/面板（照抄 iris 场景的做法）：/worldbox ui hud|panel off 是服务端指令，改完即推
    # 快照、客户端把 AUI 自绘的 HUD/面板拆掉；F1 只关原版 HUD，关不掉自绘顶栏/事件日志/面板
    # （所以之前「按了 F1 仍开着」，拍图带 HUD 噪声）。
    br.pcmd('worldbox ui hud off')
    br.pcmd('worldbox ui panel off')
    time.sleep(0.8)

    log('== 2) 近景机位拍平静帧')
    g.place_camera(br, cam, 'NEAR')
    # 命令回执（CommandReceipts，左下角那叠）不受 hud 总开关影响、也没有清除命令，
    # 只能等它按 CommandReceiptLines.LIFETIME_MILLIS（6s）自己淡出。tp/ui off 的回执
    # 最晚在 place_camera 时出生，等寿命走完再拍，平静帧四角才没有回执噪声。
    time.sleep(7.0)
    war_calm, rec_calm = br.view_war()
    calm_path = os.path.join(SHOT_DIR, 'postfx-calm.png')
    br.shot_to(calm_path)
    calm_stats = frame_stats(calm_path)
    log('平静帧：%s | 均值=%.2f 亮像素=%d 暗角比=%.4f', war_calm, calm_stats['mean_lum'],
        calm_stats['bright'], calm_stats['vignette_ratio'])

    # 诊断探针：后期链 PostProbe=1 时整帧吐纯品红。整幅变品红 ⇒ 后期输出确实上屏；
    # 没变品红 ⇒ 后期输出被后面画的东西盖掉了。探针拍完立刻关掉，不留在默认路径上。
    log('== 2.5) 诊断探针：PostProbe=1 整帧品红（判定后期输出有没有上屏）')
    br.cmd('/worldbox view fx probe on')
    time.sleep(0.6)
    probe_path = os.path.join(SHOT_DIR, 'postfx-probe-on.png')
    br.shot_to(probe_path)
    _pw, _ph, _pbpp, _prows = decode(probe_path)
    _n = max(1, _pw * _ph)
    _sr = _sg = _sb = 0
    for _row in _prows:
        for _x in range(_pw):
            _i = _x * _pbpp
            _sr += _row[_i]
            _sg += _row[_i + 1]
            _sb += _row[_i + 2]
    log('探针帧均值 RGB=(%d,%d,%d)（品红≈255,0,255；原画≈灰）',
        _sr // _n, _sg // _n, _sb // _n)
    br.cmd('/worldbox view fx probe off')
    time.sleep(0.5)

    log('== 3) 宣战 + 出兵')
    if rec_calm.get('wars', 0) == 0:
        br.pcmd('worldbox diplo send DECLARE_WAR %d' % anchor['pid'])
        br.speed0()
        for extra in (6, 1, 1, 1):
            br.tick(extra)
            _, rec = br.view_war()
            log('宣战 +%d 天后 wars=%s phase=%s', extra, rec.get('wars'), rec.get('phase'))
            if rec.get('wars', 0) >= 1:
                break
    br.pcmd('worldbox sim march 32')
    br.speed0()
    cities_now, _ = g.read_city_list(br)
    # 只有宣战方那一国的城能出兵（sim attack 要求两国已开战）；先看宣战国自己的城，再退到全部
    own = [c for c in cities_now if c.get('pid') == anchor.get('pid')]
    pool = own or cities_now
    log('宣战国 pid=%s 的城：%s', anchor.get('pid'),
        ', '.join('#%d 兵%d' % (c['cid'], c.get('troops', 0)) for c in pool))
    # 注意：view war 的 line 只在俯瞰段（OVERVIEW）才有读数，本场景在近景段，line 恒为 0，
    # 不能拿它当出兵成功判据；只要命令回执 ok 就往下推进，等 poll_battle 抓到仗。
    attacker = None
    last_res = None
    for c in sorted(pool, key=lambda c: -c.get('troops', 0)):
        if c['cid'] == front['cid'] or c.get('troops', 0) < 5:
            continue
        last_res = br.pcmd('worldbox sim attack %d %d' % (c['cid'], front['cid']))
        br.speed0()
        time.sleep(0.6)
        log('城 #%d 人口%d 兵%d 出兵回执：%s', c['cid'], c.get('pop', 0),
            c.get('troops', 0), json.dumps(last_res, ensure_ascii=False)[:200])
        if isinstance(last_res, dict) and last_res.get('ok'):
            attacker = c
            break
    if attacker is None:
        raise SystemExit('所有城都出不了兵，拍不了交战帧：%s' % json.dumps(last_res, ensure_ascii=False)[:300])
    log('攻方：城 #%d 兵%d → 前线城 #%d', attacker['cid'], attacker.get('troops', 0), front['cid'])

    log('== 4) 逐天推进，打仗就立刻连拍候选帧（闪白 300ms，取最亮的）')
    cands = []
    steps = 0
    for step in range(60):
        if len(cands) >= MAX_CANDIDATES:
            break
        br.tick(1)
        steps += 1
        hit = g.poll_battle(br, 3.0)
        if hit is None:
            if step % 5 == 0:
                log('第 %d 步：还没打起来', step)
            continue
        t0 = time.time()
        p = os.path.join(SHOT_DIR, 'cand-%02d.png' % len(cands))
        br.shot_to(p)
        stats = frame_stats(p)
        stats['after_ms'] = int((time.time() - t0) * 1000)
        stats['war'] = hit.get('raw', '')
        cands.append(stats)
        stats['corner_delta'] = round(stats['corner_avg'] - calm_stats['corner_avg'], 2)
        stats['center_delta'] = round(stats['center_avg'] - calm_stats['center_avg'], 2)
        stats['mean_delta'] = round(stats['mean_lum'] - calm_stats['mean_lum'], 2)
        log('候选 %d：均值差=%+.2f 四角差=%+.2f(%.1f%%) 中心差=%+.2f（%s）', len(cands) - 1,
            stats['mean_delta'], stats['corner_delta'],
            100.0 * stats['corner_delta'] / max(1e-6, calm_stats['corner_avg']),
            stats['center_delta'], stats['war'])
        if hit.get('captured', 0) > 0 and len(cands) >= 3:
            break

    if not cands:
        raise SystemExit('推进 %d 天一场仗都没打起来' % steps)
    best = max(cands, key=lambda s: (s.get('corner_delta', 0.0), s['mean_lum']))
    battle_path = os.path.join(SHOT_DIR, 'postfx-battle.png')
    shutil.copyfile(best['path'], battle_path)
    best = dict(best)
    best['path'] = battle_path
    log('交战帧选定：均值差 %+.2f 四角差 %+.2f 中心差 %+.2f',
        best.get('mean_delta', 0.0), best.get('corner_delta', 0.0), best.get('center_delta', 0.0))

    readings = {
        'same_camera': True,
        'camera': cam,
        'calm': {'path': calm_path, 'war': war_calm, 'stats': calm_stats},
        'battle': {'path': battle_path, 'war': best.get('war', ''), 'stats': best},
        'candidates': [{k: v for k, v in c.items() if k != 'path'} for c in cands],
        'steps': steps,
    }
    with open(os.path.join(SHOT_DIR, 'readings.json'), 'w', encoding='utf-8') as fh:
        json.dump(readings, fh, ensure_ascii=False, indent=2)
    log('readings.json 写好')

    br.close()
    return 0


if __name__ == '__main__':
    sys.exit(main())
