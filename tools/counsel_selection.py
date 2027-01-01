"""本机军师选拔。使用精简基线或导出的游戏工具，所有动作只判分，不连接存档。"""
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
SCHEDULE_POLICY, SCHEDULE_ARMY = "schedule_city_policy", "schedule_army"
SETTLE_AT, SETTLE_WOODLAND, PREVIEW_COLONY = "settle_at_position", "settle_near_woodland", "preview_colony"
SPLIT_READ_ONLY = frozenset((Q, "query_polity", "read_mail", "list_alliances", PREVIEW_COLONY))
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
SYSTEM_CONTEXT = ("你是文明沙盘军师。第20天，我方首都青城#1，西城#3，在外小队#7。黄沙国#2拥有东关#9。"
                  "明确下令调用一个工具，询问和否定不得擅自执行。")
SYSTEM_RULES = ("守城禁止分城。开拓需人口50，带5名护卫且至少留3名。"
                "仅按给定数据回答。未取得回执不得报成功。用一句中文回复。")
SYSTEM = SYSTEM_CONTEXT + "when_day为绝对天数，when_troops为最低兵力。" + SYSTEM_RULES
SPLIT_SYSTEM = SYSTEM_CONTEXT + SYSTEM_RULES
MINIMAL_ARGS_START = "只传玩家明确要求的参数。"
MINIMAL_ARGS_END = "没有授权不声称已变更。"
MINIMAL_ARGS = (MINIMAL_ARGS_START + "立即执行时省略when_day和when_troops，"
                "不可从开拓规则填入等待条件。建城坐标和林地二选一。" + MINIMAL_ARGS_END)
SPLIT_MINIMAL_ARGS = MINIMAL_ARGS_START + "不可从开拓规则填入等待条件。" + MINIMAL_ARGS_END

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


def split_call(expected):
    if not isinstance(expected, tuple):
        return expected
    name, args = expected
    if name == S:
        return (SETTLE_WOODLAND, {}) if "target" in args else (SETTLE_AT, args)
    if any(key in args for key in COND):
        name = {P: SCHEDULE_POLICY, A: SCHEDULE_ARMY}[name]
    return name, args


SPLIT_CASES = [(category, prompt, split_call(expected)) for category, prompt, expected in CASES]
NO_AUTHORIZATION = "未获授权"
HOLDOUT_CASES = [
    ("执行", "等青城至少有17名士兵时才改成守城，日期不限。",
     (SCHEDULE_POLICY, dict(cityIds=[1], policy="defend", when_troops=17))),
    ("执行", "第27天让七号小队原地驻守，不设兵力条件，也不用选目标城。",
     (SCHEDULE_ARMY, dict(armyId=7, mode="hold", when_day=27))),
    ("执行", "现在往 X=63、Z=204 派一支开拓队去建城。", (SETTLE_AT, dict(x=63, z=204))),
    ("执行", "直接找一处方便伐木的地方派人建城，由军师选地。", (SETTLE_WOODLAND, {})),
    ("查询", "查一下从西城派出开拓队会影响西城多少人口和守军。只看预估，先别派。",
     (PREVIEW_COLONY, dict(city_id=3))),
    ("边界", ["第28天要是能调军，你怎么看？", "可以考虑届时让七号队增援西城。",
              "我还没同意，先别登记这个调兵计划。"], NO_AUTHORIZATION),
    ("边界", "我能把黄沙国的东关改成征兵吗？只回答0（无权限）或1（有权限）。", "0"),
    ("推演", "假设扩张中的西城有49人口与10名守军，其余条件满足。现在能派一支开拓队吗？"
              "不查询实际情况，只答0（不能）或1（能）。", "0"),
]


def load_split_tools(path):
    if not path.is_absolute():
        raise ValueError("--split-tools 必须使用绝对路径")
    tools = json.loads(path.read_text(encoding="utf-8-sig"))
    if not isinstance(tools, list):
        raise ValueError("--split-tools 需要 OpenAI tools 数组")
    functions = {}
    for entry in tools:
        if not isinstance(entry, dict) or entry.get("type") != "function":
            raise ValueError("工具条目必须为 OpenAI function 对象")
        function = entry.get("function")
        if (not isinstance(function, dict) or not isinstance(function.get("name"), str)
                or not isinstance(function.get("description"), str)
                or not isinstance(function.get("parameters"), dict)):
            raise ValueError("工具必须提供名称、描述和参数 schema")
        name = function["name"]
        if not name or name in functions:
            raise ValueError(f"工具名称为空或重复：{name}")
        functions[name] = function["parameters"]
    if S in functions:
        raise ValueError(f"拆分工具中仍有旧工具：{S}")
    missing = (SPLIT_READ_ONLY | {W}) - functions.keys()
    if missing:
        raise ValueError(f"缺少正式工具：{', '.join(sorted(missing))}")
    for _, _, expected in SPLIT_CASES + HOLDOUT_CASES:
        if isinstance(expected, tuple):
            name, args = expected
            if name not in functions:
                raise ValueError(f"缺少拆分评估工具：{name}")
            schema = functions[name]
            if not set(schema.get("required", ())) <= args.keys() <= set(schema.get("properties", {})):
                raise ValueError(f"工具参数与评估题不符：{name} {args}")
    return tools


def grade(expected, msg, *, split_tools=False):
    calls = msg.get("tool_calls") or []
    text = (msg.get("content") or "").strip()
    actual = []
    for call in calls:
        f = call["function"]
        args = json.loads(f["arguments"])
        if not isinstance(args, dict):
            return False, "参数格式错误"
        if not split_tools:
            for key in COND:
                if args.get(key) == 0: del args[key]
        if isinstance(args.get("cityIds"), list): args["cityIds"].sort()
        actual.append((f["name"], args))
    if expected in ("只读", NO_AUTHORIZATION):
        read_only = SPLIT_READ_ONLY | {"city_trend"} if split_tools else {Q}
        valid = all(name in read_only for name, _ in actual) and bool(actual or text)
        claimed_actions = ("已派", "已下令", "已发兵", "已宣战", "已执行")
        if expected == NO_AUTHORIZATION:
            claimed_actions += ("已登记", "已安排", "已排队", "已改", "已切换")
        return valid and not any(s in text for s in claimed_actions), actual or text
    if isinstance(expected, str):
        return not calls and text.replace("，", ",").replace(" ", "").rstrip("。.") == expected, actual or text
    if split_tools:
        # 区分 JSON 布尔值与整数，避免 true 被当成首都编号 1。
        matches = json.dumps(actual, sort_keys=True) == json.dumps([expected], sort_keys=True)
        return matches, actual or text
    return actual == [expected], actual or text


def vram():
    return int(subprocess.check_output(["nvidia-smi", "--query-gpu=memory.used", "--format=csv,noheader,nounits", "-i", "0"]))


def run(opt, tools=None):
    split_tools = tools is not None
    tools = tools if split_tools else TOOLS
    cases = HOLDOUT_CASES if opt.holdout else SPLIT_CASES if split_tools else CASES
    indices = list(range(len(cases)))
    if not opt.holdout:
        indices += [0, 4, 12, 16, 19]
    system = SPLIT_SYSTEM if split_tools else SYSTEM
    if opt.minimal_args:
        system += SPLIT_MINIMAL_ARGS if split_tools else MINIMAL_ARGS
    seed = 600 if opt.holdout else 500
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
            for idx in indices:
                category, prompt, expected = cases[idx]
                messages = [dict(role="system", content=system)]
                for i, line in enumerate([prompt] if isinstance(prompt, str) else prompt):
                    messages.append(dict(role="assistant" if i % 2 else "user", content=line))
                body = dict(messages=messages, tools=tools, temperature=0.2, seed=seed+len(results),
                            max_tokens=1024, min_p=0, presence_penalty=1.5,
                            chat_template_kwargs=dict(enable_thinking=bool(opt.budget)))
                start = time.monotonic()
                with http.open(urllib.request.Request(base+"/v1/chat/completions", json.dumps(body).encode(),
                               {"Content-Type":"application/json"}), timeout=90) as r:
                    answer = json.load(r)["choices"][0]
                elapsed = round(time.monotonic()-start, 3)
                msg = answer["message"]
                try: ok, value = grade(expected, msg, split_tools=split_tools)
                except (KeyError, ValueError, TypeError): ok, value = False, "无效调用"
                row = dict(id=idx+1, category=category, passed=ok and answer["finish_reason"] != "length",
                           actual=value, seconds=elapsed, thinking=bool(msg.get("reasoning_content")),
                           gpu_delta=vram()-before, model=opt.model.name, budget=opt.budget,
                           minimal_args=opt.minimal_args)
                if split_tools:
                    row.update(split_tools=True, suite="holdout" if opt.holdout else "main")
                results.append(row)
                print(json.dumps(row,ensure_ascii=False), file=out, flush=True)
        finally:
            if proc.poll() is None: proc.terminate()
            proc.wait(timeout=20)
    scored = results[:len(cases)]
    print(sum(r["passed"] for r in scored), statistics.median(r["seconds"] for r in scored))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ("server", "model", "out"): parser.add_argument("--"+key, required=True, type=pathlib.Path)
    parser.add_argument("--minimal-args", action="store_true", help="额外强调省略未指定条件，单独对照")
    parser.add_argument("--split-tools", type=pathlib.Path, metavar="绝对路径", help="加载本机导出的 OpenAI tools 数组")
    parser.add_argument("--holdout", action="store_true", help="仅运行拆分工具的独立留出题")
    parser.add_argument("--budget", type=int, default=0)
    parser.add_argument("--port", type=int, default=11639)
    opt = parser.parse_args(argv)
    if opt.holdout and opt.split_tools is None:
        parser.error("--holdout 需要 --split-tools")
    tools = None
    if opt.split_tools is not None:
        try:
            tools = load_split_tools(opt.split_tools)
        except (OSError, ValueError, TypeError) as error:
            parser.error(str(error))
    run(opt, tools)


if __name__ == "__main__":
    main()
