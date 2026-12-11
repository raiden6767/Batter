import {Easing} from 'remotion';
export const theme = {
  c: {bg: '#05100c', ink: '#f3f7f5', dim: '#8fa8a0', green: '#3be59f', amber: '#f5a524', red: '#ff5d5d', card: '#0f1b2d'},
  font: 'Inter, sans-serif',
  ease: {out: Easing.bezier(0.16, 1, 0.3, 1), inOut: Easing.bezier(0.65, 0, 0.35, 1), in: Easing.bezier(0.7, 0, 0.84, 0)},
  spring: {snappy: {damping: 16, stiffness: 170, mass: 0.6}, smooth: {damping: 22, stiffness: 90, mass: 1}},
} as const;
export const W = 1080, H = 1920, FPS = 30;
