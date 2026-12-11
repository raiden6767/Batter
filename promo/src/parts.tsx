import React from 'react';
import {AbsoluteFill, Img, interpolate, spring, staticFile, useCurrentFrame, useVideoConfig} from 'remotion';
import {theme, W, H, FPS} from './theme';
import {Line, words} from './time';
import t0j from '../public/tabs/tab0.json';
import t1j from '../public/tabs/tab1.json';
import t3j from '../public/tabs/tab3.json';
import t4j from '../public/tabs/tab4.json';
const TABJ: Record<number, {y: number; h: number}[]> = {0: t0j, 1: t1j, 3: t3j, 4: t4j};

const clamp = {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'} as const;
export const ease = (f: number, a: number, b: number, e = theme.ease.out) => interpolate(f, [a, b], [0, 1], {...clamp, easing: e});

/* ---------- world: ground, grade, grain, vignette ---------- */
const SEC: [number, number[]][] = [[0, [201, 242, 58]], [22.5, [255, 164, 58]], [33.5, [201, 242, 58]], [46, [255, 120, 70]], [59, [255, 164, 58]], [76, [201, 242, 58]]];
const secColor = (t: number) => { let c = SEC[0][1]; for (let i = 1; i < SEC.length; i++) { const k = Math.min(1, Math.max(0, (t - SEC[i][0]) / 1.2)); c = c.map((v, j) => v + (SEC[i][1][j] - v) * k); } return c.map(Math.round); };
export const Ground: React.FC = () => {
  const f = useCurrentFrame(); const col = secColor(f / FPS);
  const d1 = Math.sin(f / 90) * 60, d2 = Math.cos(f / 110) * 50;
  return (
    <AbsoluteFill style={{background: theme.c.bg}}>
      <div style={{position: 'absolute', width: 1500, height: 1500, borderRadius: '50%', top: -700, left: -250 + d1, background: `radial-gradient(circle, rgba(${col[0]},${col[1]},${col[2]},0.20), transparent 62%)`}} />
      <div style={{position: 'absolute', width: 1300, height: 1300, borderRadius: '50%', bottom: -700, right: -380 - d2, background: 'radial-gradient(circle, rgba(255,150,60,0.10), transparent 64%)'}} />
    </AbsoluteFill>
  );
};
export const Overlay: React.FC = () => {
  const f = useCurrentFrame();
  const noise = `url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='220' height='220'%3E%3Cfilter id='n'%3E%3CfeTurbulence type='fractalNoise' baseFrequency='0.9' numOctaves='2'/%3E%3C/filter%3E%3Crect width='100%25' height='100%25' filter='url(%23n)'/%3E%3C/svg%3E")`;
  return (
    <>
      <AbsoluteFill style={{pointerEvents: 'none', background: 'linear-gradient(180deg, rgba(0,0,0,0.12), transparent 26%, transparent 74%, rgba(0,0,0,0.22))'}} />
      <AbsoluteFill style={{pointerEvents: 'none', backgroundImage: noise, backgroundSize: '220px', backgroundPosition: `${(f * 7) % 220}px ${(f * 13) % 220}px`, opacity: 0.06, mixBlendMode: 'overlay'}} />
      <AbsoluteFill style={{pointerEvents: 'none', background: 'radial-gradient(ellipse at center, transparent 55%, rgba(0,0,0,0.38) 100%)'}} />
    </>
  );
};

/* ---------- captions: each word lands just before it is spoken ---------- */
export const Caption: React.FC<{ls: Line[]; t0: number; y?: number; size?: number; emph?: string[]; w?: number}> = ({ls, t0, y = 150, size = 72, emph = [], w = 900}) => {
  const f = useCurrentFrame(); const t = t0 + f / FPS;
  const active = [...ls].reverse().find((l) => l.start <= t + 1e-6) ?? ls[0];
  return (
    <div style={{position: 'absolute', left: (W - w) / 2, top: y, width: w, display: 'flex', flexWrap: 'wrap', columnGap: 18, rowGap: 4, fontFamily: theme.display, fontWeight: 600, fontSize: size * 1.12, lineHeight: 1.1, letterSpacing: -1.5, color: theme.c.ink}}>
      {words(active).map((wd, i) => {
        const p = spring({frame: f - (wd.t - 0.08 - t0) * FPS, fps: FPS, config: theme.spring.snappy});
        const hot = emph.includes(wd.w.toLowerCase().replace(/[^a-z-]/g, ''));
        return <span key={active.id + i} style={{display: 'inline-block', opacity: Math.min(1, p * 1.4), transform: `translateY(${(1 - p) * 34}px)`, color: hot ? theme.c.green : theme.c.ink}}>{wd.w}</span>;
      })}
    </div>
  );
};

/* ---------- the real UI, magnified: a camera on a window of the rendered app screen ---------- */
type Enter = 'rise' | 'crash' | 'cont' | 'left' | 'right';
const TABH: Record<number, number> = {0: 5534, 1: 6870, 3: 7000, 4: 7000};
export const TabShot: React.FC<{tab: number; y0: number; y1: number; focus: [number, number]; z: [number, number]; enter: Enter; hold?: boolean; dim?: boolean; bg: number; cy?: number}> = ({tab, y0, y1, focus, z, enter, hold, dim = true, bg, cy = 1010}) => {
  const f = useCurrentFrame(); const {durationInFrames: D} = useVideoConfig();
  const ch = y1 - y0; const Wh = ch > 1000 ? ch + 60 : Math.min(1380, Math.max(ch + 700, 1100));
  const ctx = (Wh - ch) / 2; const items = TABJ[tab]; const starts = items.map((i) => i.y - 10); const ends = items.map((i) => i.y + i.h + 10);
  // window edges snap inward to whole-card boundaries, so no card is cut mid-row
  let ya = Math.min(y0 - 10, Math.min(...starts.filter((v) => v >= y0 - ctx).concat([y0 - 10])));
  let yb = Math.max(y1 + 10, Math.max(...ends.filter((v) => v <= y1 + ctx).concat([y1 + 10])));
  ya = Math.max(0, ya); yb = Math.min(TABH[tab], yb);
  const s = Math.min(1040 / 1179, 1140 / (yb - ya)); const wpx = 1179 * s; const hpx = (yb - ya) * s;
  const body = D - (hold ? 0 : 8);
  const zoom = z[0] + (z[1] - z[0]) * ease(f, 0, body, theme.ease.inOut);
  const e = enter === 'cont' ? 1 : ease(f, 0, 10);
  const ex = hold ? 0 : ease(f, D - 8, D, theme.ease.in);
  let tx = 0, ty = 0, sc = 1, ry = 0;
  if (enter === 'rise') { ty = (1 - e) * 220; sc = 1 + (1 - e) * 0.1; }
  if (enter === 'crash') { sc = 1 + (1 - e) * 0.9; }
  if (enter === 'left' || enter === 'right') { const k = enter === 'left' ? -1 : 1; tx = k * (1 - e) * 280; ry = -k * (1 - e) * 12; }
  const op = enter === 'cont' ? 1 : Math.min(1, e * 3);
  const src = staticFile(`tabs/tab${tab}.png`);
  const top = (y0 - ya) * s, bot = (yb - y1) * s;
  const lit = dim ? ease(f, 6, 18) : 0;
  const ring = dim ? 0.95 - 0.55 * ease(f, 8, 40) : 0;
  const fy = ((y0 - ya) + focus[1] * ch) / (yb - ya);
  return (
    <>
      <div style={{position: 'absolute', inset: 0, opacity: 0.16, transform: `scale(1.9) translateY(${-f * 0.35}px)`, backgroundImage: `url(${staticFile(`cards/bg${bg}.png`)})`, backgroundSize: '100% auto', backgroundRepeat: 'no-repeat', filter: 'saturate(0.7)'}} />
      <div style={{position: 'absolute', left: (W - wpx) / 2, top: cy - hpx / 2, width: wpx, height: hpx, perspective: 2600, opacity: op * (1 - ex), transform: `translate(${tx}px, ${ty - ex * 110}px) scale(${sc * (1 - ex * 0.04)}) rotateY(${ry}deg)`}}>
        <div style={{position: 'relative', width: '100%', height: '100%', transformOrigin: `${focus[0] * 100}% ${fy * 100}%`, transform: `scale(${zoom})`, borderRadius: 14, overflow: 'hidden', boxShadow: '0 50px 110px -30px rgba(0,0,0,0.8), 0 0 0 1.5px rgba(255,255,255,0.07)'}}>
          <Img src={src} style={{position: 'absolute', left: 0, top: -ya * s, width: wpx, display: 'block', filter: `brightness(${1 - 0.58 * lit})`}} />
          {dim && <Img src={src} style={{position: 'absolute', left: 0, top: -ya * s, width: wpx, display: 'block', clipPath: `inset(${top}px 0 ${bot}px 0 round 10px)`}} />}
          {dim && <div style={{position: 'absolute', left: 14 * s, right: 14 * s, top: top, bottom: bot, borderRadius: 10, boxShadow: `0 0 0 3px rgba(201,242,58,${ring})`}} />}
        </div>
      </div>
    </>
  );
};

/* ---------- a value pulled off the real card, big enough to read on a phone ---------- */
export const Chip: React.FC<{text: string; at: number; t0: number; y?: number}> = ({text, at, t0, y = 1688}) => {
  const f = useCurrentFrame(); const p = spring({frame: f - (at - t0) * FPS, fps: FPS, config: theme.spring.snappy});
  return (
    <div style={{position: 'absolute', left: 0, width: W, top: y, display: 'flex', justifyContent: 'center', opacity: Math.min(1, p * 1.6), transform: `translateY(${(1 - p) * 40}px) scale(${0.9 + 0.1 * p})`}}>
      <div style={{maxWidth: 960, textAlign: 'center', padding: '22px 42px', borderRadius: 10, background: 'rgba(16,14,12,0.94)', boxShadow: `0 0 0 2.5px ${theme.c.green}, 0 24px 60px rgba(0,0,0,0.6)`, fontFamily: theme.display, fontWeight: 600, fontSize: 62, lineHeight: 1.1, letterSpacing: 0, color: theme.c.ink}}>{text}</div>
    </div>
  );
};

/* ---------- hook: the number that lies, then the phone dies ---------- */
export const Hook: React.FC<{t0: number; l1: Line; die: number; end: number; cap: Line[]}> = ({t0, l1, die, end, cap}) => {
  const f = useCurrentFrame(); const t = t0 + f / FPS;
  const drain = interpolate(t, [l1.start + 0.3, die], [40, 1], {...clamp, easing: theme.ease.in});
  const pct = t < l1.start + 0.3 ? 40 : Math.round(drain);
  const e = ease(f, 0, 10); const dead = t >= die; const gone = ease(t * FPS, die * FPS, die * FPS + 4);
  const col = pct > 25 ? theme.c.amber : theme.c.red;
  const jit = t > l1.start + 0.3 && !dead ? Math.sin(f * 2.3) * (1 + (40 - pct) * 0.08) : 0;
  const lineP = ease(t, die + 0.35, end - 0.1, theme.ease.inOut);
  return (
    <AbsoluteFill>
      {!dead && (
        <AbsoluteFill style={{opacity: 1 - gone, transform: `scaleY(${1 - gone * 0.99})`}}>
          <div style={{position: 'absolute', left: 0, width: W, top: 330, textAlign: 'center', fontFamily: theme.font, fontWeight: 800, fontSize: 460, letterSpacing: -18, color: col, fontVariantNumeric: 'tabular-nums', transform: `translateX(${jit}px) scale(${1 + (1 - e) * 2.2})`, opacity: Math.min(1, e * 4), lineHeight: 1}}>{pct}<span style={{fontSize: 240, letterSpacing: -6}}>%</span></div>
          <svg width={W} height={400} style={{position: 'absolute', top: 960}}>
            <rect x={250} y={110} width={520} height={190} rx={34} fill="none" stroke="rgba(255,255,255,0.7)" strokeWidth={9} />
            <rect x={780} y={165} width={26} height={80} rx={8} fill="rgba(255,255,255,0.7)" />
            <rect x={268} y={128} width={Math.max(6, 484 * pct / 100)} height={154} rx={20} fill={col} />
          </svg>
          <Caption ls={cap} t0={t0} y={1390} size={62} emph={['why']} />
        </AbsoluteFill>
      )}
      {dead && (
        <svg width={W} height={H} style={{position: 'absolute'}}>
          <g opacity={0.55 + 0.35 * Math.max(0, Math.sin((t - die) * 9) * Math.exp(-((t - die) % 0.62) * 3))} transform={`translate(0 ${-110})`}>
            <rect x={250} y={1010} width={520} height={190} rx={34} fill="none" stroke={theme.c.red} strokeWidth={9} />
            <rect x={780} y={1065} width={26} height={80} rx={8} fill={theme.c.red} />
          </g>
          <path d="M 80 1000 C 260 1000, 300 1150, 420 1150 S 560 900, 700 900 S 880 1010, 1000 960" fill="none" stroke={theme.c.green} strokeWidth={10} strokeLinecap="round" pathLength={1} strokeDasharray={1} strokeDashoffset={1 - lineP} style={{filter: `drop-shadow(0 0 18px ${theme.c.green})`}} />
        </svg>
      )}
    </AbsoluteFill>
  );
};

/* ---------- comparison: a table that fills as the sentence is spoken ---------- */
type Cell = [string, 'g' | 'a' | 'd'];
const COL = {g: theme.c.green, a: theme.c.amber, d: theme.c.dim};
export const Table: React.FC<{t0: number; rows: {label: string; at: number; cells: [Cell, Cell, Cell]; cellAt?: [number, number, number]}[]; head: number; ls: Line[]; lit: number}> = ({t0, rows, head, ls, lit}) => {
  const f = useCurrentFrame(); const t = t0 + f / FPS;
  const pop = (at: number) => spring({frame: f - (at - t0) * FPS, fps: FPS, config: theme.spring.snappy});
  const X = [60, 400, 614, 828]; const CW = 192; const top = 540; const RH = 160;
  const hp = pop(head);
  return (
    <>
      <Caption ls={ls} t0={t0} y={150} size={64} emph={['estimate', 'ads', 'cannot', 'scored']} />
      <div style={{position: 'absolute', top: top, left: 0, width: W, opacity: hp, transform: `translateY(${(1 - hp) * 30}px)`, fontFamily: theme.font, fontSize: 25, fontWeight: 600, color: theme.c.dim, lineHeight: 1.2}}>
        {['Built-in battery screen', 'AccuBattery / Battery Guru', 'Batter'].map((h, i) => (
          <div key={h} style={{position: 'absolute', left: X[i + 1], width: CW, textAlign: 'center', color: i === 2 ? theme.c.green : theme.c.dim, fontWeight: i === 2 ? 800 : 600, fontSize: i === 2 ? 38 : 27}}>{h}</div>
        ))}
      </div>
      {rows.map((r, i) => {
        const p = pop(r.at); const y = top + 100 + i * RH;
        return (
          <div key={r.label} style={{position: 'absolute', top: y, left: 40, width: W - 80, height: RH - 18, borderRadius: 26, background: 'rgba(255,255,255,0.045)', opacity: Math.min(1, p * 1.5), transform: `translateY(${(1 - p) * 40}px)`, fontFamily: theme.font, boxShadow: i === lit ? `0 0 0 2px ${theme.c.amber}` : 'none'}}>
            <div style={{position: 'absolute', left: 20, top: 0, height: '100%', width: 320, display: 'flex', alignItems: 'center', fontSize: 36, fontWeight: 650, color: theme.c.ink, lineHeight: 1.15}}>{r.label}</div>
            {r.cells.map((c, j) => {
              const cp = r.cellAt ? pop(r.cellAt[j]) : 1;
              return <div key={j} style={{position: 'absolute', left: X[j + 1] - 40, top: 14, width: CW, height: RH - 46, display: 'flex', alignItems: 'center', justifyContent: 'center', textAlign: 'center', borderRadius: 18, fontSize: j === 2 ? 35 : 31, fontWeight: j === 2 ? 800 : 650, color: COL[c[1]], opacity: cp, transform: `scale(${0.85 + 0.15 * cp})`, background: j === 2 && c[1] === 'g' ? 'rgba(59,229,159,0.13)' : j === 2 && c[1] === 'a' ? 'rgba(245,165,36,0.13)' : 'transparent'}}>{c[0]}</div>;
            })}
          </div>
        );
      })}
      <div style={{position: 'absolute', left: 60, top: 540 + 100 + rows.length * RH + 8, fontFamily: theme.font, fontSize: 28, color: theme.c.dim, opacity: hp * 0.9}}>Other apps' columns come from their public descriptions, not from tests.</div>
    </>
  );
};

/* ---------- ending ---------- */
export const Wordmark: React.FC<{ls: Line[]; t0: number}> = ({ls, t0}) => {
  const f = useCurrentFrame(); const {durationInFrames: D} = useVideoConfig();
  const e = ease(f, 0, 9); const out = ease(f, D - 12, D, theme.ease.in); const drift = (1 + 0.07 * ease(f, 0, D, theme.ease.inOut)) * (1 - 0.1 * out);
  const sub = ease(f, 14, 28);
  return (
    <AbsoluteFill style={{alignItems: 'center', justifyContent: 'center', opacity: 1 - 0.7 * out}}>
      <div style={{transform: `scale(${drift * (1 + (1 - e) * 2.4)})`, opacity: Math.min(1, e * 4), fontFamily: theme.display, fontWeight: 600, fontSize: 380, letterSpacing: -4, color: theme.c.green, textShadow: `0 0 90px rgba(201,242,58,0.35)`, lineHeight: 1}}>Batter</div>
      <div style={{marginTop: 40, fontFamily: theme.font, fontWeight: 600, fontSize: 58, color: theme.c.ink, opacity: sub, transform: `translateY(${(1 - sub) * 18}px)`}}>A prototype. Private by design.</div>
      <div style={{marginTop: 22, fontFamily: theme.font, fontWeight: 500, fontSize: 38, color: theme.c.dim, opacity: sub * 0.9}}>Screens in this film use demo data.</div>
    </AbsoluteFill>
  );
};

/* ---------- a generated image (the share card), framed like the app windows ---------- */
export const Pic: React.FC<{src: string; enter: Enter}> = ({src, enter}) => {
  const f = useCurrentFrame(); const {durationInFrames: D} = useVideoConfig(); const e = ease(f, 0, 10); const ex = ease(f, D - 8, D, theme.ease.in);
  const k = enter === 'left' ? -1 : 1; const wpx = 900, hpx = 1125;
  return (
    <div style={{position: 'absolute', left: (W - wpx) / 2, top: 560, width: wpx, height: hpx, opacity: Math.min(1, e * 3) * (1 - ex), transform: `translate(${k * (1 - e) * 280 + k * ex * 120}px, 0) rotate(${(1 - e) * k * 3}deg) scale(${1 + 0.05 * ease(f, 0, D, theme.ease.inOut)})`, borderRadius: 14, overflow: 'hidden', boxShadow: '0 50px 110px -30px rgba(0,0,0,0.9), 0 0 0 2px rgba(201,242,58,0.5)'}}>
      <Img src={staticFile(src)} style={{width: '100%', height: '100%', display: 'block'}} />
    </div>
  );
};
