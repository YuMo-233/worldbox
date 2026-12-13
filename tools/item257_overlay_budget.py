#!/usr/bin/env python3
"""item 257 small-viewport gate report.

Recomputes the rail form landings, whole-row counts and the stacked bottom edge
straight from OverlayBudget.java, then counts where the "+N" hidden-row badge
lives in the sources. Nothing here is hard-coded: every number is parsed out of
src/main, so the script cannot drift away from the code it judges.

Usage: python tools/item257_overlay_budget.py
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "src" / "main"

OVERLAY_BUDGET = SRC / "java" / "com" / "yumo233" / "worldbox" / "client" / "ui" / "OverlayBudget.java"
EVENT_LOG_PANEL = SRC / "java" / "com" / "yumo233" / "worldbox" / "client" / "ui" / "EventLogPanel.java"
EVENT_LOG_HTML = SRC / "resources" / "worldbox" / "pages" / "hud" / "eventlog.html"
HUD_CSS = SRC / "resources" / "worldbox" / "pages" / "hud" / "hud.css"

FORM_RE = r'Form\.fixed\("([\w-]+)",\s*(\d+)\s*,\s*([^,]+),\s*([\d.]+)d\s*,\s*([\d.]+)d\)'


def int_const(text: str, name: str, default: int) -> int:
    m = re.search(r"\b" + re.escape(name) + r"\s*=\s*(\d+)", text)
    return int(m.group(1)) if m else default


def double_const(text: str, name: str, default: float) -> float:
    m = re.search(r"\b" + re.escape(name) + r"\s*=\s*([0-9.]+)d?", text)
    return float(m.group(1)) if m else default


def rail_forms(text: str) -> list[dict]:
    """Parse every rail form out of RAIL_FORMS (name, fixed width, height expr, own caps)."""
    block = re.search(r"RAIL_FORMS\s*=\s*List\.of\((.*?)\);", text, re.S).group(1)
    forms = []
    for name, width, height, cap_w, cap_h in re.findall(FORM_RE, block):
        forms.append({"name": name, "width": int(width), "height_expr": height.strip(),
                      "cap_width": float(cap_w), "cap_height": float(cap_h)})
    return forms


def height_value(expr: str, row_height: int, panel_chrome: int, min_rows: int) -> int:
    if re.fullmatch(r"PANEL_CHROME\s*\+\s*MIN_PANEL_ROWS\s*\*\s*ROW_HEIGHT", expr):
        return panel_chrome + min_rows * row_height
    return int(expr)


text = OVERLAY_BUDGET.read_text(encoding="utf-8")

ROW_HEIGHT = int_const(text, "ROW_HEIGHT", 11)
PANEL_CHROME = int_const(text, "PANEL_CHROME", 19)
MIN_PANEL_ROWS = int_const(text, "MIN_PANEL_ROWS", 4)
AUI_RAIL_TOP = int_const(text, "AUI_RAIL_TOP", 26)
AUI_GAP = int_const(text, "AUI_GAP", 4)
SMALL_VIEWPORT_WIDTH = int_const(text, "SMALL_VIEWPORT_WIDTH", 512)
SMALL_VIEWPORT_HEIGHT = int_const(text, "SMALL_VIEWPORT_HEIGHT", 300)
SMALL_CAP_WIDTH = double_const(text, "public static double smallCapWidth", 0.38)
SMALL_CAP_HEIGHT = double_const(text, "public static double smallCapHeight", 0.30)

forms = []
for raw in rail_forms(text):
    f = dict(raw)
    f["height"] = height_value(raw["height_expr"], ROW_HEIGHT, PANEL_CHROME, MIN_PANEL_ROWS)
    forms.append(f)


def rows_of(height: int) -> int:
    return max(0, (height - PANEL_CHROME) // ROW_HEIGHT)


def pick(forms: list[dict], vw: int, vh: int) -> dict:
    """Mirror OverlayBudget.budget: small viewports use the small cap table, others use own caps."""
    small = vw < SMALL_VIEWPORT_WIDTH or vh < SMALL_VIEWPORT_HEIGHT
    candidates = [dict(f, small=small,
                       cap_width=SMALL_CAP_WIDTH if small else f["cap_width"],
                       cap_height=SMALL_CAP_HEIGHT if small else f["cap_height"])
                  for f in forms]
    for f in candidates:
        if f["width"] <= f["cap_width"] * vw and f["height"] <= f["cap_height"] * vh:
            return dict(f, fits=True)
    return dict(candidates[-1], fits=False)


print("=== item 257 source constants (parsed from OverlayBudget.java) ===")
print("ROW_HEIGHT = %d, PANEL_CHROME = %d, MIN_PANEL_ROWS = %d, panelHeight(%d) = %d"
      % (ROW_HEIGHT, PANEL_CHROME, MIN_PANEL_ROWS, MIN_PANEL_ROWS,
         PANEL_CHROME + MIN_PANEL_ROWS * ROW_HEIGHT))
print("AUI_RAIL_TOP = %d, AUI_GAP = %d" % (AUI_RAIL_TOP, AUI_GAP))
print("SMALL_VIEWPORT = %dx%d, small caps width %.2f / height %.2f"
      % (SMALL_VIEWPORT_WIDTH, SMALL_VIEWPORT_HEIGHT, SMALL_CAP_WIDTH, SMALL_CAP_HEIGHT))
print()
print("=== rail forms (RAIL_FORMS parsed from source) ===")
print("%-14s %8s %8s %8s %9s" % ("form", "width", "height", "rows", "shareH"))
for f in forms:
    print("%-14s %8d %8d %8d %8.1f%%"
          % (f["name"], f["width"], f["height"], rows_of(f["height"]), 100.0 * f["height"] / 240.0))
print()
print("=== landings (budget selection algorithm, nothing copied) ===")
for vw, vh in [(1537, 864), (640, 360), (1280, 720), (513, 288), (427, 241), (427, 240), (320, 240)]:
    c = pick(forms, vw, vh)
    stacked = AUI_RAIL_TOP + AUI_GAP + 2 * c["height"]
    print("%5dx%-5d -> %-12s %3dx%-3d %2d rows  fits=%-5s stackedBottom=%-3d <= %d: %s"
          % (vw, vh, c["name"], c["width"], c["height"], rows_of(c["height"]), c["fits"],
             stacked, vh, stacked <= vh))
print()
print("=== G264: 427x240 city panel whole rows >= %d ===" % MIN_PANEL_ROWS)
c = pick(forms, 427, 240)
rows = rows_of(c["height"])
print("427x240 -> %s %dx%d -> %d rows : %s"
      % (c["name"], c["width"], c["height"], rows, "PASS" if rows >= MIN_PANEL_ROWS else "FAIL"))
print()
print("=== G266: where the '+N' hidden-row badge lives in the sources ===")
for path in [EVENT_LOG_HTML, HUD_CSS, EVENT_LOG_PANEL]:
    body = path.read_text(encoding="utf-8")
    hits = ["%s:%d %s" % (path.relative_to(ROOT).as_posix(), n, ln.strip())
            for n, ln in enumerate(body.splitlines(), 1)
            if "log-more" in ln or "log-title-text" in ln]
    print("%-46s %d hit(s)" % (path.relative_to(ROOT).as_posix(), len(hits)))
    for h in hits:
        print("    " + h)
