import type {Caption} from '@remotion/captions';
import React, {useCallback, useEffect, useState} from 'react';
import {
  AbsoluteFill,
  Easing,
  interpolate,
  Sequence,
  staticFile,
  useCurrentFrame,
  useDelayRender,
  useVideoConfig,
} from 'remotion';
import {colors} from './SceneShell';

const CaptionCard: React.FC<{caption: Caption}> = ({caption}) => {
  const frame = useCurrentFrame();
  const {fps} = useVideoConfig();
  const duration = Math.max(1, ((caption.endMs - caption.startMs) / 1000) * fps);

  return (
    <AbsoluteFill style={{pointerEvents: 'none'}}>
      <div
        style={{
          position: 'absolute',
          left: 60,
          right: 60,
          bottom: 66,
          minHeight: 62,
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          padding: '10px 24px',
          boxSizing: 'border-box',
          borderRadius: 18,
          border: `1px solid ${colors.line}`,
          background: 'rgba(3, 9, 19, 0.94)',
          boxShadow: '0 14px 42px rgba(0,0,0,.36)',
          color: '#F8FAFC',
          fontFamily: '"Microsoft YaHei", "Noto Sans SC", Arial, sans-serif',
          fontSize: 29,
          fontWeight: 700,
          lineHeight: 1.32,
          textAlign: 'center',
          opacity: interpolate(frame, [0, 4, duration - 4, duration], [0, 1, 1, 0], {
            extrapolateLeft: 'clamp',
            extrapolateRight: 'clamp',
            easing: [Easing.bezier(0.16, 1, 0.3, 1), Easing.linear, Easing.bezier(0.7, 0, 0.84, 0)],
          }),
          translate: interpolate(frame, [0, 5], ['0px 10px', '0px 0px'], {
            extrapolateLeft: 'clamp',
            extrapolateRight: 'clamp',
            easing: Easing.bezier(0.16, 1, 0.3, 1),
          }),
        }}
      >
        {caption.text}
      </div>
    </AbsoluteFill>
  );
};

export const CaptionTrack: React.FC = () => {
  const [captions, setCaptions] = useState<Caption[] | null>(null);
  const {delayRender, continueRender, cancelRender} = useDelayRender();
  const [handle] = useState(() => delayRender('Loading Capstone captions'));
  const {fps} = useVideoConfig();

  const loadCaptions = useCallback(async () => {
    try {
      const response = await fetch(staticFile('captions.zh.json'));
      if (!response.ok) {
        throw new Error(`Caption request failed: ${response.status}`);
      }
      setCaptions((await response.json()) as Caption[]);
      continueRender(handle);
    } catch (error) {
      cancelRender(error instanceof Error ? error : new Error(String(error)));
    }
  }, [cancelRender, continueRender, handle]);

  useEffect(() => {
    void loadCaptions();
  }, [loadCaptions]);

  if (!captions) {
    return null;
  }

  return (
    <AbsoluteFill>
      {captions.map((caption, index) => {
        const from = Math.floor((caption.startMs / 1000) * fps);
        const durationInFrames = Math.max(1, Math.ceil(((caption.endMs - caption.startMs) / 1000) * fps));
        return (
          <Sequence key={`${caption.startMs}-${index}`} from={from} durationInFrames={durationInFrames} premountFor={fps}>
            <CaptionCard caption={caption} />
          </Sequence>
        );
      })}
    </AbsoluteFill>
  );
};

export const ProgressBar: React.FC = () => {
  const frame = useCurrentFrame();
  const {durationInFrames} = useVideoConfig();
  return (
    <div style={{position: 'absolute', left: 0, right: 0, bottom: 0, height: 5, background: 'rgba(148,163,184,.18)'}}>
      <div
        style={{
          height: '100%',
          width: `${interpolate(frame, [0, durationInFrames - 1], [0, 100], {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'})}%`,
          background: `linear-gradient(90deg, ${colors.cyan}, ${colors.blue})`,
        }}
      />
    </div>
  );
};
