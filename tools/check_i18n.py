#!/usr/bin/env python3
# -*- coding: utf-8 -*-
# i18n 守卫（Item 372）：语言表与 HUD 页面文案的静态检查。
#
# 检查项：
#   a) zh_cn 与 en_us 的键集合完全一致；
#   b) en_us 的每个值不含 CJK 汉字（\u4e00-\u9fff）；
#   c) zh_cn 里 HUD 界面用到的键都有中文（纯符号/格式化占位符/专有名词走白名单，白名单逐条写理由）；
#   d) HUD 页面 html 不硬编码英文文案（文本节点与 title/placeholder/aria-label/alt 属性；
#      允许 <translation> 用的 worldbox.* 键、纯符号/数字/时间单位）。
#
# 用法：python3 tools/check_i18n.py [--root <仓库根>]
# 退出码：0 全过，1 任一检查判红。
import argparse
import json
import re
import sys
from html.parser import HTMLParser
from pathlib import Path

CJK_RE = re.compile(r'[\u4e00-\u9fff]')
KEY_RE = re.compile(r'^worldbox\.[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)*$')
HUD_KEY_PREFIXES = (
    'worldbox.hud.', 'worldbox.god.', 'worldbox.diplomacy.', 'worldbox.royal.',
    'worldbox.panel.', 'worldbox.log.', 'worldbox.ach.', 'worldbox.ending.',
    'worldbox.setup.', 'worldbox.key.', 'worldbox.view.', 'worldbox.configuration.',
    'worldbox.layer.',
)

# 白名单：键 -> (zh_cn 期望值, 不复译的理由)。值也钉死，防止以后有人把新英文塞进这些键还借白名单蒙混。
WHITELIST = {
    'worldbox.hud.dash': ('-', '占位符：无数据时的短横线，纯符号，无英文可译'),
    'worldbox.hud.ctl.speed1': ('1×', '倍速数字+乘号，与语言无关'),
    'worldbox.hud.ctl.speed2': ('2×', '倍速数字+乘号，与语言无关'),
    'worldbox.hud.ctl.speed4': ('4×', '倍速数字+乘号，与语言无关'),
    'worldbox.hud.ctl.speed8': ('8×', '倍速数字+乘号，与语言无关'),
    'worldbox.hud.setup.opt.globalSpeed.1': ('1x', '倍速选项：数字+x 是通用倍速单位，中英文同形'),
    'worldbox.hud.setup.opt.globalSpeed.2': ('2x', '倍速选项：数字+x 是通用倍速单位，中英文同形'),
    'worldbox.hud.setup.opt.globalSpeed.4': ('4x', '倍速选项：数字+x 是通用倍速单位，中英文同形'),
    'worldbox.hud.setup.opt.globalSpeed.8': ('8x', '倍速选项：数字+x 是通用倍速单位，中英文同形'),
    'worldbox.hud.setup.value.speed': ('%sx', '格式化模板：%s 由数字填入，x 为通用倍速单位'),
    'worldbox.hud.setup.line_format': ('%s：%s', '格式化模板：只有占位符与全角冒号，无英文单词'),
    'worldbox.hud.setup.line_format_note': ('%s：%s（%s）', '格式化模板：只有占位符与全角标点，无英文单词'),
    'worldbox.hud.setup.detail.worldSize.256': ('（256 × 256）', '世界尺寸读数：只有数字、乘号与括号'),
    'worldbox.hud.setup.detail.worldSize.512': ('（512 × 512）', '世界尺寸读数：只有数字、乘号与括号'),
    'worldbox.hud.setup.detail.worldSize.1024': ('（1024 × 1024）', '世界尺寸读数：只有数字、乘号与括号'),
    'worldbox.hud.setup.detail.fallback': ('（%s）', '兜底格式化模板：只有占位符与括号'),
    'worldbox.god.toggle.hud': ('HUD', '专有名词缩写 HUD（Heads-Up Display），中英文界面一致'),
    'worldbox.diplomacy.suzerain_row': ('%s', '纯占位符，无文案'),
    'worldbox.diplomacy.full.row': ('[%s #%s] %s', '占位符+编号格式，无英文单词'),
    'worldbox.ach.count': ('%s/%s', '进度格式化：占位符+斜杠'),
    'worldbox.log.where_one': ('%s · %s', '位置格式化：占位符+间隔点'),
    'worldbox.panel.fold_value': ('%s × %s = %s（%s~%s）', '计算展开格式：占位符+运算符号，无英文单词'),
}


class _PageText(HTMLParser):
    """收集页面可见文本（跳过 script/style/注释）与几个用户可见属性。"""
    ATTRS = ('title', 'placeholder', 'aria-label', 'alt')

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self._skip = 0
        self.items = []  # (kind, text, line-ish)

    def handle_starttag(self, tag, attrs):
        if tag.lower() in ('script', 'style'):
            self._skip += 1
        for name, value in attrs:
            if name.lower() in self.ATTRS and value and value.strip():
                self.items.append(('attr:' + name.lower(), value.strip()))

    def handle_endtag(self, tag):
        if tag.lower() in ('script', 'style') and self._skip > 0:
            self._skip -= 1

    def handle_data(self, data):
        if self._skip:
            return
        t = data.strip()
        if t:
            self.items.append(('text', t))


def _locale_neutral(text: str) -> bool:
    """纯符号/数字/占位符/时间单位（如 0.0s、1×、-、%s）不算硬编码英文。"""
    t = text.strip()
    if not t:
        return True
    t = re.sub(r'%(?:\d+\$)?[sd]', '', t)                     # %s / %1$s
    t = re.sub(r'\d+(?:\.\d+)?\s*(?:ms|s|px|%|×|x)?', '', t)  # 0.0s / 2px / 50%
    return not re.search(r'[A-Za-z]', t)


def main() -> int:
    ap = argparse.ArgumentParser(description='i18n 守卫：语言表 + HUD 页面硬编码英文')
    ap.add_argument('--root', default=None, help='仓库根（默认按脚本位置推）')
    args = ap.parse_args()
    root = Path(args.root).resolve() if args.root else Path(__file__).resolve().parent.parent
    lang_dir = root / 'src/main/resources/assets/worldbox/lang'
    zh = json.loads((lang_dir / 'zh_cn.json').read_text(encoding='utf-8'))
    en = json.loads((lang_dir / 'en_us.json').read_text(encoding='utf-8'))
    failures = []
    print('[i18n] 语言表：zh_cn=%d 键，en_us=%d 键' % (len(zh), len(en)))

    # a) 键集合一致
    only_zh = sorted(set(zh) - set(en))
    only_en = sorted(set(en) - set(zh))
    if only_zh or only_en:
        failures.append('[a] 键集合不一致：仅 zh_cn=%s；仅 en_us=%s' % (only_zh[:20], only_en[:20]))
        print('[a] 键集合一致：FAIL（仅 zh_cn=%d，仅 en_us=%d）' % (len(only_zh), len(only_en)))
    else:
        print('[a] 键集合一致：PASS（%d 键）' % len(zh))

    # b) en_us 不含 CJK
    bad_en = [(k, v) for k, v in en.items() if CJK_RE.search(str(v))]
    if bad_en:
        failures.append('[b] en_us 含中文：%s' % [(k, v) for k, v in bad_en[:20]])
        print('[b] en_us 不含 CJK：FAIL（%d 个键含中文）' % len(bad_en))
    else:
        print('[b] en_us 不含 CJK：PASS（检查 %d 个值）' % len(en))

    # c) zh_cn 的 HUD 键有中文或走白名单
    hud_keys = [k for k in zh if k.startswith(HUD_KEY_PREFIXES)]
    bad_zh = []
    whitelisted = 0
    for k in hud_keys:
        v = str(zh[k])
        if CJK_RE.search(v):
            continue
        if k in WHITELIST:
            want, _why = WHITELIST[k]
            if v == want:
                whitelisted += 1
                continue
            bad_zh.append((k, v, '白名单期望 %r' % want))
        else:
            bad_zh.append((k, v, '既无中文也不在白名单'))
    unused_whitelist = sorted(set(WHITELIST) - set(zh))
    if bad_zh or unused_whitelist:
        for k, v, why in bad_zh[:20]:
            failures.append('[c] HUD 键缺中文：%s = %r（%s）' % (k, v, why))
        if unused_whitelist:
            failures.append('[c] 白名单键已不存在（请清理）：%s' % unused_whitelist)
        print('[c] zh_cn HUD 用语中文覆盖：FAIL（%d 个键不合格，白名单命中 %d）' % (len(bad_zh), whitelisted))
    else:
        print('[c] zh_cn HUD 用语中文覆盖：PASS（HUD 键 %d 个，其中白名单 %d 个）' % (len(hud_keys), whitelisted))

    # d) HUD 页面 html 不硬编码英文
    hud_dir = root / 'src/main/resources/worldbox/pages/hud'
    html_files = sorted(hud_dir.glob('*.html'))
    bad_html = []
    for path in html_files:
        parser = _PageText()
        parser.feed(path.read_text(encoding='utf-8'))
        for kind, text in parser.items:
            if CJK_RE.search(text):
                continue
            if KEY_RE.match(text):
                if text not in zh:
                    bad_html.append((path.name, kind, text, '键不在 zh_cn 表里'))
                continue
            if _locale_neutral(text):
                continue
            bad_html.append((path.name, kind, text, '硬编码英文文案'))
    if bad_html:
        for name, kind, text, why in bad_html[:30]:
            failures.append('[d] HUD 页面硬编码英文：%s [%s] %r（%s）' % (name, kind, text, why))
        print('[d] HUD 页面无硬编码英文：FAIL（%d 处，扫 %d 页）' % (len(bad_html), len(html_files)))
    else:
        print('[d] HUD 页面无硬编码英文：PASS（扫描 %d 页，文本节点 + title/placeholder/aria-label/alt）' % len(html_files))

    if failures:
        print()
        print('[i18n] 判红：')
        for f in failures:
            print('  - ' + f)
        return 1
    print('[i18n] 全部通过')
    return 0


if __name__ == '__main__':
    sys.exit(main())
