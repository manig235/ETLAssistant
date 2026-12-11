"""README 그림 검사: 무게 상한, 외부 참조 없음, 동작 줄이기, README 경로, 생성기 재현성.

    python -m unittest discover -s tools/readme-assets -p "test_*.py"
"""
import os
import re
import subprocess
import sys
import tempfile
import unittest

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
ASSETS = os.path.join(ROOT, "docs", "readme")
README = os.path.join(ROOT, "README.md")
GEN = os.path.join(ROOT, "tools", "readme-assets", "gen.py")

KB = 1024
MB = 1024 * KB
MOTIONS = ["wave", "bell", "think", "file", "study", "celebrate", "fly-light", "fly-dark"]


def svgs():
    for base, _, files in os.walk(ASSETS):
        for f in files:
            if f.endswith(".svg"):
                yield os.path.join(base, f)


def read(path):
    with open(path, encoding="utf-8") as fh:
        return fh.read()


def lf(path):
    with open(path, "rb") as fh:
        return fh.read().replace(b"\r\n", b"\n")


def local(ref):
    return not re.match(r"^(https?:|mailto:|#)", ref)


class ReadmeAssets(unittest.TestCase):
    def test_all_motions_exist(self):
        missing = [m for m in MOTIONS if not os.path.isfile(os.path.join(ASSETS, "motion", m + ".svg"))]
        self.assertEqual(missing, [])

    def test_svg_budget(self):
        heavy = [(p, os.path.getsize(p)) for p in svgs() if os.path.getsize(p) > 30 * KB]
        self.assertEqual(heavy, [])

    def test_motions_have_reduced_motion(self):
        for m in MOTIONS:
            p = os.path.join(ASSETS, "motion", m + ".svg")
            if os.path.isfile(p):
                self.assertIn("prefers-reduced-motion", read(p), m)

    def test_motions_have_no_smil(self):
        # SMIL(<animate>)은 prefers-reduced-motion 멈춤 규칙(CSS)을 따르지 않는다.
        smil = [m for m in MOTIONS if re.search(r"<animate|<set\b", read(os.path.join(ASSETS, "motion", m + ".svg")))]
        self.assertEqual(smil, [])

    def test_no_external_refs(self):
        bad = re.compile(r"""(?:href|src)\s*=\s*["']https?:|url\(\s*["']?https?:""")
        hits = [p for p in svgs() if bad.search(read(p))]
        self.assertEqual(hits, [])

    def test_readme_refs(self):
        text = read(README)
        refs = re.findall(r"""(?:src|srcset|href)\s*=\s*["']([^"']+)["']""", text)
        refs += re.findall(r"\]\(([^)\s]+)\)", text)
        missing = [r for r in refs if local(r) and not os.path.exists(os.path.join(ROOT, r))]
        self.assertEqual(missing, [])

        darks = {}
        for block in re.findall(r"<picture>(.*?)</picture>", text, re.S):
            src = re.search(r"""<img[^>]*\bsrc\s*=\s*["']([^"']+)""", block).group(1)
            alt = re.search(r"""srcset\s*=\s*["']([^"']+)""", block).group(1)
            self.assertEqual(alt, src.replace("-light.", "-dark."), f"<picture> 쌍이 맞지 않음: {src}")
            darks[src] = alt
        light = dark = 0
        imgs = re.findall(r"""<img[^>]*\bsrc\s*=\s*["']([^"']+)""", text)
        for r in set(imgs):
            if not local(r):
                continue
            size = os.path.getsize(os.path.join(ROOT, r))
            light += size
            dark += os.path.getsize(os.path.join(ROOT, darks.get(r, r)))
        self.assertLessEqual(light, 12 * MB)
        self.assertLessEqual(dark, 12 * MB)

        for base, _, files in os.walk(ASSETS):
            for f in files:
                p = os.path.join(base, f)
                if f.endswith(".png"):
                    self.assertLessEqual(os.path.getsize(p), 300 * KB, p)
                if f.endswith(".gif"):
                    self.assertLessEqual(os.path.getsize(p), int(1.5 * MB), p)

    def test_generator_reproducible(self):
        self.assertTrue(os.path.isfile(GEN), "tools/readme-assets/gen.py 없음")
        with tempfile.TemporaryDirectory() as out:
            subprocess.run([sys.executable, "-I", GEN, "--out", out], check=True, capture_output=True)
            diff = []
            for base, _, files in os.walk(out):
                for f in files:
                    if not f.endswith(".svg"):
                        continue
                    got = os.path.join(base, f)
                    rel = os.path.relpath(got, out)
                    want = os.path.join(ASSETS, rel)
                    # core.autocrlf=true인 체크아웃은 CRLF로 풀리므로 줄바꿈만 맞춰 비교한다.
                    if not os.path.isfile(want) or lf(got) != lf(want):
                        diff.append(rel)
            self.assertEqual(diff, [])


if __name__ == "__main__":
    unittest.main()
