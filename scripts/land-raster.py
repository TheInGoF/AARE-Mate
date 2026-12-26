#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Land raster for the range line on the dashboard's map (app/src/main/assets/dash/land.bin).

Source: Natural Earth 1:10m land (public domain), as TopoJSON from the npm package world-atlas 2.0.2 (land-10m.json).
Usage:  python3 scripts/land-raster.py land-10m.json land.bin
Format: zlib stream of rows from north to south, one bit per cell (1 = land), highest bit first, each row on whole bytes.
Frame:  12 W to 42 E, 34 N to 72 N; 60 cells per degree of longitude, 120 per degree of latitude (about 1 km).
"""
import json
import sys
import zlib

import numpy as np

W, E, S, N = -12, 42, 34, 72
PER_LON, PER_LAT = 60, 120

t = json.load(open(sys.argv[1]))
sx, sy = t["transform"]["scale"]
tx, ty = t["transform"]["translate"]
arcs = [np.cumsum(np.array(a), axis=0) * (sx, sy) + (tx, ty) for a in t["arcs"]]
nx, ny = (E - W) * PER_LON, (N - S) * PER_LAT
cross = [[] for _ in range(ny)]
for g in t["objects"]["land"]["geometries"]:
    for poly in ([g["arcs"]] if g["type"] == "Polygon" else g["arcs"]):
        for ring in poly:
            p = np.concatenate([arcs[i] if i >= 0 else arcs[~i][::-1] for i in ring])
            if p[:, 1].max() < S or p[:, 1].min() > N:
                continue
            x, y = (p[:, 0] - W) * PER_LON, (N - p[:, 1]) * PER_LAT     # grid units, y down
            for x0, y0, x1, y1 in zip(x, y, x[1:], y[1:]):
                a, b = sorted((y0, y1))
                for j in range(max(0, int(np.ceil(a - 0.5))), min(ny, int(np.ceil(b - 0.5)))):   # rows whose middle is crossed
                    cross[j].append(x0 + (j + 0.5 - y0) * (x1 - x0) / (y1 - y0))
grid = np.zeros((ny, nx), bool)
for j, c in enumerate(cross):
    c.sort()
    for a, b in zip(c[::2], c[1::2]):
        grid[j, max(0, int(np.ceil(a - 0.5))):max(0, min(nx, int(np.ceil(b - 0.5))))] = True
data = zlib.compress(np.packbits(grid, axis=1).tobytes(), 9)
open(sys.argv[2], "wb").write(data)
print(f"{nx} x {ny} cells, land {grid.mean():.1%}, {len(data)} bytes")
