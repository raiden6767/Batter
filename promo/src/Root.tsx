import React from 'react';
import {Composition, continueRender, delayRender, staticFile} from 'remotion';
import {Film} from './Film';
import tl from '../public/timeline.json';
import {W, H, FPS} from './theme';
export const Root: React.FC = () => <Composition id="Film" component={Film} width={W} height={H} fps={FPS} durationInFrames={Math.round(tl.total * FPS)} />;

// The display face is not installed in the render browser: load it from public/fonts and hold the render until it is ready.
const hold = delayRender('fonts');
new FontFace('Barlow Condensed', `url(${staticFile('fonts/BarlowCondensed-SemiBold.ttf')})`, {weight: '600'}).load().then((f) => { document.fonts.add(f); continueRender(hold); }).catch(() => continueRender(hold));
