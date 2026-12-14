"""覆盖层「按行定形」的真值：从 OverlayBudget.java 读，给云端判据算本组该落哪一档。

为什么要这一层：

* 判据过去把 g1 的期望写死成 `rail-narrow 140x44`。落点一改（427x240 现在落
  `rail-small 152x63`），三条老门禁会集体假红 —— 红的是判据自己的记忆，不是产品。
* 反过来也不能放宽成「随便哪个档都算过」：那样把 140x44 改回去、或者把高度写成
  19 + 3 行，判据都看不出来。

所以这里只做一件事：**把 Java 里的形态表原样解析出来，用和 `OverlayBudget.budget`
完全相同的算法按视口选档**，再把档名 / 宽 / 高 / 行数交给判据去比对。
判据里出现的每个数字都是算出来的，源码一变就跟着变；源码结构变了解析不了就抛异常
（判据红），绝不静默退回旧值。

真值搬家规则（对应 `OverlayBudget` 的三段）：

1. 形态表 `RAIL_FORMS` 等：名字、标称宽、标称高（**高度表达式原样保留**，含
   `PANEL_CHROME + MIN_PANEL_ROWS * ROW_HEIGHT` 这种按行定形的写法）、自带 cap；
2. 常量：`ROW_HEIGHT` / `PANEL_CHROME` / `MIN_PANEL_ROWS` / 小视口阈值；
3. 小视口 cap 表 `smallCapWidth` / `smallCapHeight` 的 switch 分支。

行数只对「按行定形」的档有意义：高度表达式里引用了 `PANEL_CHROME` / `ROW_HEIGHT`
的档（目前只有 `rail-small`），`panelRows(高)` 必须正好等于它写下的行数；
其余老档位（rail-full 106 / rail-compact 73）是手工挑的数，只要求「写得下的行数
不少于 `MIN_PANEL_ROWS`」，不假装它们也是按行算出来的。
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from pathlib import Path

JAVA_PATH = Path(__file__).resolve().parents[2] / "src" / "main" / "java" / "com" / "yumo233" / \
    "worldbox" / "client" / "ui" / "OverlayBudget.java"


class BudgetSourceError(LookupError):
    """OverlayBudget.java 的形状和这里假设的不一样 —— 判据该红，不该猜。"""


@dataclass(frozen=True)
class Form:
    """形态表里的一行。"""

    name: str
    width: int
    height: int
    cap_width: float
    cap_height: float
    height_source: str
    row_derived: bool


@dataclass(frozen=True)
class Truth:
    """一类覆盖层的全部真值 + 按视口选档。"""

    kind: str
    forms: tuple[Form, ...]
    row_height: int
    panel_chrome: int
    min_panel_rows: int
    small_width: int
    small_height: int
    small_cap_width: float
    small_cap_height: float

    def is_small(self, viewport_width: int, viewport_height: int) -> bool:
        return viewport_width < self.small_width or viewport_height < self.small_height

    def panel_rows(self, panel_height: int) -> int:
        """面板高 → 画得下的整行数（与 `OverlayBudget.panelRows` 同式）。"""
        return max(0, (panel_height - self.panel_chrome) // self.row_height)

    def panel_height(self, rows: int) -> int:
        return self.panel_chrome + max(0, rows) * self.row_height

    def choose(self, viewport_width: int, viewport_height: int) -> tuple[Form, bool, bool]:
        """按视口选档 → (形态, 是否小视口, 是否装得下)；算法同 `OverlayBudget.budget`。"""
        small = self.is_small(viewport_width, viewport_height)
        for form in self.forms:
            cap_width = self.small_cap_width if small else form.cap_width
            cap_height = self.small_cap_height if small else form.cap_height
            if (form.width <= cap_width * viewport_width
                    and form.height <= cap_height * viewport_height):
                return form, small, True
        return self.forms[-1], small, False

    def derive(self, viewport_width: int, viewport_height: int) -> dict:
        """判据要的那一坨：档名、尺寸、行数，外加「这个档位本身合不合法」。"""
        form, small, fits = self.choose(viewport_width, viewport_height)
        rows = self.panel_rows(form.height)
        problems = []
        if not fits:
            problems.append("%s 在 %dx%d 上一个档都装不下，退到了最小形态 %s（%dx%d）："
                            "要么上限被改松，要么形态表少了一档"
                            % (self.kind, viewport_width, viewport_height,
                               form.name, form.width, form.height))
        if rows < self.min_panel_rows:
            problems.append("%s 只定得出 %d 行（应 >= %d 行）—— 高度没按行定形"
                            % (form.name, rows, self.min_panel_rows))
        if form.row_derived:
            expected = self.panel_height(rows)
            if form.height != expected:
                problems.append("%s 的高度 %d != %d + %d x %d = %d（按行定形的等式不成立）"
                                % (form.name, form.height, self.panel_chrome, rows,
                                   self.row_height, expected))
        elif form.height < self.panel_height(rows):
            problems.append("%s 的高度 %d 装不下自己写下的 %d 行"
                            % (form.name, form.height, rows))
        return {
            "kind": self.kind,
            "form": form.name,
            "width": form.width,
            "height": form.height,
            "rows": rows,
            "row_derived": form.row_derived,
            "height_source": form.height_source,
            "small": small,
            "fits": fits,
            "viewport": (viewport_width, viewport_height),
            "problems": problems,
        }

    def describe(self, viewport_width: int, viewport_height: int) -> str:
        """一行人话，直接打进判据输出，方便对账。"""
        info = self.derive(viewport_width, viewport_height)
        rows = info["rows"]
        cap = "小视口上限" if info["small"] else "形态自带上限"
        if info["row_derived"]:
            body = "%s：%d + %d x 11 = %d，%d 行" % (
                info["height_source"], self.panel_chrome, rows,
                self.panel_height(rows), rows)
        else:
            body = "固定高 %d，定得出 %d 行（%d + %d x 11 = %d）" % (
                info["height"], rows, self.panel_chrome, rows, self.panel_height(rows))
        return ("%s @%dx%d -> form-%s %dx%d（%s，%s）"
                % (self.kind, viewport_width, viewport_height, info["form"],
                   info["width"], info["height"], body, cap))


def _strip_line_comments(source: str) -> str:
    """去掉 Java 行注释（保留换行以维持行号；带 // 的 URL 不误伤）。"""
    return re.sub(r"(?<!:)//[^\n]*", "", source)


def _eval_int(expression: str, constants: dict[str, int], where: str) -> int:
    """把 PANEL_CHROME + MIN_PANEL_ROWS * ROW_HEIGHT 这类表达式算成整数。"""
    text = expression.strip()
    for name, value in sorted(constants.items(), key=lambda item: -len(item[0])):
        text = re.sub(r"\b%s\b" % re.escape(name), str(value), text)
    if not re.fullmatch(r"[-+*/() 0-9]+", text):
        raise BudgetSourceError("%s：高度式子 %r 里还有识别不了的符号（余 %r）"
                                % (where, expression, text))
    try:
        return int(eval(text, {"__builtins__": {}}, {}))  # noqa: S307 —— 上一步已限定字符集
    except Exception as error:  # pragma: no cover - 只有源码被改成非法式子才会走到
        raise BudgetSourceError("%s：高度式子 %r 算不出来：%s"
                                % (where, expression, error)) from error


def _int_constants(source: str) -> dict[str, int]:
    constants: dict[str, int] = {}
    for match in re.finditer(r"public\s+static\s+final\s+int\s+([A-Z0-9_]+)\s*=\s*([^;]+);",
                             source):
        try:
            constants[match.group(1)] = _eval_int(match.group(2), constants, match.group(1))
        except BudgetSourceError:
            continue
    required = ("ROW_HEIGHT", "PANEL_CHROME", "MIN_PANEL_ROWS",
                "SMALL_VIEWPORT_WIDTH", "SMALL_VIEWPORT_HEIGHT")
    missing = [name for name in required if name not in constants]
    if missing:
        raise BudgetSourceError("OverlayBudget.java 里找不到常量 %s" % ", ".join(missing))
    return constants


def _block(source: str, start: int, open_char: str = "(", close_char: str = ")") -> str:
    """从 start 处的开括号起，配对到对应的闭括号，返回中间那段。"""
    depth = 0
    for index in range(start, len(source)):
        char = source[index]
        if char == open_char:
            depth += 1
        elif char == close_char:
            depth -= 1
            if depth == 0:
                return source[start + 1:index]
    raise BudgetSourceError("括号不配对（从位置 %d 起）" % start)


FORM_RE = re.compile(
    r'Form\.(fixed|fill)\(\s*"([\w-]+)"\s*,\s*([^,]+?)\s*,\s*([^,]+?)\s*,\s*'
    r'([0-9.]+)d?\s*,\s*([0-9.]+)d?\s*\)')


def _forms(source: str, list_name: str, constants: dict[str, int]) -> tuple[Form, ...]:
    header = re.search(r"List<Form>\s+%s\s*=\s*List\.of" % re.escape(list_name), source)
    if header is None:
        raise BudgetSourceError("OverlayBudget.java 里找不到形态表 %s" % list_name)
    body = _block(source, header.end())
    forms = []
    for match in FORM_RE.finditer(body):
        factory, name, raw_width, raw_height, cap_width, cap_height = match.groups()
        if factory == "fill":
            raise BudgetSourceError("%s 里的 %s 是 fill 退化档，这里只认固定尺寸档"
                                    % (list_name, name))
        height_source = raw_height.strip()
        forms.append(Form(
            name=name,
            width=_eval_int(raw_width, constants, "%s.%s 宽" % (list_name, name)),
            height=_eval_int(height_source, constants, "%s.%s 高" % (list_name, name)),
            cap_width=float(cap_width),
            cap_height=float(cap_height),
            height_source=height_source,
            row_derived=("PANEL_CHROME" in height_source and "ROW_HEIGHT" in height_source),
        ))
    if not forms:
        raise BudgetSourceError("形态表 %s 解析出 0 个档位" % list_name)
    return tuple(forms)


def _small_cap(source: str, method: str, kind: str) -> float:
    header = re.search(r"static\s+double\s+%s\s*\(" % re.escape(method), source)
    if header is None:
        raise BudgetSourceError("OverlayBudget.java 里找不到 %s" % method)
    body = _block(source, source.index("{", header.end()), "{", "}")
    match = re.search(r"case\s+%s\s*->\s*([0-9.]+)d?\s*;" % re.escape(kind), body)
    if match is None:
        raise BudgetSourceError("%s 里没有 %s 的分支" % (method, kind))
    return float(match.group(1))


def load(kind: str = "RAIL", path: Path | None = None) -> Truth:
    """读 OverlayBudget.java，返回某一类覆盖层的真值。"""
    source_path = path or JAVA_PATH
    if not source_path.is_file():
        raise BudgetSourceError("找不到 %s —— 判据要在仓库根目录下跑" % source_path)
    source = _strip_line_comments(source_path.read_text(encoding="utf-8"))
    constants = _int_constants(source)
    return Truth(
        kind=kind,
        forms=_forms(source, "%s_FORMS" % kind, constants),
        row_height=constants["ROW_HEIGHT"],
        panel_chrome=constants["PANEL_CHROME"],
        min_panel_rows=constants["MIN_PANEL_ROWS"],
        small_width=constants["SMALL_VIEWPORT_WIDTH"],
        small_height=constants["SMALL_VIEWPORT_HEIGHT"],
        small_cap_width=_small_cap(source, "smallCapWidth", kind),
        small_cap_height=_small_cap(source, "smallCapHeight", kind),
    )


def main() -> int:
    truth = load("RAIL")
    print("形态表（从大到小）：")
    for form in truth.forms:
        note = "按行定形 %s" % form.height_source if form.row_derived else "固定高度"
        print("  %-14s %3dx%-3d  rows=%-2d cap=%.2f/%.2f  %s"
              % (form.name, form.width, form.height, truth.panel_rows(form.height),
                 form.cap_width, form.cap_height, note))
    print("小视口阈值 %dx%d 之下改用 %.2f/%.2f"
          % (truth.small_width, truth.small_height, truth.small_cap_width,
             truth.small_cap_height))
    print()
    problems = []
    for window, gui in (((854, 480), (427, 240)), ((1536, 864), (512, 288))):
        print("%-11s window=%dx%d gui=%dx%d" % ("", window[0], window[1], gui[0], gui[1]))
        print("  " + truth.describe(gui[0], gui[1]))
        problems.extend(truth.derive(gui[0], gui[1])["problems"])
    for problem in problems:
        print("  [FAIL] %s" % problem)
    print("verdict=%s" % (not problems))
    return 0 if not problems else 1


if __name__ == "__main__":
    raise SystemExit(main())
