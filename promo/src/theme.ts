import {Easing} from 'remotion';
export const theme = {
  c: {bg: '#100e0c', ink: '#f2ece1', dim: '#9c9387', green: '#c9f23a', amber: '#ffa43a', red: '#ff5c4a', card: '#181613'},
  font: 'Inter, sans-serif', display: 'Barlow Condensed, sans-serif',
  ease: {out: Easing.bezier(0.16, 1, 0.3, 1), inOut: Easing.bezier(0.65, 0, 0.35, 1), in: Easing.bezier(0.7, 0, 0.84, 0)},
  spring: {snappy: {damping: 16, stiffness: 170, mass: 0.6}, smooth: {damping: 22, stiffness: 90, mass: 1}},
} as const;
export const W = 1080, H = 1920, FPS = 30;
