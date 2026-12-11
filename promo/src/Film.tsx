import React from 'react';
import {AbsoluteFill, Sequence, interpolate, useCurrentFrame, useVideoConfig} from 'remotion';
import {Ground, Overlay, Caption, TabShot, Hook, Table, Wordmark, Chip, Pic} from './parts';
import {line, lines, total, fr, wordT} from './time';
import {theme} from './theme';

type Scene = {ids: string[]; render: (p: {t0: number; ls: typeof lines}) => React.ReactNode; cont?: boolean; hold?: boolean};
const card = (tab: number, y0: number, y1: number, focus: [number, number], z: [number, number], enter: any, bg: number, emph: string[] = [], opt: {hold?: boolean; dim?: boolean; cy?: number; chip?: [string, string, number]} = {}) =>
  ({t0, ls}: {t0: number; ls: typeof lines}) => (<><TabShot tab={tab} y0={y0} y1={y1} focus={focus} z={z} enter={enter} bg={bg} hold={opt.hold} dim={opt.dim} cy={opt.cy} /><Caption ls={ls} t0={t0} emph={emph} />{opt.chip && <Chip text={opt.chip[1]} at={wordT(opt.chip[0], opt.chip[2])} t0={t0} />}</>);

const A = (id: string, i: number) => wordT(id, i);
const G: Scene[] = [
  {ids: ['L0', 'L1'], render: ({t0, ls}) => <Hook t0={t0} l1={line('L1')} die={4.5} end={line('L2').start} cap={ls} />},
  {ids: ['L2'], hold: true, render: card(0, 200, 990, [0.5, 0.4], [1, 1.03], 'crash', 0, ['batter.', 'why'], {hold: true, dim: false})},
  {ids: ['N0'], cont: true, render: card(0, 200, 990, [0.5, 0.8], [1.03, 1.1], 'cont', 0, ['honest'], {dim: false, chip: ['N0', 'Likely 3 h 50 min to 10 h', 3]})},
  {ids: ['N1'], render: card(0, 1004, 1592, [0.5, 0.5], [1, 1.1], 'rise', 0, [], {chip: ['N1', '−412 mA · −1.61 W · 3.90 V · 30.0 °C', 5]})},
  {ids: ['N2'], render: card(0, 1829, 2532, [0.5, 0.5], [1, 1.08], 'rise', 0, ['ten'], {chip: ['N2', '90% chance of staying above 10%', 5]})},
  {ids: ['N3'], render: card(0, 3259, 3671, [0.5, 0.5], [1, 1.1], 'rise', 0, [], {chip: ['N3', 'Used 90 points over 20 h', 2]})},
  {ids: ['H0'], render: card(1, 347, 1331, [0.5, 0.5], [1, 1.07], 'rise', 1)},
  {ids: ['H1'], render: card(1, 1367, 1770, [0.5, 0.25], [1, 1.1], 'rise', 1, [], {chip: ['H1', '12.0 %/h screen on · 0.69 %/h standby', 1]})},
  {ids: ['H2'], render: card(1, 2497, 3351, [0.5, 0.55], [1, 1.1], 'rise', 1, ['unusual'], {chip: ['H2', 'Red = drained more than your usual', 2]})},
  {ids: ['H3'], render: card(1, 4282, 5000, [0.5, 0.3], [1, 1.1], 'rise', 1, ['gentle', 'stressful'], {dim: false, chip: ['H3', 'peak 300 mA · max 30.0 °C · gentle', 3]})},
  {ids: ['I0'], render: card(3, 638, 1845, [0.5, 0.1], [1, 1.12], 'rise', 3, ['scored'], {hold: true, dim: false, chip: ['I0', 'The range held the real answer 78% of the time', 3]})},
  {ids: ['I1'], cont: true, render: card(3, 638, 1845, [0.5, 0.4], [1.12, 1.2], 'cont', 3, ['tunes'], {dim: false, chip: ['I1', 'forecasts nudged −31%', 4]})},
  {ids: ['I2'], render: card(3, 2217, 2611, [0.5, 0.5], [1, 1.1], 'rise', 3, [], {chip: ['I2', '58 / 100 this week', 3]})},
  {ids: ['I3'], render: card(3, 5552, 6807, [0.5, 0.2], [1, 1.1], 'rise', 3, ['twelve'], {dim: false, chip: ['I3', '12 days: with it, then without', 2]})},
  {ids: ['M0'], render: card(1, 5936, 6350, [0.5, 0.5], [1.02, 1.12], 'left', 1, [], {chip: ['M0', '+22 %/h · 10 charges', 1]})},
  {ids: ['M1'], render: card(3, 4575, 5074, [0.5, 0.5], [1.02, 1.12], 'right', 3, [], {chip: ['M1', '9 h 45 min left', 0]})},
  {ids: ['M2'], render: card(3, 1881, 2181, [0.5, 0.5], [1.02, 1.12], 'left', 3, [], {chip: ['M2', '57% vs 117% used', 1]})},
  {ids: ['M3'], render: card(4, 2790, 3350, [0.5, 0.5], [1.02, 1.12], 'right', 4, [], {chip: ['M3', 'Tracked 97% of the last 7 days', 2]})},
  {ids: ['M4'], render: ({t0, ls}) => (<><Pic src="sharecard.png" enter="left" /><Caption ls={ls} t0={t0} /><Chip text="Level, chart and drain, as one image" at={wordT('M4', 1)} t0={t0} /></>)},
  {ids: ['M5'], render: card(4, 4338, 5127, [0.5, 0.5], [1.02, 1.12], 'right', 4, [], {chip: ['M5', 'Throttling: none · Doze: awake', 2]})},
  {ids: ['C0', 'C1', 'C2', 'C3', 'C4'], render: ({t0, ls}) => (
    <Table t0={t0} ls={ls} head={line('C0').vo} lit={6} rows={[
      {label: 'Per-app attribution', at: line('C1').vo, cells: [['Exact (system)', 'g'], ['Estimate', 'a'], ['Estimate', 'a']], cellAt: [A('C1', 3), A('C2', 4), A('C2', 4) + 0.15]},
      {label: 'Internet and ads', at: A('C2', 6), cells: [['System', 'd'], ['Ads / Pro', 'a'], ['None', 'g']]},
      {label: 'Personal forecast + range', at: A('C3', 2), cells: [['Generic', 'd'], ['Basic', 'a'], ['Scored range', 'g']]},
      {label: 'Self-experiments', at: A('C3', 4), cells: [['None', 'd'], ['None', 'd'], ['Yes', 'g']]},
      {label: 'Why was today worse?', at: A('C3', 6), cells: [['None', 'd'], ['None', 'd'], ['Yes', 'g']]},
      {label: 'Standby cause hints', at: A('C3', 6) + 0.25, cells: [['None', 'd'], ['None', 'd'], ['Yes', 'g']]},
      {label: 'Cap charging at 80%', at: A('C4', 2), cells: [['Yes (OEM)', 'g'], ['No', 'd'], ['Alert only', 'a']], cellAt: [A('C4', 2), A('C4', 2), A('C4', 10)]},
    ]} />)},
  {ids: ['E0'], render: card(4, 6686, 6904, [0.5, 0.5], [1.02, 1.12], 'rise', 4, ['phone.'], {hold: true, chip: ['E0', 'Stays on this phone', 1]})},
  {ids: ['E1'], hold: true, render: ({t0, ls}) => <Wordmark ls={ls} t0={t0} />},
];

/** the outgoing scene (captions, table) leaves in the 8 frames it overlaps its successor */
const Fade: React.FC<{ov: boolean; children: React.ReactNode}> = ({ov, children}) => {
  const f = useCurrentFrame(); const {durationInFrames: D} = useVideoConfig();
  const o = ov ? interpolate(f, [D - 8, D - 5], [1, 0], {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'}) : 1;
  return <AbsoluteFill style={{opacity: o}}>{children}</AbsoluteFill>;
};

export const Film: React.FC = () => {
  const starts = G.map((s) => line(s.ids[0]).start);
  return (
    <AbsoluteFill style={{background: theme.c.bg}}>
      <Ground />
      {G.map((s, i) => {
        const a = starts[i]; const b = i + 1 < G.length ? starts[i + 1] : total;
        const nextCont = i + 1 < G.length && G[i + 1].cont;
        const dur = fr(b) - fr(a) + (nextCont || i + 1 === G.length ? 0 : 8);
        const ls = s.ids.map(line);
        return <Sequence key={s.ids[0]} from={fr(a)} durationInFrames={dur}><Fade ov={dur > fr(b) - fr(a)}>{s.render({t0: a, ls})}</Fade></Sequence>;
      })}
      <Overlay />
    </AbsoluteFill>
  );
};
