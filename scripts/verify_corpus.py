#!/usr/bin/env python3
"""Pixel verifier for the corpus report.

Board: every cell centre (median of an interior5x5 sample, max channel >130)
must match the detector grid. Pieces: each claimed cell centre (3x3 mean,
distance from slot background) must be piece-coloured, each unclaimed cell and
each ring probe must be background; confident empty slots must have <3% piece
pixels. Usage: verify_corpus.py [report] [corpus-dir]
"""
import os
import re
import sys

from PIL import Image

report_path = sys.argv[1] if len(sys.argv) > 1 else os.path.expanduser(
    "~/corpus_report.txt")
corpus_dir = sys.argv[2] if len(sys.argv) > 2 else os.path.expanduser("~/corpus")

report = open(report_path).read()
blocks = report.split("========== ")[1:]


def med(v):
    v = sorted(v)
    return v[len(v) // 2]


def dist(p, bg):
    return sum((p[i] - bg[i]) ** 2 for i in range(3)) ** 0.5


fails = 0
for bi, blk in enumerate(blocks, 1):
    fname = blk.split()[0]
    im = Image.open(os.path.join(corpus_dir, fname)).convert("RGB")
    lines = blk.splitlines()
    gstrs = [l.strip() for l in lines if re.fullmatch(r"  [█·]{8}", l)]
    board_det = [l.replace("█", "#").replace("·", ".") for l in gstrs[:8]]
    gm = re.search(r"📐 1220×2712 \| TL\(([\d.]+),([\d.]+)\).*?BR\(([\d.]+),([\d.]+)\)", blk)
    v = list(map(float, gm.groups()))
    l, t, r_, b = v[0], v[1], v[2], v[3]
    cw = (r_ - l) / 8
    ch = (b - t) / 8
    board_true = []
    for ri in range(8):
        row = ""
        for ci in range(8):
            samples = [im.getpixel((int(l + (ci + 0.30 + xx * 0.10) * cw),
                                    int(t + (ri + 0.30 + yy * 0.10) * ch)))
                       for yy in range(5) for xx in range(5)]
            m3 = tuple(med([p[i] for p in samples]) for i in range(3))
            row += "#" if max(m3) > 130 else "."
        board_true.append(row)
    board_ok = board_det == board_true
    slots = [(0, 410), (410, 815), (815, 1220)]
    stats = []
    for x0, x1 in slots:
        px = [im.getpixel((x, y)) for y in range(1930, 2330, 4)
              for x in range(x0, x1, 4)]
        bg = tuple(med([p[i] for p in px]) for i in range(3))
        stats.append((bg, x0, x1))
    piece_fails = []
    for i, l2 in enumerate(lines):
        m = re.match(r"P(\d): (\d+)x(\d+):([01]+) confidence=([\d.]+) pitch=([\d.]+)", l2)
        me = re.match(r"P(\d): empty confidence=([\d.]+)", l2)
        if m:
            idx = int(m.group(1)) - 1
            meta = None
            for j in range(i + 1, min(i + 12, len(lines))):
                mm = re.search(r"anchor=(\d+),(\d+) source=(-?\d+),(-?\d+)", lines[j])
                if mm:
                    meta = mm
                    break
            if not meta:
                piece_fails.append((idx + 1, "NOSOURCE"))
                continue
            rows = int(m.group(2))
            cols = int(m.group(3))
            bits = m.group(4)
            pitch = float(m.group(6))
            ar, ac = int(meta.group(1)), int(meta.group(2))
            sx, sy = int(meta.group(3)), int(meta.group(4))
            bg, x0, x1 = stats[idx]

            def cell_state(rr, cc):
                cx = int(round(sx + (cc - ac) * pitch))
                cy = int(round(sy + (rr - ar) * pitch))
                if not (0 <= cx < im.width and 0 <= cy < im.height):
                    return None
                smp = [im.getpixel((x, y)) for y in range(cy - 1, cy + 2)
                       for x in range(cx - 1, cx + 2)]
                mean = tuple(med([p[i] for p in smp]) for i in range(3))
                return dist(mean, bg)

            wrong = []
            for rr in range(rows):
                for cc in range(cols):
                    want = bits[rr * cols + cc] == "1"
                    dd = cell_state(rr, cc)
                    if dd is None:
                        wrong.append((rr, cc, want, "oob"))
                        continue
                    if want and dd <= 38:
                        wrong.append((rr, cc, want, round(dd)))
                    if not want and dd > 45:
                        wrong.append((rr, cc, want, round(dd)))
            for rr in (-1, rows):
                for cc in range(cols):
                    dd = cell_state(rr, cc)
                    if dd is not None and dd >= 48:
                        wrong.append((rr, cc, "missed-ring", round(dd)))
            for cc in (-1, cols):
                for rr in range(rows):
                    dd = cell_state(rr, cc)
                    if dd is not None and dd >= 48:
                        wrong.append((rr, cc, "missed-ring", round(dd)))
            if wrong:
                piece_fails.append((idx + 1, wrong))
        elif me:
            idx = int(me.group(1)) - 1
            bg, x0, x1 = stats[idx]
            cnt = sum(1 for y in range(1930, 2330, 3) for x in range(x0, x1, 3)
                      if dist(im.getpixel((x, y)), bg) > 45)
            area = ((2330 - 1930) // 3) * ((x1 - x0) // 3)
            if cnt >= area * 0.03:
                piece_fails.append((idx + 1, "EMPTY-FAIL", cnt, area))
    line = "=== %02d board=%s" % (bi, "OK" if board_ok else "FAIL")
    if piece_fails:
        line += " pieces=%s" % piece_fails
        fails += 1
    if not board_ok:
        line += " DET:" + " ".join(board_det) + " TRUE:" + " ".join(board_true)
        fails += 1
    print(line)
print("FRAMES WITH FAILURES:", fails)
sys.exit(1 if fails else 0)
