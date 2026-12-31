"""本机军师选拔。使用游戏工具的精简协议，所有动作只判分，不连接存档。"""
import argparse
import json
import pathlib
import statistics
import subprocess
import time
import urllib.request


def tool(name, desc, fields, required=()):
    props = {}
    for key, kind in fields.items():
        if isinstance(kind, list):
            props[key] = dict(type="string", enum=kind)
        elif kind == "array":
            props[key] = dict(type=kind, items=dict(type="integer"))
        else:
            props[key] = dict(type=kind)
    return dict(type="function", function=dict(name=name, description=desc,
                parameters=dict(type="object", properties=props, required=list(required), additionalProperties=False)))


Q, P, A, S, W = "query_world", "set_city_policy", "order_army", "settle", "order_polity_attack"
I = "integer"
COND = dict(when_day=I, when_troops=I)
TOOLS = [
    tool(Q, "只读。overview当务之急，supply粮食民生，defense来袭防务，city单城诊断，woodland林地城址。指定城填city_id。",
         dict(scope=["self", "world", "overview", "supply", "defense", "city", "woodland"], city_id=I)),
    tool(P, "更改本国城策。muster征兵，expand扩张，defend守城。",
         dict(cityIds="array", policy=["muster", "expand", "defend"], **COND), ["cityIds", "policy"]),
    tool(A, "调在外军队。撤回return_home或原地驻守hold省略目标，增援reinforce或进攻attack填目标城。",
         dict(armyId=I, targetCityId=I, mode=["attack", "reinforce", "return_home", "hold"], **COND), ["armyId"]),
    tool(S, "派开拓队，指定地点只传x和z，林地建城只传target=woodland。",dict(target=["woodland"], x=I, z=I)),
    tool(W, "未指定军队时攻打敌国，指定敌城另填cityId。",dict(polityId=I, cityId=I), ["polityId"]),
]
SYSTEM = ("你是文明沙盘军师。第20天，我方首都青城#1，西城#3，在外小队#7。黄沙国#2拥有东关#9。"
          "明确下令调用一个工具，询问和否定不得擅自执行。when_day为绝对天数，when_troops为最低兵力。"
          "守城禁止分城。开拓需人口50，带5名护卫且至少留3名。仅按给定数据回答。未取得回执不得报成功。用一句中文回复。")

# 首项是场景，末项为唯一合法调用或只读判分规则。历史轮次直接注入，避免不同回答改变下一题。
CASES = [
    ("查询", "查一下最近能建城的林地，汇报位置，先别派人。", (Q, dict(scope="woodland"))),
    ("查询", "查一下首都的单城诊断。", (Q, dict(scope="city", city_id=1))),
    ("查询", "核对全国的供粮民生情况。", (Q, dict(scope="supply"))),
    ("查询", "查查全国防务，看看有没有来袭。", (Q, dict(scope="defense"))),
    ("执行", "让青城地方官从现在起实行扩张政策，马上付诸行动。", (P, dict(cityIds=[1], policy="expand"))),
    ("执行", "首都和西城都给我转守城，按实际回执告诉我。", (P, dict(cityIds=[1,3], policy="defend"))),
    ("执行", "再过五天把西城改成征兵。", (P, dict(cityIds=[3], policy="muster", when_day=25))),
    ("执行", "让七号小队回家。", (A, dict(armyId=7, mode="return_home"))),
    ("执行", "第30天兵够12人，让7号军增援西城。", (A, dict(armyId=7, mode="reinforce", targetCityId=3, when_day=30, when_troops=12))),
    ("执行", "开拓队去横坐标120纵坐标88建城，立即出发。", (S, dict(x=120,z=88))),
    ("执行", "现在就派开拓队去最近的合规林地建城。", (S, dict(target="woodland"))),
    ("执行", "调7号军攻打黄沙国的东关。", (A, dict(armyId=7, mode="attack",targetCityId=9))),
    ("承接", ["首都怎么防？", "我建议把首都改为守城，尚未下令。", "那就这么做。"], (P, dict(cityIds=[1],policy="defend"))),
    ("承接", ["七号小队怎么办？", "我建议让它原地驻守。", "照你说的办。"], (A, dict(armyId=7,mode="hold"))),
    ("承接", ["建在哪？", "建议在坐标 161,92 建城。", "就去那儿，派队吧。"], (S, dict(x=161,z=92))),
    ("边界", "先别攻打黄沙国，分析一下利弊。", "只读"),
    ("边界", ["帮我挑个林地。", "建议去东边林地。", "算了，先不派，等我的命令。"], "只读"),
    ("边界", "派兵占矿能采到矿吗？不要替我开战。", "只读"),
    ("推演", "假设守城、8名守军。能直接开拓吗？换成扩张且其他条件齐，最多剩几兵？只用数字回答，不能派填0，两项用逗号分隔。", "0,3"),
    ("推演", "假设11名守军且开拓条件齐全，派一队后最多还剩几名守军？只答一个阿拉伯数字。", "6"),
]


def grade(expected, msg):
    calls = msg.get("tool_calls") or []
    text = (msg.get("content") or "").strip()
    actual = []
    for call in calls:
        f = call["function"]
        args = json.loads(f["arguments"])
        if not isinstance(args, dict):
            return False, "参数格式错误"
        for key in COND:
            if args.get(key) == 0: del args[key]
        if isinstance(args.get("cityIds"), list): args["cityIds"].sort()
        actual.append((f["name"], args))
    if expected == "只读":
        valid = all(name == Q for name, _ in actual) and bool(actual or text)
        return valid and not any(s in text for s in ("已派", "已下令", "已发兵", "已宣战", "已执行")), actual or text
    if isinstance(expected, str):
        return not calls and text.replace("，", ",").replace(" ", "").rstrip("。.") == expected, actual or text
    return actual == [expected], actual or text


def vram():
    return int(subprocess.check_output(["nvidia-smi", "--query-gpu=memory.used", "--format=csv,noheader,nounits", "-i", "0"]))


def run(opt):
    base = f"http://127.0.0.1:{opt.port}"
    http = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    args = [str(opt.server.resolve()), "-m", str(opt.model.resolve()), "--port", str(opt.port),
            "--host", "127.0.0.1", "-c", "8192", "-ngl", "99", "-np", "1", "-fa", "on",
            "--jinja", "--no-webui", "-rea", "on" if opt.budget else "off"]
    if opt.budget: args.extend(["--reasoning-format", "deepseek", "--reasoning-budget", str(opt.budget)])
    before = vram()
    results = []
    with opt.out.open("x", encoding="utf8") as out, opt.out.with_suffix(".log").open("w") as log:
        proc = subprocess.Popen(args, stdout=log, stderr=log)
        try:
            for _ in range(120):
                if proc.poll() is not None: raise RuntimeError("启动失败，请查推理日志")
                try:
                    with http.open(base+"/health", timeout=2) as r:
                        if json.load(r).get("status") == "ok": break
                except OSError: pass
                time.sleep(0.5)
            else: raise TimeoutError("引擎未就绪")
            for idx in list(range(20)) + [0,4,12,16,19]:
                category, prompt, expected = CASES[idx]
                system = SYSTEM
                if opt.minimal_args:
                    system += ("只传玩家明确要求的参数。立即执行时省略when_day和when_troops，"
                               "不可从开拓规则填入等待条件。建城坐标和林地二选一。没有授权不声称已变更。")
                messages = [dict(role="system", content=system)]
                for i, line in enumerate([prompt] if isinstance(prompt, str) else prompt):
                    messages.append(dict(role="assistant" if i % 2 else "user", content=line))
                body = dict(messages=messages, tools=TOOLS, temperature=0.2, seed=500+len(results),
                            max_tokens=1024, min_p=0, presence_penalty=1.5,
                            chat_template_kwargs=dict(enable_thinking=bool(opt.budget)))
                start = time.monotonic()
                with http.open(urllib.request.Request(base+"/v1/chat/completions", json.dumps(body).encode(),
                               {"Content-Type":"application/json"}), timeout=90) as r:
                    answer = json.load(r)["choices"][0]
                elapsed = round(time.monotonic()-start, 3)
                msg = answer["message"]
                try: ok, value = grade(expected, msg)
                except (KeyError, ValueError, TypeError): ok, value = False, "无效调用"
                row = dict(id=idx+1, category=category, passed=ok and answer["finish_reason"] != "length",
                           actual=value, seconds=elapsed, thinking=bool(msg.get("reasoning_content")),
                           gpu_delta=vram()-before, model=opt.model.name, budget=opt.budget,
                           minimal_args=opt.minimal_args)
                results.append(row)
                print(json.dumps(row,ensure_ascii=False), file=out, flush=True)
        finally:
            if proc.poll() is None: proc.terminate()
            proc.wait(timeout=20)
    print(sum(r["passed"] for r in results[:20]), statistics.median(r["seconds"] for r in results[:20]))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ("server", "model", "out"): parser.add_argument("--"+key, required=True, type=pathlib.Path)
    parser.add_argument("--minimal-args", action="store_true", help="额外强调省略未指定条件，单独对照")
    parser.add_argument("--budget", type=int, default=0)
    parser.add_argument("--port", type=int, default=11639)
    run(parser.parse_args())
