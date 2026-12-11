#!/usr/bin/env python3
"""Narration -> clips -> timeline.json. Every scene cut is derived from the clip lengths (voice-led), snapped to the 120 BPM beat grid (0.5 s)."""
import json, math, os, subprocess, sys, soundfile as sf
PY = '/root/free-av/venv/bin/python'; VO = os.path.expanduser('~/.claude/skills/free-av-kit/vo.py'); OUT = 'public/vo'
L = [  # id, text, extra gap (s) before the beat
 ('L0', "Your battery says forty percent.", 0), ('L1', "Nobody tells you why it dies.", 0.1),
 ('L2', "This is Batter. It learns your phone, and tells you why.", 1.9),
 ('N0', "Time left, with an honest range.", 0.2), ('N1', "Live current, power, volts and temperature.", 0.1), ('N2', "Can I make it? The chance you stay above ten percent.", 0.1), ('N3', "And why the last day looked like that.", 0.1),
 ('H0', "Every charge, shaded on the level chart.", 0.5), ('H1', "Screen-off drain and standby, told apart.", 0.1), ('H2', "A five-week heatmap of unusual days.", 0.1), ('H3', "Every charge rated gentle or stressful.", 0.1),
 ('I0', "Every forecast is scored against what really happened.", 0.5), ('I1', "It tunes its own memory and error band.", 0.1), ('I2', "A battery care score, for your habits.", 0.1), ('I3', "And self-experiments: twelve day tests of your settings.", 0.1),
 ('M0', "Charger scoreboard.", 0.5), ('M1', "What-if questions.", 0), ('M2', "Versus last week.", 0), ('M3', "Tracking health, and why it stopped.", 0), ('M4', "A weekly card to share.", 0), ('M5', "System state and health sources.", 0),
 ('C0', "How does it compare?", 0.5), ('C1', "Built-in screens are exact per app.", 0.1), ('C2', "AccuBattery and Battery Guru estimate, with ads or paid tiers.", 0.1), ('C3', "Batter adds scored forecasts, experiments, and explanations.", 0.1), ('C4', "It cannot cap charging or stop apps. It only tells you.", 0.1),
 ('E0', "Everything stays on your phone.", 0.6), ('E1', "Batter. A prototype, private by design.", 0.5),
]
os.makedirs(OUT, exist_ok=True); lines = []; prev_end = 0.0; G = 0.5; LEAD = 0.12
for i, (id_, text, gap) in enumerate(L):
    f = f'{OUT}/{id_}.wav'
    if not os.path.exists(f): subprocess.run([PY, VO, text, f, 'af_heart', '1.05'], check=True, capture_output=True)
    info = sf.info(f); dur = info.frames / info.samplerate
    start = 0.0 if i == 0 else math.ceil((prev_end + 0.25 + gap) / G - 1e-9) * G
    lines.append(dict(id=id_, text=text, start=start, vo=start + LEAD, dur=round(dur, 3))); prev_end = start + LEAD + dur
total = math.ceil((prev_end + 0.85) / G) * G
json.dump(dict(fps=30, total=total, lines=lines), open('public/timeline.json', 'w'), indent=1)
for l in lines: print(f"{l['id']} {l['start']:6.1f}s vo {l['vo']:6.2f}+{l['dur']:.2f}  {l['text'][:50]}")
print('total', total)
