#!/usr/bin/env python3
"""README '영민이와 보내는 하루' 장면을 Android 에뮬레이터에서 찍는다.

    python tools/readme-assets/capture_android.py --serial emulator-5554 [--scene home ...] [--theme light|dark ...]

디버그 APK(`gradlew :app:assembleDirectDebug`)가 설치돼 있어야 한다. 화면은 앱의 홍보용 디버그 화면
(HomePreviewActivity promo, ChatPreviewActivity, ScoreStatsPreviewActivity, TestNotifyReceiver promo)이라
저장소·네트워크·실제 계정 없이 지어낸 자료만 보인다. 상태 표시줄은 데모 모드(09:10, 배터리 가득)로 고정하고,
알림 장면에서는 영민이 것이 아닌 알림을 2시간 미뤄(snooze) 가린다.

AVD `ym-api36`(1080×2400, 시스템 언어 ko-KR) 기준이다. 알림창을 누르는 좌표도 이 화면 크기에 맞춰 있다.
결과: docs/readme/shots/android/{scene}-{theme}.gif(움직이는 장면, 가로 300) 또는 .png(한 화면에 다 들어가는
장면, 같은 모양을 2배 해상도로). GitHub 바탕색(라이트 #ffffff, 다크 #0d1117) 위에 모서리를 둥글게 깎고 그림자를 준다.
필요한 것: adb(ANDROID_HOME 또는 %LOCALAPPDATA%/Android/Sdk), ffmpeg, Pillow.
"""
import argparse
import os
import re
import shutil
import subprocess
import tempfile
import threading
import time
import xml.etree.ElementTree as ET

from PIL import Image, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.abspath(os.path.join(HERE, "..", "..", "docs", "readme", "shots", "android"))
PKG = "kr.snu.etlassistant.phase0"
DBG = "kr.snu.etlassistant.debug"
BG = {"light": (255, 255, 255), "dark": (13, 17, 23)}
WIDTH, RADIUS, PAD = 300, 30, 26  # 1배 기준. 정지 PNG는 2배로 만든다.
GIF_LIMIT = int(1.5 * 1024 * 1024)
PNG_LIMIT = 300 * 1024


class Adb:
    def __init__(self, serial):
        sdk = os.environ.get("ANDROID_HOME") or os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk")
        exe = os.path.join(sdk, "platform-tools", "adb.exe" if os.name == "nt" else "adb")
        self.base = [exe if os.path.exists(exe) else "adb", "-s", serial]

    def sh(self, *args, check=True):
        return subprocess.run(self.base + ["shell", *args], check=check, capture_output=True,
                              text=True, encoding="utf-8", errors="replace").stdout

    def pull(self, src, dst):
        subprocess.run(self.base + ["pull", src, dst], check=True, capture_output=True)

    def popen_shell(self, *args):
        return subprocess.Popen(self.base + ["shell", *args], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def screencap(self, dst):
        with open(dst, "wb") as fh:
            subprocess.run(self.base + ["exec-out", "screencap", "-p"], check=True, stdout=fh)


def demo_status_bar(adb):
    adb.sh("settings", "put", "global", "sysui_demo_allowed", "1")
    for extra in (["exit"], ["enter"], ["clock", "-e", "hhmm", "0910"],
                  ["battery", "-e", "level", "100", "-e", "plugged", "false"],
                  ["network", "-e", "wifi", "show", "-e", "level", "4", "-e", "fully", "true", "-e", "mobile", "hide"],
                  ["notifications", "-e", "visible", "false"]):
        adb.sh("am", "broadcast", "-a", "com.android.systemui.demo", "-e", "command", *extra)


def start(adb, activity, theme, *extras):
    adb.sh("am", "start", "-W", "-S", "-n", f"{PKG}/{DBG}.{activity}", "--es", "theme", theme, *extras)


def snooze_others(adb):
    """영민이 것이 아닌 알림(화면 잠금 설정, 에뮬레이터 키보드·시리얼 콘솔 등)을 2시간 미룬다."""
    keys = set(re.findall(r"key=(-?\d+\|(?!" + re.escape(PKG) + r"\|)[^|\s]+\|[^\s:]+)", adb.sh("dumpsys", "notification")))
    for key in keys:
        adb.sh("cmd", "notification", "snooze", "--for", "7200000", f"'{key}'", check=False)


def rows(adb):
    """알림창의 알림 줄마다 (제목들, 펼치기 버튼 중심 또는 None)."""
    adb.sh("uiautomator", "dump", "/sdcard/readme-ui.xml")
    root = ET.fromstring(adb.sh("cat", "/sdcard/readme-ui.xml"))
    out = []
    for row in root.iter("node"):
        if not row.get("resource-id", "").endswith("expandableNotificationRow"):
            continue
        titles = [n.get("text", "") for n in row.iter("node") if n.get("resource-id", "").endswith("/title")]
        button = next((n for n in row.iter("node") if n.get("resource-id", "").endswith("/expand_button")
                       and n.get("content-desc") == "펼치기"), None)
        center = None
        if button is not None:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", button.get("bounds")))
            center = ((x1 + x2) // 2, (y1 + y2) // 2)
        out.append((titles, center))
    return out


def expand(adb, title):
    """제목이 title로 시작하는 알림을 펼친다. 영민이 알림이 한 묶음이면 묶음부터 펼친다."""
    for _ in range(3):
        found = rows(adb)
        target = [c for t, c in found if any(x.startswith(title) for x in t)]
        if target:
            if target[0]:
                adb.sh("input", "tap", *map(str, target[0]))
            return
        group = next((c for t, c in found if c), None)
        if group is None:
            break
        adb.sh("input", "tap", *map(str, group))
        time.sleep(0.8)
    raise SystemExit(f"알림창에서 '{title}' 알림을 찾지 못했어요")


# 장면 함수는 화면을 띄우고 (녹화 중 동작 [(초, 함수)], 녹화 길이초, 자를 영역)을 돌려준다. 동작이 없으면 정지 PNG.
def scene_home(adb, theme):
    start(adb, "HomePreviewActivity", theme, "--es", "variant", "full", "--ez", "promo", "true")
    swipe = lambda: adb.sh("input", "swipe", "540", "1850", "540", "950", "900")
    return [(1.2, swipe), (3.4, swipe)], 6, None


def scene_notify(adb, theme):
    tag = f"{PKG}/{DBG}.TestNotifyReceiver"
    adb.sh("am", "broadcast", "-n", tag, "--es", "what", "promo_cancel")
    adb.sh("cmd", "statusbar", "collapse")
    adb.sh("input", "keyevent", "HOME")
    time.sleep(1.0)
    adb.sh("am", "broadcast", "-n", tag, "--es", "what", "promo")
    time.sleep(1.5)
    snooze_others(adb)
    adb.sh("cmd", "statusbar", "expand-notifications")
    time.sleep(2.0)
    return [(1.0, lambda: expand(adb, "eTL 브리핑"))], 7, (0, 0, 1080, 2000)


def scene_chat(variant):
    def run(adb, theme):
        start(adb, "ChatPreviewActivity", theme, "--es", "variant", variant)
        return [], 0, None
    return run


def scene_scores(adb, theme):
    start(adb, "ScoreStatsPreviewActivity", theme)
    return [], 0, None


SCENES = {
    "home": scene_home,
    "notify": scene_notify,
    "ask": scene_chat("deadlines"),
    "materials": scene_chat("materials"),
    "exam": scene_chat("exam"),
    "scores": scene_scores,
}


def framed(img, theme, width=WIDTH, scale=1):
    """화면 한 장을 가로 width×scale로 줄이고 둥근 모서리·그림자를 GitHub 바탕에 합성한다."""
    w, r, pad = width * scale, RADIUS * scale, PAD * scale
    img = img.convert("RGB")
    img = img.resize((w, round(img.height * w / img.width)), Image.LANCZOS)
    mask = Image.new("L", img.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, img.width - 1, img.height - 1), r, fill=255)
    canvas = Image.new("RGB", (img.width + pad * 2, img.height + pad * 2), BG[theme])
    shade = Image.new("L", canvas.size, 0)
    ImageDraw.Draw(shade).rounded_rectangle((pad, pad + 6 * scale, pad + img.width, pad + img.height + 6 * scale), r,
                                            fill=60 if theme == "light" else 140)
    shade = shade.filter(ImageFilter.GaussianBlur(11 * scale))
    canvas.paste(Image.new("RGB", canvas.size, (24, 44, 74) if theme == "light" else (0, 0, 0)), (0, 0), shade)
    if theme == "dark":  # 어두운 바탕에서 화면 가장자리가 묻히지 않게 얇은 테두리
        edge = Image.new("L", canvas.size, 0)
        ImageDraw.Draw(edge).rounded_rectangle((pad - scale, pad - scale, pad + img.width, pad + img.height), r + scale, fill=255)
        canvas.paste(Image.new("RGB", canvas.size, (48, 54, 61)), (0, 0), edge)
    canvas.paste(img, (pad, pad), mask)
    return canvas


def record(adb, actions, seconds, work):
    remote = "/sdcard/readme-shot.mp4"
    adb.sh("rm", "-f", remote, check=False)
    rec = adb.popen_shell("screenrecord", "--time-limit", str(seconds), "--bit-rate", "8000000", remote)
    time.sleep(0.3)
    timers = [threading.Timer(at, fn) for at, fn in actions]
    for t in timers:
        t.start()
    rec.wait()
    for t in timers:
        t.join()
    time.sleep(0.5)
    local = os.path.join(work, "shot.mp4")
    adb.pull(remote, local)
    return local


def to_gif(mp4, theme, crop, dst, work):
    for fps, width in ((12, WIDTH), (10, WIDTH), (10, 270)):
        frames, boxed = os.path.join(work, f"f{fps}{width}"), os.path.join(work, f"b{fps}{width}")
        for d in (frames, boxed):
            shutil.rmtree(d, ignore_errors=True)
            os.makedirs(d)
        subprocess.run(["ffmpeg", "-loglevel", "error", "-i", mp4, "-vf", f"fps={fps}", os.path.join(frames, "%03d.png")], check=True)
        names = sorted(os.listdir(frames))
        for i, name in enumerate(names + [names[-1]] * fps):  # 끝 장면을 1초 더 보여 주고 처음으로
            img = Image.open(os.path.join(frames, name))
            framed(img.crop(crop) if crop else img, theme, width).save(os.path.join(boxed, f"{i:03d}.png"))
        subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-framerate", str(fps), "-i", os.path.join(boxed, "%03d.png"),
                        "-vf", "split[a][b];[a]palettegen=max_colors=160:stats_mode=diff[p];"
                               "[b][p]paletteuse=dither=bayer:bayer_scale=4:diff_mode=rectangle",
                        "-loop", "0", dst], check=True)
        if os.path.getsize(dst) <= GIF_LIMIT:
            return f"{fps}fps {width}px"
    raise SystemExit(f"{dst}: 1.5MB를 넘어요")


def to_png(adb, theme, crop, dst, work):
    raw = os.path.join(work, "shot.png")
    adb.screencap(raw)
    img = Image.open(raw)
    img = framed(img.crop(crop) if crop else img, theme, scale=2)
    img.quantize(colors=256, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.NONE).save(dst, optimize=True)
    if os.path.getsize(dst) > PNG_LIMIT:
        raise SystemExit(f"{dst}: 300KB를 넘어요")
    return "2x"


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--serial", required=True)
    ap.add_argument("--scene", action="append", choices=list(SCENES))
    ap.add_argument("--theme", action="append", choices=["light", "dark"])
    args = ap.parse_args()
    adb = Adb(args.serial)
    os.makedirs(OUT, exist_ok=True)
    adb.sh("pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS", check=False)
    demo_status_bar(adb)
    try:
        for name in args.scene or list(SCENES):
            for theme in args.theme or ["light", "dark"]:
                adb.sh("cmd", "statusbar", "collapse")
                adb.sh("cmd", "uimode", "night", "yes" if theme == "dark" else "no")
                time.sleep(1.0)
                with tempfile.TemporaryDirectory() as work:
                    actions, seconds, crop = SCENES[name](adb, theme)
                    time.sleep(1.5)
                    for ext in (".gif", ".png"):
                        old = os.path.join(OUT, f"{name}-{theme}{ext}")
                        if os.path.exists(old):
                            os.remove(old)
                    if actions:
                        dst = os.path.join(OUT, f"{name}-{theme}.gif")
                        how = to_gif(record(adb, actions, seconds, work), theme, crop, dst, work)
                    else:
                        dst = os.path.join(OUT, f"{name}-{theme}.png")
                        how = to_png(adb, theme, crop, dst, work)
                    print(f"{os.path.relpath(dst)} {os.path.getsize(dst) // 1024}KB {how}", flush=True)
    finally:
        adb.sh("cmd", "statusbar", "collapse", check=False)
        adb.sh("am", "broadcast", "-n", f"{PKG}/{DBG}.TestNotifyReceiver", "--es", "what", "promo_cancel", check=False)
        adb.sh("cmd", "uimode", "night", "no", check=False)


if __name__ == "__main__":
    main()
