#!/usr/bin/env python3
"""소비자용 README(`README.md`)의 그림을 만든다: 동작 SVG, 배너, 배지, 구분선, 제목 아이콘, 처음 설정 4단계, 소셜 미리보기.

    python tools/readme-assets/gen.py [--out DIR]     # 기본 DIR = docs/readme

캐릭터는 Windows 펫 뼈대(desktop/ui/src/Robot.tsx)와 같은 108×108 부품이고 색은 Android·iOS 브랜드 색이다.
그림 속 글자는 Pretendard(app/src/main/res/font)와 Quicksand Bold(fonts/, SIL OFL 1.1)를 윤곽선으로 넣는다.
같은 입력이면 같은 바이트를 낸다(tools/readme-assets/test_readme_assets.py가 확인).
"""
import argparse
import math
import os
import random

from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", ".."))
QUICK = os.path.join(HERE, "fonts", "Quicksand-Bold.ttf")
A = os.path.join(REPO, "docs", "readme")

BODY, FACE, EYE, NAVY = "#85BDE2", "#F8F7F3", "#182C4A", "#181B35"
YELLOW, YELLOW_D, RED, BLUE = "#FFC83D", "#E8A512", "#F0484E", "#0066FF"
SCARF = "#EC7656"
FOUR = [BODY, "#3A74C9", "#7CCFAE", "#EC7656"]
ICON = {
    "default": (BODY, FACE, EYE),
    "sky": ("#3A74C9", "#FFFFFF", "#13284D"),
    "forest": ("#7CCFAE", "#FFF4DF", "#12352E"),
    "sunset": ("#EC7656", "#FFF8F0", "#4A2318"),
}


def n(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


# ---------------------------------------------------------------- 글자 → 윤곽선
class Font:
    def __init__(self, path):
        self.f = TTFont(path)
        self.gs = self.f.getGlyphSet()
        self.cmap = self.f.getBestCmap()
        self.upm = self.f["head"].unitsPerEm
        self.hmtx = self.f["hmtx"]

    def _adv(self, ch):
        g = self.cmap.get(ord(ch)) or self.cmap.get(32)
        return self.hmtx[g][0]

    def width(self, text, size, track=0):
        return sum(self._adv(c) for c in text) * size / self.upm + track * (len(text) - 1)

    def d(self, text, x, y, size, track=0, anchor="start"):
        w = self.width(text, size, track)
        if anchor == "middle":
            x -= w / 2
        elif anchor == "end":
            x -= w
        pen = SVGPathPen(self.gs, ntos=n)
        s = size / self.upm
        cx = x
        for ch in text:
            g = self.cmap.get(ord(ch))
            if g and ch != " ":
                self.gs[g].draw(TransformPen(pen, (s, 0, 0, -s, cx, y)))
            cx += self._adv(ch) * s + track
        return pen.getCommands()


FONT_DIR = os.path.join(REPO, "app", "src", "main", "res", "font")
BOLD = Font(os.path.join(FONT_DIR, "bold.otf"))
SEMI = Font(os.path.join(FONT_DIR, "semi_bold.otf"))
QS = Font(QUICK)


def text(font, s, x, y, size, fill, track=0, anchor="start"):
    return f'<path fill="{fill}" d="{font.d(s, x, y, size, track, anchor)}"/>'


# ---------------------------------------------------------------- 캐릭터 뼈대
LEG_L = "M35 82h15v8c0 4-2 6-6 6h-2c-4 0-7-2-7-6Z"
LEG_R = "M58 82h15v8c0 4-3 6-7 6h-2c-4 0-6-2-6-6Z"
ARM_L = "M25 53C20 57 14 63 12 68c-2 5 1 9 5 9s6-2 9-4l6-12Z"
ARM_R = "M83 53c5 4 11 10 13 15 2 5-1 9-5 9s-6-2-9-4l-6-12Z"
BODY_D = "M24 47h60v19c0 14-9 23-20 23H44c-11 0-20-9-20-23Z"
HEAD_D = "M24 54v-5c0-21 12-35 30-35s30 14 30 35v5Z"
SMILE = "M40.5 46q3.5-6 7 0m13 0q3.5-6 7 0"

BASE_CSS = (
    ".pose{transform-origin:54px 95px}.head{transform-origin:54px 53px}"
    ".armL{transform-origin:27px 57px}.armR{transform-origin:81px 57px}"
    ".legL{transform-origin:43px 84px}.legR{transform-origin:65px 84px}"
    ".eyes{transform-origin:54px 45px}.eyeL{transform-origin:44px 45px}.eyeR{transform-origin:64px 45px}"
    ".fb{transform-box:fill-box;transform-origin:50% 50%}"
)


def robot(back="", front="", head_extra="", armL_front=False, armR_front=False,
          armL_extra="", armR_extra="", col=(BODY, FACE, EYE), armR_fill=None, mid=""):
    """mid는 머리 위·앞으로 나온 팔 아래(몸 앞에 든 소품), front는 맨 앞에 그린다."""
    body, face, eye = col
    arm_l = f'<g class="armL"><path d="{ARM_L}"/>{armL_extra}</g>'
    rf = f' fill="{armR_fill}"' if armR_fill else ''
    arm_r = f'<g class="armR"{rf}><path d="{ARM_R}"/>{armR_extra}</g>'
    return (
        f'<g class="pose" fill="{body}">{back}'
        f'<g class="legL"><path d="{LEG_L}"/></g><g class="legR"><path d="{LEG_R}"/></g>'
        f'{"" if armL_front else arm_l}{"" if armR_front else arm_r}'
        f'<path d="{BODY_D}"/>'
        f'<g class="head"><path d="{HEAD_D}"/>'
        f'<rect x="31" y="32" width="46" height="26" rx="13" fill="{face}"/>'
        f'<g class="eyes" fill="{eye}"><g class="eyeL"><circle cx="44" cy="45" r="3.5"/></g>'
        f'<g class="eyeR"><circle cx="64" cy="45" r="3.5"/></g></g>'
        f'<path class="smile" d="{SMILE}" fill="none" stroke="{eye}" stroke-width="3.5" stroke-linecap="round" opacity="0"/>'
        f"{head_extra}</g>{mid}"
        f'{arm_l if armL_front else ""}{arm_r if armR_front else ""}{front}</g>'
    )


def place(x, y, size, inner, cls=""):
    c = f' class="{cls}"' if cls else ""
    return (f'<svg{c} x="{n(x)}" y="{n(y)}" width="{n(size)}" height="{n(size)}" '
            f'viewBox="0 0 108 108" overflow="visible">{inner}</svg>')


# ---------------------------------------------------------------- 키프레임 도우미
def kf(name, D, frames, prop="transform"):
    fr = list(frames)
    if fr[0][0] > 0:
        fr.insert(0, (0, fr[0][1]))
    if fr[-1][0] < D - 1e-9:
        fr.append((D, fr[0][1]))
    out = []
    for t, v in fr:
        if isinstance(v, dict):
            body = ";".join(f"{k}:{x}" for k, x in v.items())
        else:
            body = f"{prop}:{v}"
        out.append(f"{n(t / D * 100)}%{{{body}}}")
    return "@keyframes " + name + "{" + "".join(out) + "}"


def rule(sel, name, D, ease="ease-in-out", delay=0):
    return f"{sel}{{animation:{name} {n(D)}s {ease} {n(delay)}s infinite}}"


def anim(sel, name, D, frames, prop="transform", ease="ease-in-out", delay=0):
    return kf(name, D, frames, prop) + rule(sel, name, D, ease, delay)


def rot(d):
    return f"rotate({n(d)}deg)"


def svgdoc(w, h, body, css, freeze, title):
    """freeze초 장면이 동작 줄이기(prefers-reduced-motion)를 켠 사람에게 보이는 멈춤 장면이다."""
    freeze_css = "*{animation-play-state:paused!important;animation-delay:-%ss!important}" % n(freeze)
    rm = "@media (prefers-reduced-motion:reduce){" + freeze_css + "}"
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}" '
            f'role="img" aria-label="{title}"><title>{title}</title>'
            f"<style>{BASE_CSS}{css}{rm}</style>{body}</svg>\n")


def save(name, s):
    path = os.path.join(A, name)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(s)
    return len(s.encode("utf-8"))


SIZES = {}


def save_motion(name, w, h, body, css, freeze, title):
    SIZES[name] = save(f"motion/{name}.svg", svgdoc(w, h, body, css, freeze, title))


def shadow(cx, cy, rx, ry=None, op=0.12):
    return f'<ellipse cx="{n(cx)}" cy="{n(cy)}" rx="{n(rx)}" ry="{n(ry or rx * 0.14)}" fill="{EYE}" opacity="{op}"/>'


# ---------------------------------------------------------------- 1. 손 흔들기
def wave_css(D=2.4, pre="w"):
    c = []
    c.append(anim(".armR", pre + "A", D, [(0, rot(0)), (0.25, rot(-118)), (0.5, rot(-80)), (0.78, rot(-125)),
                                          (1.08, rot(-82)), (1.42, rot(-122)), (1.8, rot(-95)), (2.1, rot(0))]))
    c.append(anim(".head", pre + "H", D, [(0, rot(0)), (0.3, rot(-6)), (1.8, rot(-6)), (2.1, rot(0))]))
    c.append(anim(".pose", pre + "P", D, [(0, rot(0)), (0.5, rot(-2)), (1.1, rot(2)), (1.7, rot(-1.5)), (2.1, rot(0))]))
    s1, s0 = "scaleY(1)", "scaleY(.1)"
    c.append(anim(".eyes", pre + "E", D, [
        (0, {"opacity": 1, "transform": s1}), (0.24, {"opacity": 1, "transform": s1}),
        (0.26, {"opacity": 0, "transform": s1}), (1.9, {"opacity": 0, "transform": s1}),
        (1.92, {"opacity": 1, "transform": s1}), (2.15, {"opacity": 1, "transform": s1}),
        (2.22, {"opacity": 1, "transform": s0}), (2.29, {"opacity": 1, "transform": s1})]))
    c.append(anim(".smile", pre + "S", D, [(0, 0), (0.24, 0), (0.26, 1), (1.9, 1), (1.92, 0)], "opacity"))
    return "".join(c)


def make_wave():
    body = shadow(120, 186, 52) + place(35, 32, 170, robot())
    save_motion("wave", 240, 240, body, wave_css(), 0.5, "손을 흔드는 영민이")


# ---------------------------------------------------------------- 2. 종 울리기
def make_bell():
    D = 2.0
    bell = (
        f'<g class="vib" fill="none" stroke="{YELLOW_D}" stroke-width="2.5" stroke-linecap="round" opacity="0">'
        '<path d="M-17 5q-4 7 0 14M-22 2q-6 10 0 20"/><path d="M17 5q4 7 0 14M22 2q6 10 0 20"/></g>'
        f'<rect x="-2.5" y="-6" width="5" height="9" rx="2.5" fill="{YELLOW_D}"/>'
        f'<path d="M-10 17C-10 8-6 2 0 2S10 8 10 17l2.5 3.5h-25Z" fill="{YELLOW}"/>'
        f'<circle cy="23" r="3" fill="{YELLOW_D}"/>'
        '<path d="M-5.5 14c0-4 1.5-7 4-8" stroke="#fff" stroke-width="2" stroke-linecap="round" fill="none" opacity=".75"/>'
    )
    arm_extra = f'<g transform="translate(91 71) rotate(100)"><g class="bellS">{bell}</g></g>'
    badge = (f'<g class="badge"><circle cx="54" cy="-1" r="10" fill="{RED}"/>'
             '<rect x="52.2" y="-7.5" width="3.6" height="8" rx="1.8" fill="#fff"/>'
             '<circle cx="54" cy="4.2" r="2" fill="#fff"/></g>')
    css = "".join([
        ".bellS{transform-box:fill-box;transform-origin:50% 0%}.badge{transform-box:fill-box;transform-origin:50% 100%}",
        anim(".armR", "bA", D, [(0, rot(0)), (0.2, rot(-100)), (1.7, rot(-100)), (1.95, rot(0))]),
        anim(".bellS", "bS", D, [(0, rot(0)), (0.2, rot(0)), (0.3, rot(20)), (0.4, rot(-20)), (0.5, rot(18)),
                                 (0.6, rot(-18)), (0.7, rot(15)), (0.8, rot(-10)), (0.9, rot(0))]),
        anim(".vib", "bV", D, [(0, 0), (0.28, 0), (0.3, 1), (0.4, 0.3), (0.5, 1), (0.6, 0.3), (0.7, 1), (0.85, 0)], "opacity"),
        anim(".badge", "bB", D, [(0, "scale(0)"), (0.72, "scale(0)"), (0.82, "scale(1.3)"), (0.92, "scale(.88)"),
                                 (1.0, "scale(1)"), (1.75, "scale(1)"), (1.9, "scale(0)")]),
        anim(".eyes", "bE", D, [(0, "scale(1)"), (0.2, "scale(1.3)"), (0.75, "scale(1.3)"), (0.85, "scale(1)")]),
        anim(".head", "bH", D, [(0, "translateY(0px)"), (0.85, "translateY(0px)"), (0.95, "translateY(2.5px)"),
                                (1.05, "translateY(0px)"), (1.15, "translateY(2.5px)"), (1.25, "translateY(0px)")]),
    ])
    body = shadow(118, 196, 46) + place(38, 50, 158, robot(armR_front=True, armR_extra=arm_extra, front=badge))
    save_motion("bell", 240, 240, body, css, 1.0, "종을 울리며 알림을 알려 주는 영민이")


# ---------------------------------------------------------------- 3. 생각 중
def make_think():
    D = 2.0
    bubble = (
        f'<g fill="#fff" stroke="{EYE}" stroke-width="2.2">'
        '<circle cx="66" cy="22" r="2.2"/><circle cx="72" cy="13" r="3.4"/>'
        '<rect x="76" y="-15" width="42" height="25" rx="12.5"/></g>'
        f'<g class="dots" fill="{EYE}"><circle class="d1" cx="87" cy="-2.5" r="3"/>'
        '<circle class="d2" cx="97" cy="-2.5" r="3"/><circle class="d3" cx="107" cy="-2.5" r="3"/></g>'
        f'<path class="check" d="M88 -3l6 6 12-12" fill="none" stroke="{BLUE}" stroke-width="3.6" '
        'stroke-linecap="round" stroke-linejoin="round" stroke-dasharray="27 40" stroke-dashoffset="27"/>'
    )
    css = [
        anim(".armL", "tA", D, [(0, rot(0)), (0.2, rot(-121)), (1.55, rot(-121)), (1.75, rot(0))]),
        anim(".head", "tH", D, [(0, "rotate(0deg) translateY(0px)"), (0.2, "rotate(10deg) translateY(0px)"),
                                (1.55, "rotate(10deg) translateY(0px)"), (1.65, "rotate(0deg) translateY(0px)"),
                                (1.75, "rotate(0deg) translateY(2.5px)"), (1.85, "rotate(0deg) translateY(0px)")]),
        anim(".eyes", "tE", D, [(0, {"opacity": 1, "transform": "translateY(0px)"}),
                                (0.2, {"opacity": 1, "transform": "translateY(-2px)"}),
                                (1.55, {"opacity": 1, "transform": "translateY(-2px)"}),
                                (1.6, {"opacity": 1, "transform": "translateY(0px)"}),
                                (1.62, {"opacity": 0, "transform": "translateY(0px)"}),
                                (1.95, {"opacity": 0, "transform": "translateY(0px)"}),
                                (1.97, {"opacity": 1, "transform": "translateY(0px)"})]),
        anim(".smile", "tS", D, [(0, 0), (1.6, 0), (1.62, 1), (1.95, 1), (1.97, 0)], "opacity"),
        anim(".dots", "tD", D, [(0, 1), (1.55, 1), (1.6, 0), (1.95, 0)], "opacity"),
        anim(".check", "tC", D, [(0, 27), (1.6, 27), (1.75, 0), (1.93, 0), (1.97, 27)], "stroke-dashoffset"),
    ]
    for i in range(3):
        fr = [(0, "translateY(0px)")]
        for k in range(4):
            b = 0.1 + k * 0.36 + i * 0.1
            fr += [(b, "translateY(0px)"), (b + 0.08, "translateY(-3.5px)"), (b + 0.16, "translateY(0px)")]
        css.append(anim(f".d{i + 1}", f"tD{i}", D, fr))
    body = shadow(108, 206, 46) + place(28, 58, 158, robot(armL_front=True, front=bubble))
    save_motion("think", 240, 240, body, "".join(css), 1.8, "생각하다가 답을 찾은 영민이")


# ---------------------------------------------------------------- 4. 파일 안고 오기
def make_file():
    D = 2.8
    doc = (
        '<g class="doc">'
        f'<rect x="38" y="52" width="32" height="40" rx="4" fill="#fff" stroke="{EYE}" stroke-width="2.2"/>'
        f'<path d="M42 52h24a4 4 0 0 1 4 4v8H38v-8a4 4 0 0 1 4-4Z" fill="{RED}"/>'
        + text(BOLD, "PDF", 54, 61.6, 8.4, "#fff", 0.3, "middle")
        + '<path d="M44 70h20M44 76h20M44 82h13" stroke="#C5CFDC" stroke-width="2.6" stroke-linecap="round"/></g>'
    )
    dl = (f'<g class="dl"><circle cx="92" cy="40" r="10" fill="{BLUE}"/>'
          '<path d="M92 34.5v10M87.5 40.5l4.5 4.5 4.5-4.5" fill="none" stroke="#fff" stroke-width="2.6" '
          'stroke-linecap="round" stroke-linejoin="round"/></g>')
    lift = "translateY(-4px)"
    zero = "translateY(0px)"
    leg_l, leg_r, pose = [(0, zero)], [(0, zero)], [(0, zero)]
    for k in range(4):
        t = k * 0.45
        (leg_l if k % 2 == 0 else leg_r).extend([(t, zero), (t + 0.22, lift), (t + 0.45, zero)])
        pose.extend([(t, zero), (t + 0.22, "translateY(-3px)"), (t + 0.45, zero)])
    css = "".join([
        anim(".legL", "fL", D, leg_l), anim(".legR", "fR", D, leg_r), anim(".pose", "fP", D, pose),
        anim(".armL", "fAL", D, [(0, rot(-62)), (1.9, rot(-62)), (2.05, rot(-90)), (2.55, rot(-90)), (2.75, rot(-62))]),
        anim(".armR", "fAR", D, [(0, rot(62)), (1.9, rot(62)), (2.05, rot(90)), (2.55, rot(90)), (2.75, rot(62))]),
        ".doc,.dl{transform-box:fill-box;transform-origin:50% 50%}",
        anim(".doc", "fD", D, [(0, "translateY(0px) scale(1)"), (1.9, "translateY(0px) scale(1)"),
                               (2.05, "translateY(-6px) scale(1.22)"), (2.55, "translateY(-6px) scale(1.22)"),
                               (2.75, "translateY(0px) scale(1)")]),
        anim(".dl", "fB", D, [(0, {"opacity": 0, "transform": "scale(0)"}), (1.95, {"opacity": 0, "transform": "scale(0)"}),
                              (2.08, {"opacity": 1, "transform": "scale(1.2)"}), (2.16, {"opacity": 1, "transform": "scale(1)"}),
                              (2.28, {"opacity": .25, "transform": "scale(1)"}), (2.38, {"opacity": 1, "transform": "scale(1)"}),
                              (2.6, {"opacity": 1, "transform": "scale(1)"}), (2.7, {"opacity": 0, "transform": "scale(0)"})]),
        anim(".eyes", "fE", D, [(0, 1), (2.0, 1), (2.02, 0), (2.6, 0), (2.62, 1)], "opacity"),
        anim(".smile", "fS", D, [(0, 0), (2.0, 0), (2.02, 1), (2.6, 1), (2.62, 0)], "opacity"),
    ])
    body = shadow(118, 202, 46) + place(38, 54, 158, robot(armL_front=True, armR_front=True, front=doc + dl))
    save_motion("file", 240, 240, body, css, 2.2, "PDF 파일을 안고 와서 건네는 영민이")


# ---------------------------------------------------------------- 5. 공부하기
def make_study():
    """왼손으로 노트를 받치고 오른손 연필로 줄 세 개를 긋고 체크. 앞으로 나온 오른팔은 몸과 같은 색이라
    연필과 함께 옮겨도 어깨 이음새가 보이지 않는다."""
    D = 2.4
    L = 13
    note = (
        f'<g fill="#fff" stroke="{EYE}" stroke-width="1.8" stroke-linejoin="round">'
        '<rect x="23" y="61" width="23" height="24" rx="3"/><rect x="46" y="61" width="23" height="24" rx="3"/></g>'
        '<path d="M27 67h15M27 73h15M27 79h11" stroke="#C5CFDC" stroke-width="2.2" stroke-linecap="round"/>'
        + "".join(f'<path class="ln{i}" d="M51 {67 + 6 * i}h{L}" stroke="#3A74C9" stroke-width="2.2" '
                  f'stroke-linecap="round" stroke-dasharray="{L} 40" stroke-dashoffset="{L}"/>' for i in range(3))
    )
    pencil = (
        '<g class="pen">'
        f'<path d="M61.6 68.3L81 78" stroke="{YELLOW}" stroke-width="3.6" stroke-linecap="round"/>'
        f'<path d="M59 67l2.8 1.4" stroke="{EYE}" stroke-width="2" stroke-linecap="round"/>'
        '<path d="M80.2 77.6l1.6.8" stroke="#F49AA0" stroke-width="3.6" stroke-linecap="round"/></g>'
    )
    check = (f'<g class="ok fb"><circle cx="68" cy="58" r="6.5" fill="{BLUE}"/>'
             '<path class="tick" d="M64.8 58l2.2 2.2 4-4.4" fill="none" stroke="#fff" stroke-width="2" '
             'stroke-linecap="round" stroke-linejoin="round" stroke-dasharray="9 20" stroke-dashoffset="9"/></g>')
    X0 = -8  # 팔이 몸 안쪽에서 움직이도록 노트·연필을 왼쪽으로 옮긴 만큼
    move = [(0, (X0, 0))]
    for i in range(3):
        t = 0.15 + 0.6 * i
        move += [(t, (X0, 6 * i)), (t + 0.45, (X0 + L, 6 * i))]
    move += [(2.0, (X0 + 6, 4)), (2.3, (X0, 0))]
    pen_fr = [(t, f"translate({n(x)}px,{n(y)}px)") for t, (x, y) in move]
    arm_fr = [(t, f"translate({n(x)}px,{n(y)}px) rotate(55deg)") for t, (x, y) in move]
    css = [".armL{transform:rotate(-40deg)}",
           anim(".pen", "sP", D, pen_fr), anim(".armR", "sA", D, arm_fr),
           anim(".ok", "sO", D, [(0, "scale(0)"), (1.95, "scale(0)"), (2.07, "scale(1.25)"), (2.17, "scale(1)"),
                                 (2.3, "scale(1)"), (2.38, "scale(0)")]),
           anim(".tick", "sT", D, [(0, 9), (2.05, 9), (2.18, 0), (2.36, 0), (2.38, 9)], "stroke-dashoffset"),
           anim(".eyes", "sE", D, [(0, {"opacity": 1, "transform": "translateY(2px)"}),
                                   (1.98, {"opacity": 1, "transform": "translateY(2px)"}),
                                   (2.0, {"opacity": 0, "transform": "translateY(0px)"}),
                                   (2.33, {"opacity": 0, "transform": "translateY(0px)"}),
                                   (2.35, {"opacity": 1, "transform": "translateY(2px)"})]),
           anim(".smile", "sS", D, [(0, 0), (1.98, 0), (2.0, 1), (2.33, 1), (2.35, 0)], "opacity")]
    nod = [(0, "translateY(0px)")]
    for i in range(3):
        t = 0.15 + 0.6 * i
        nod += [(t, "translateY(0px)"), (t + 0.1, "translateY(1.6px)"), (t + 0.25, "translateY(0px)")]
    css.append(anim(".head", "sH", D, nod))
    for i in range(3):
        t = 0.15 + 0.6 * i
        css.append(anim(f".ln{i}", f"sL{i}", D, [(0, L), (t, L), (t + 0.45, 0), (2.33, 0), (2.38, L)], "stroke-dashoffset"))
    rb = robot(armL_front=True, armR_front=True, mid=note + pencil + check)
    body = shadow(118, 202, 46) + place(38, 54, 158, rb)
    save_motion("study", 240, 240, body, "".join(css), 2.2, "노트에 공부하는 영민이")


# ---------------------------------------------------------------- 6. 축하
def star_path(r=7, ri=3.2):
    pts = []
    for i in range(10):
        a = -math.pi / 2 + i * math.pi / 5
        rr = r if i % 2 == 0 else ri
        pts.append(f"{n(rr * math.cos(a))} {n(rr * math.sin(a))}")
    return "M" + "L".join(pts) + "Z"


SPARK = "M0 -6Q1 -1 6 0Q1 1 0 6Q-1 1 -6 0Q-1 -1 0 -6Z"


def make_celebrate():
    D = 2.2
    stars, css = [], []
    for i, ang in enumerate([-160, -125, -90, -55, -20]):
        a = math.radians(ang)
        dx, dy = 56 * math.cos(a), 56 * math.sin(a)
        col = YELLOW if i % 2 == 0 else FOUR[1 + i % 3]
        stars.append(f'<g transform="translate(54 46)"><path class="st{i} fb" d="{star_path()}" fill="{col}"/></g>')
        z = "translate(0px,0px) scale(0) rotate(0deg)"
        css.append(anim(f".st{i}", f"cS{i}", D, [
            (0, z), (0.55, z), (0.85, f"translate({n(dx)}px,{n(dy)}px) scale(1) rotate(40deg)"),
            (1.4, f"translate({n(dx * 1.15)}px,{n(dy * 1.15)}px) scale(.9) rotate(80deg)"),
            (1.7, f"translate({n(dx * 1.2)}px,{n(dy * 1.2)}px) scale(0) rotate(100deg)")]))
    base = []
    for i in range(8):
        x = 6 + i * 13.7
        y = 104 + (3 if i % 2 else 0)
        base.append(f'<g transform="translate({n(x)} {n(y)})"><path class="sp{i} fb" d="{SPARK}" fill="{FOUR[i % 4]}"/></g>')
        css.append(anim(f".sp{i}", f"cP{i}", D, [(0, "scale(.3)"), (0.3 + i * 0.12, "scale(.3)"),
                                                (0.5 + i * 0.12, "scale(1.15)"), (0.8 + i * 0.12, "scale(.3)")]))
    css += [
        anim(".pose", "cPo", D, [(0, "translateY(0px) scale(1,1)"), (0.35, "translateY(0px) scale(1.04,.9)"),
                                 (0.5, "translateY(-4px) scale(.97,1.05)"), (0.7, "translateY(-10px) scale(1,1)"),
                                 (0.95, "translateY(0px) scale(1.06,.92)"), (1.15, "translateY(0px) scale(1,1)")]),
        anim(".armL", "cAL", D, [(0, rot(0)), (0.4, rot(20)), (0.55, rot(115)), (1.5, rot(115)), (1.8, rot(0))]),
        anim(".armR", "cAR", D, [(0, rot(0)), (0.4, rot(-20)), (0.55, rot(-115)), (1.5, rot(-115)), (1.8, rot(0))]),
        anim(".legL", "cLL", D, [(0, rot(0)), (0.55, rot(12)), (0.9, rot(0))]),
        anim(".legR", "cLR", D, [(0, rot(0)), (0.55, rot(-12)), (0.9, rot(0))]),
        anim(".eyes", "cE", D, [(0, 1), (0.4, 1), (0.42, 0), (1.8, 0), (1.82, 1)], "opacity"),
        anim(".smile", "cSm", D, [(0, 0), (0.4, 0), (0.42, 1), (1.8, 1), (1.82, 0)], "opacity"),
    ]
    inner = "".join(base) + robot(front="".join(stars))
    body = place(41, 58, 158, inner)
    save_motion("celebrate", 240, 240, body, "".join(css), 0.7, "펄쩍 뛰며 축하하는 영민이")


# ---------------------------------------------------------------- 7. 날아가기
SCARF_BAND = f'<path d="M26 56Q54 63 82 56L82 62Q54 69 26 62Z" fill="{SCARF}"/>'
SCARF_TAIL_A = "M29 58C18 55 11 62 -1 57L-3 64C9 69 18 62 29 64Z"
SCARF_TAIL_B = "M29 58C18 61 10 54 -1 60L-2 66C10 62 18 67 29 64Z"


SCARF_DUR = 0.42


def scarf_tail():
    """펄럭이는 목도리 꼬리: 두 모양을 CSS로 번갈아 보인다(SMIL은 동작 줄이기 멈춤 규칙을 따르지 않는다)."""
    return (f'<path class="sa" fill="{SCARF}" d="{SCARF_TAIL_A}"/><path class="sb" fill="{SCARF}" d="{SCARF_TAIL_B}" opacity="0"/>'
            f'<path fill="#D9603F" d="M29 60C22 62 17 66 9 66L9 70C18 70 23 66 29 64Z"/>')


def scarf_css():
    half = SCARF_DUR / 2
    return (anim(".sa", "ySa", SCARF_DUR, [(0, 1), (half - .01, 1), (half, 0), (SCARF_DUR - .01, 0), (SCARF_DUR, 1)], "opacity", "linear")
            + anim(".sb", "ySb", SCARF_DUR, [(0, 0), (half - .01, 0), (half, 1), (SCARF_DUR - .01, 1), (SCARF_DUR, 0)], "opacity", "linear"))


def speed_lines(cls="speed"):
    lines = []
    rnd = random.Random(7)
    for i in range(10):
        x = 22 + i * 7 + rnd.uniform(-2, 2)
        y = 96 + rnd.uniform(0, 12)
        ln = rnd.uniform(22, 48)
        col = BODY if i % 3 else BLUE
        lines.append(f'<path class="fl" d="M{n(x)} {n(y)}v{n(ln)}" stroke="{col}" stroke-width="{2.6 if i % 2 else 1.8}" '
                     f'stroke-linecap="round" stroke-dasharray="14 10" opacity="{0.9 if i % 3 else 0.6}"/>')
    return f'<g class="{cls}" fill="none">' + "".join(lines) + "</g>"


ARM_NEAR = "#74AFDA"
FIST = ('<g class="fist fb"><circle cx="91" cy="27" r="12.5" fill="#74AFDA"/>'
        '<path d="M83.5 21.5q6-5.5 13.5-2" fill="none" stroke="#fff" stroke-width="2.4" stroke-linecap="round" opacity=".55"/>'
        '<path d="M84 31.5q3 2.6 7 2.4M90 33.8q3.6.2 6.2-2.2" fill="none" stroke="#4F8FC0" stroke-width="1.8" stroke-linecap="round"/></g>')
BROWS = f'<path class="brows" d="M39 37.2l8 1.3M69 37.2l-8 1.3" stroke="{EYE}" stroke-width="2.6" stroke-linecap="round" opacity="0"/>'
WINK = f'<path class="wink" d="M60.5 46q3.5-6 7 0" fill="none" stroke="{EYE}" stroke-width="3.5" stroke-linecap="round" opacity="0"/>'


def phone(screen, sub, frame=NAVY, rim="#2E335A"):
    return (
        f'<rect x="36" y="52" width="140" height="236" rx="28" fill="{frame}" stroke="{rim}" stroke-width="2"/>'
        f'<rect x="44" y="60" width="124" height="220" rx="21" fill="{screen}"/>'
        f'<rect x="56" y="82" width="54" height="8" rx="4" fill="{sub[0]}"/>'
        f'<rect x="56" y="100" width="72" height="16" rx="8" fill="{sub[1]}"/>'
        f'<rect x="94" y="124" width="62" height="16" rx="8" fill="{BLUE}" opacity=".85"/>'
        f'<rect x="56" y="148" width="82" height="16" rx="8" fill="{sub[1]}"/>'
        f'<rect x="90" y="66" width="32" height="7" rx="3.5" fill="{frame}"/>'
        f'<rect class="glow" x="44" y="60" width="124" height="220" rx="21" fill="#fff" opacity="0"/>'
    )


def make_fly(theme):
    D = 3.4
    F = [(0, (106, 236, .35, 0)), (0.45, (106, 240, .35, 0)), (0.6, (108, 232, .38, 5)), (1.0, (212, 138, .8, 28)),
         (1.8, (252, 112, 1.2, 30)), (2.1, (254, 106, 1.2, 24)), (2.4, (252, 112, 1.2, 18)),
         (2.75, (196, 70, .85, -12)), (3.05, (124, 150, .55, -14)), (3.4, (106, 236, .35, 0))]
    fly_fr = [(t, f"translate({n(cx - 62.5)}px,{n(cy - 62.5)}px) rotate({n(r)}deg) scale({n(s)})") for t, (cx, cy, s, r) in F]
    shards, css = [], []
    for i, (dx, dy, col) in enumerate([(30, -34, YELLOW), (44, -8, "#fff"), (14, -46, FOUR[2]), (48, -30, YELLOW)]):
        shards.append(f'<g transform="translate(156 128)"><path class="sh{i} fb" d="M0 -5L4 3L-4 3Z" fill="{col}"/></g>')
        z = "translate(0px,0px) scale(0) rotate(0deg)"
        css.append(anim(f".sh{i}", f"yS{i}", D, [(0, z), (0.58, z), (0.72, f"translate({dx * .5}px,{dy * .5}px) scale(1.2) rotate(90deg)"),
                                                (1.0, f"translate({dx}px,{dy}px) scale(.5) rotate(200deg)"),
                                                (1.1, f"translate({dx}px,{dy}px) scale(0) rotate(220deg)")]))
    sparks = []
    for i, (x, y, col) in enumerate([(330, 46, YELLOW), (186, 56, FOUR[2]), (334, 178, FOUR[3])]):
        sparks.append(f'<g transform="translate({x} {y})"><path class="ys{i} fb" d="{SPARK}" fill="{col}" transform="scale(1.6)"/></g>')
        t0 = 1.85 + i * 0.12
        css.append(anim(f".ys{i}", f"yK{i}", D, [(0, "scale(0)"), (t0, "scale(0)"), (t0 + 0.15, "scale(1.3)"),
                                                (t0 + 0.3, "scale(.8)"), (2.45, "scale(0)")]))
    css += [
        ".flyer{transform-origin:62.5px 62.5px}",
        anim(".flyer", "yF", D, fly_fr),
        anim(".pose", "yP", D, [(0, "scale(1,1)"), (0.2, "scale(1.06,.86)"), (0.5, "scale(1.06,.86)"),
                                (0.62, "scale(.95,1.08)"), (0.9, "scale(1,1)")]),
        anim(".armR", "yAR", D, [(0, "rotate(0deg) scale(1)"), (0.15, "rotate(25deg) scale(1)"), (0.55, "rotate(25deg) scale(1)"), (0.8, "rotate(-118deg) scale(1)"), (2.4, "rotate(-118deg) scale(1)"), (2.9, "rotate(0deg) scale(1)")]),
        anim(".armL", "yAL", D, [(0, rot(0)), (0.7, rot(-30)), (2.4, rot(-30)), (2.9, rot(0))]),
        anim(".legL", "yLL", D, [(0, rot(0)), (0.7, rot(32)), (2.4, rot(32)), (2.9, rot(0))]),
        anim(".legR", "yLR", D, [(0, "rotate(0deg) scale(1,1)"), (0.7, "rotate(48deg) scale(1,.72)"),
                                 (2.4, "rotate(48deg) scale(1,.72)"), (2.9, "rotate(0deg) scale(1,1)")]),
        anim(".head", "yH", D, [(0, "scale(1) rotate(0deg)"), (0.8, "scale(1.08) rotate(0deg)"), (1.8, "scale(1.08) rotate(0deg)"),
                                (1.9, "scale(1.08) rotate(-8deg)"), (2.35, "scale(1.08) rotate(-8deg)"), (2.6, "scale(1) rotate(0deg)")]),
        anim(".fist", "yFi", D, [(0, "scale(0)"), (0.62, "scale(0)"), (0.8, "scale(1.15)"), (0.95, "scale(1)"), (2.35, "scale(1)"), (2.6, "scale(0)")]),
        anim(".brows", "yB", D, [(0, 0), (0.1, 1), (1.8, 1), (1.85, 0)], "opacity"),
        anim(".eyeR", "yW", D, [(0, "scaleY(1)"), (1.9, "scaleY(1)"), (1.95, "scaleY(.1)"), (2.35, "scaleY(.1)"), (2.4, "scaleY(1)")]),
        anim(".wink", "yWk", D, [(0, 0), (1.9, 0), (1.95, 1), (2.35, 1), (2.4, 0)], "opacity"),
        anim(".speed", "ySp", D, [(0, 0), (0.85, 0), (1.0, 1), (1.7, 1), (1.9, 0)], "opacity"),
        anim(".fl", "yFl", 0.4, [(0, 0), (0.4, 24)], "stroke-dashoffset", "linear"),
        scarf_css(),
        anim(".glow", "yG", D, [(0, 0), (0.5, .45), (0.68, 0)], "opacity"),
        anim(".rshadow", "yRs", D, [(0, {"opacity": .22, "transform": "scale(1)"}), (1.0, {"opacity": .07, "transform": "scale(.45)"}),
                                     (2.9, {"opacity": .07, "transform": "scale(.45)"}), (3.4, {"opacity": .22, "transform": "scale(1)"})]),
    ]
    if theme == "light":
        ph = phone("#EAF3FB", ("#C8D9EC", "#FFFFFF"))
    else:
        ph = phone("#1E2240", ("#3A4070", "#2C3156"), rim="#3A3F6B")
    rb = robot(back=speed_lines() + scarf_tail(), front=SCARF_BAND + FIST, head_extra=BROWS + WINK)
    body = (ph + f'<ellipse class="rshadow fb" cx="106" cy="258" rx="22" ry="4.5" fill="{EYE}" opacity=".22"/>'
            + "".join(shards) + f'<g class="flyer">{place(0, 0, 125, rb)}</g>' + "".join(sparks))
    save_motion(f"fly-{theme}", 360, 300, body, "".join(css), 1.6, "폰 화면을 뚫고 날아오르는 영민이")


# ---------------------------------------------------------------- 배너
TAGLINE = "강의 마감·공지·파일을 챙겨 주는 학교생활 비서"


def four_bar(x, y, seg=52, gap=8, h=8):
    return "".join(f'<rect x="{n(x + i * (seg + gap))}" y="{n(y)}" width="{seg}" height="{h}" rx="{h / 2}" fill="{c}"/>'
                   for i, c in enumerate(FOUR))


def wordmark(x, y, main_fill, en_fill, size=112, anchor="start"):
    w_ko = BOLD.width("영민이", size)
    en_size = size * 0.36
    w_en = QS.width("Young Mini", en_size, en_size * 0.08)
    total = w_ko + 26 + w_en
    if anchor == "middle":
        x -= total / 2
    return (text(BOLD, "영민이", x, y, size, main_fill)
            + text(QS, "Young Mini", x + w_ko + 26, y - size * 0.06, en_size, en_fill, en_size * 0.08)), total


def make_banners():
    """맨 위 배너: 배경 없이 가운데 정렬(2026-12-11 사용자 선택 C). README가 <picture>로 라이트·다크를 고른다."""
    W, H = 1280, 420
    for theme in ("light", "dark"):
        main, en, tag = (NAVY, "#3A74C9", "#4E5968") if theme == "light" else ("#FFFFFF", BODY, "#C9D3F0")
        wm, _ = wordmark(W / 2, 268, main, en, size=96, anchor="middle")
        body = (shadow(640, 172, 60, 8, .12) + place(548, 0, 184, robot())
                + wm + text(SEMI, TAGLINE, W / 2, 330, 30, tag, anchor="middle")
                + four_bar(W / 2 - 116, 372))
        save(f"banner-{theme}.svg", svgdoc(W, H, body, wave_css(4.0), 0.5, "영민이 Young Mini. " + TAGLINE))


def make_social_preview():
    """저장소 소셜 미리보기(1280×640). 움직이지 않는 그림이라 손을 든 장면을 그대로 그린다."""
    W, H = 1280, 640
    bg = (f'<defs><linearGradient id="night" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{NAVY}"/>'
          '<stop offset="1" stop-color="#0F1124"/></linearGradient></defs>'
          f'<rect width="{W}" height="{H}" fill="url(#night)"/>')
    rnd = random.Random(3)
    stars = "".join(f'<circle cx="{n(rnd.uniform(30, W - 30))}" cy="{n(rnd.uniform(24, H - 24))}" '
                    f'r="{rnd.choice([1.0, 1.4, 1.9])}" fill="#fff" opacity="{rnd.choice([.35, .55, .8])}"/>' for _ in range(34))
    wm, _ = wordmark(W / 2, 430, "#FFFFFF", BODY, size=104, anchor="middle")
    still = ".armR{transform:rotate(-118deg)}.head{transform:rotate(-6deg)}.eyes{opacity:0}.smile{opacity:1}"
    body = (bg + stars + shadow(640, 312, 70, 9, .35) + place(532, 90, 216, robot())
            + wm + text(SEMI, TAGLINE, W / 2, 498, 34, "#C9D3F0", anchor="middle") + four_bar(W / 2 - 116, 548))
    save("social-preview.svg", f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}">'
                               f"<style>{BASE_CSS}{still}</style>{body}</svg>\n")


# ---------------------------------------------------------------- 구분선·아이콘·배지
def make_dividers():
    """구역 사이 구분선: 아이콘 4색 점이 물결처럼 이어진다(2026-12-11 사용자 선택). 배경이 없어 테마 판이 하나다."""
    W = 1200
    dots = "".join(f'<circle cx="{n(8 + i * 24)}" cy="{n(9 + 4 * math.sin(i / 2.2))}" r="{3.2 if i % 4 == 0 else 2.4}" fill="{FOUR[i % 4]}"/>'
                   for i in range(50))
    save("divider.svg", f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="18" viewBox="0 0 {W} 18">{dots}</svg>\n')


def make_icons():
    for name, (b, f, e) in ICON.items():
        s = (f'<svg xmlns="http://www.w3.org/2000/svg" width="72" height="52" viewBox="18 10 72 48">'
             f'<path d="{HEAD_D}" fill="{b}"/><rect x="31" y="32" width="46" height="26" rx="13" fill="{f}"/>'
             f'<circle cx="44" cy="45" r="3.5" fill="{e}"/><circle cx="64" cy="45" r="3.5" fill="{e}"/></svg>\n')
        save(f"head-{name}.svg", s)


ICON_PHONE = '<rect x="-7" y="-11" width="14" height="22" rx="3.5" fill="none" stroke="{c}" stroke-width="2.4"/><path d="M-2 7.5h4" stroke="{c}" stroke-width="2.4" stroke-linecap="round"/>'
ICON_PC = '<rect x="-11" y="-9" width="22" height="15" rx="2.5" fill="none" stroke="{c}" stroke-width="2.4"/><path d="M-5 11h10M0 6v5" stroke="{c}" stroke-width="2.4" stroke-linecap="round"/>'
ICON_DL = '<path d="M0 -7v11M-5 0l5 5 5-5M-7 9h14" fill="none" stroke="{c}" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>'


def badge(name, label, icon, fill, fg, arrow=True):
    size = 21
    tw = SEMI.width(label, size)
    W = int(24 + 26 + 12 + tw + (36 if arrow else 0) + 22)
    H = 58
    s = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}" role="img" aria-label="{label}">'
         f'<rect width="{W}" height="{H}" rx="{H / 2}" fill="{fill}"/>'
         f'<g transform="translate(37 29)">{icon.format(c=fg)}</g>'
         + text(SEMI, label, 62, 36.5, size, fg)
         + (f'<g transform="translate({W - 34} 28)">{ICON_DL.format(c=fg)}</g>' if arrow else "")
         + "</svg>\n")
    save(name, s)


def make_badges():
    for theme in ("light", "dark"):
        badge(f"badge-android-{theme}.svg", "Android 앱 받기", ICON_PHONE, BLUE, "#FFFFFF")
        badge(f"badge-windows-{theme}.svg", "Windows 앱 받기", ICON_PC, BLUE if theme == "light" else "#3D7DFF", "#FFFFFF")
        g_fill, g_fg = ("#E9EDF3", "#6B7684") if theme == "light" else ("#262B47", "#9AA3B8")
        badge(f"badge-ios-{theme}.svg", "iOS 출시 준비 중", ICON_PHONE, g_fill, g_fg, arrow=False)


# ---------------------------------------------------------------- 4단계 처음 설정
def make_steps():
    steps = ["학교 고르기", "학교 로그인", "ChatGPT 로그인", "알림 정하기"]
    for theme in ("light", "dark"):
        card, fg, sub, line = ("#F4F6FA", NAVY, "#6B7684", "#C9D6E6") if theme == "light" else ("#1E2240", "#FFFFFF", "#9AA3B8", "#3A4070")
        W, H = 1200, 150
        out = [f'<rect width="{W}" height="{H}" rx="24" fill="{card}"/>']
        xs = [150 + i * 300 for i in range(4)]
        out.append(f'<path d="M{xs[0]} 56H{xs[-1]}" stroke="{line}" stroke-width="4" stroke-dasharray="2 12" stroke-linecap="round"/>')
        for i, (x, label) in enumerate(zip(xs, steps)):
            out.append(f'<circle cx="{x}" cy="56" r="26" fill="{FOUR[i]}"/>')
            out.append(text(BOLD, str(i + 1), x, 66, 28, "#FFFFFF", anchor="middle"))
            out.append(text(SEMI, label, x, 116, 24, fg, anchor="middle"))
        s = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}" role="img" '
             f'aria-label="처음 설정 4단계: {", ".join(steps)}">' + "".join(out) + "</svg>\n")
        save(f"steps-{theme}.svg", s)


def main():
    global A
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", default=A, help="출력 폴더(기본 docs/readme)")
    A = os.path.abspath(ap.parse_args().out)
    for make in (make_wave, make_bell, make_think, make_file, make_study, make_celebrate):
        make()
    make_fly("light")
    make_fly("dark")
    make_banners()
    make_social_preview()
    make_dividers()
    make_icons()
    make_badges()
    make_steps()
    for k, v in SIZES.items():
        print(f"motion/{k}.svg {v / 1024:.1f}KB")


if __name__ == "__main__":
    main()
