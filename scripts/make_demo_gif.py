#!/usr/bin/env python3
"""Records docs/demo.gif: two real runs of the Demo class, drawn as a terminal.

Scene 1 is the cluster as it is. Scene 2 is the same program with one deliberate bug put in (the leader answers
a get from its own memory), which the linearizability checker catches. Both are run for real (mvn compile first);
only the drawing is synthetic. Needs Pillow, which is not a runtime dependency, and a JDK.
"""
import importlib.util
import pathlib
import shutil
import subprocess
import tempfile
import textwrap

from PIL import Image, ImageDraw, ImageFont

ROOT = pathlib.Path(__file__).resolve().parent.parent
W, H = 1000, 600
BG, BAR, FG, GREY, GREEN, ORANGE, BLUE, RED = "#0d1117", "#161b22", "#e6edf3", "#8b949e", "#3fb950", "#ff8c42", "#58a6ff", "#f85149"
CMD = "java -cp target/classes com.thiago.raft.sim.Demo"


def font(size):
    path = "/System/Library/Fonts/Menlo.ttc"
    if pathlib.Path(path).exists():
        return ImageFont.truetype(path, size)
    return ImageFont.load_default(size)


def demo(classes, seed):
    return subprocess.run(["java", "-cp", str(classes), "com.thiago.raft.sim.Demo", str(seed)],
                          capture_output=True, text=True, check=True).stdout.splitlines()


def mutated_classes(name, tmp):
    spec = importlib.util.spec_from_file_location("mutation_check", ROOT / "scripts/mutation_check.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    for n, _desc, path, old, new in mod.MUTATIONS:
        if n == name:
            src = tmp / "src"
            shutil.copytree(ROOT / "src/main/java", src)
            target = src / path.relative_to(ROOT / "src/main/java")
            text = target.read_text()
            assert text.count(old) == 1
            target.write_text(text.replace(old, new))
            out = tmp / "classes"
            out.mkdir()
            files = [str(p) for p in src.rglob("*.java")]
            subprocess.run(["javac", "-d", str(out)] + files, check=True)
            return out
    raise SystemExit("no such mutation")


def colour(line):
    if "VIOLATION" in line:
        return RED
    if "is leader" in line:
        return GREEN
    if "crashed" in line or "network cut" in line:
        return ORANGE
    if line.startswith("linearizable") or "invariant checks" in line:
        return GREEN
    if line.startswith("seed") or "elections" in line or "operations" in line:
        return BLUE
    return GREY


def main():
    tmp = pathlib.Path(tempfile.mkdtemp(prefix="raft-demo-"))
    try:
        good = demo(ROOT / "target/classes", 17)
        bad_classes = mutated_classes("stale_local_read", tmp)
        bad = demo(bad_classes, 3)
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    wrapped_bad = []
    for line in bad:
        wrapped_bad.extend(textwrap.wrap(line, 96, subsequent_indent="    ") or [""])
    scenes = [
        (f"{CMD} 17", good, "raft-lab: five nodes, crashes and partitions"),
        (f"{CMD} 3   # the leader answers reads from memory", wrapped_bad, "raft-lab: the same run with one bug put in"),
    ]
    f = font(16)
    line_h = 22
    rows = (H - 70) // line_h
    frames, durations = [], []

    def draw(title, cmd, lines, typing=None):
        img = Image.new("RGB", (W, H), BG)
        d = ImageDraw.Draw(img)
        d.rectangle([0, 0, W, 40], fill=BAR)
        for i, c in enumerate(("#ff5f56", "#ffbd2e", "#27c93f")):
            d.ellipse([16 + i * 22, 14, 28 + i * 22, 26], fill=c)
        d.text((W // 2, 20), title, fill=GREY, font=f, anchor="mm")
        y = 56
        prompt = "$ "
        shown_cmd = cmd if typing is None else typing + "█"
        d.text((24, y), prompt, fill=GREEN, font=f)
        d.text((24 + f.getlength(prompt), y), shown_cmd, fill=FG, font=f)
        y += line_h
        for text in lines[-(rows - 1):]:
            d.text((24, y), text, fill=colour(text), font=f)
            y += line_h
        return img

    for cmd, output, title in scenes:
        for n in range(0, len(cmd) + 1, 4):
            frames.append(draw(title, cmd, [], typing=cmd[:n]))
            durations.append(50)
        shown = []
        for i, line in enumerate(output):
            shown.append(line)
            frames.append(draw(title, cmd, shown))
            durations.append(260 if "is leader" in line or "network" in line or "crashed" in line else 120)
        durations[-1] = 3200
    out = ROOT / "docs" / "demo.gif"
    frames[0].save(out, save_all=True, append_images=frames[1:], duration=durations, loop=0, optimize=True)
    print(f"wrote {out} ({out.stat().st_size // 1024} KB, {len(frames)} frames)")


if __name__ == "__main__":
    main()
