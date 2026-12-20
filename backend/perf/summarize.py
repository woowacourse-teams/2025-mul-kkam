#!/usr/bin/env python3
"""results/*/result.txt를 읽어 본 측정(run*)의 중앙값과 최소~최대를 표로 출력한다."""
import glob, os, re, statistics, sys
root = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), 'results')
rows = []
for f in sorted(glob.glob(os.path.join(root, '*', 'result.txt'))):
    runs = []
    oom = False
    for line in open(f):
        if 'PERF_OOM' in line or 'OutOfMemoryError' in line:
            oom = True
        m = re.search(r'label=(\S+) members=(\d+) phase=(run\d+) elapsedMs=([\d.]+) heapPeakMiB=([\d.]+) youngGc=(\d+) oldGc=(\d+) concurrentGc=(\d+) saved=(\d+)', line)
        if m:
            runs.append(m.groups())
    name = os.path.basename(os.path.dirname(f))
    if not runs:
        rows.append((name, 'OOM' if oom else '실행 기록 없음'))
        continue
    def col(i, cast=float):
        v = [cast(r[i]) for r in runs]
        return statistics.median(v), min(v), max(v)
    t, h, y, o = col(3), col(4), col(5), col(6)
    saved = {r[8] for r in runs}
    rows.append((name, f"n={len(runs)} 시간 {t[0]/1000:.2f}s ({t[1]/1000:.2f}~{t[2]/1000:.2f}) | 힙 최고 {h[0]:.0f}MiB ({h[1]:.0f}~{h[2]:.0f}) | GC young {y[0]:g} ({y[1]:g}~{y[2]:g}) old {o[0]:g} ({o[1]:g}~{o[2]:g}) | 저장 {','.join(sorted(saved))}{' | OOM' if oom else ''}"))
for name, text in rows:
    print(f"{name}\t{text}")
