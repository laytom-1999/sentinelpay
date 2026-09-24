import React from 'react';
import {AbsoluteFill, Easing, Img, Interactive, interpolate, useCurrentFrame, useVideoConfig} from 'remotion';

export const colors = {
  ink: '#F8FAFC',
  muted: '#A8B3C7',
  cyan: '#35D0BA',
  blue: '#74A7FF',
  amber: '#F7B955',
  red: '#FF7474',
  panel: 'rgba(10, 22, 40, 0.86)',
  line: 'rgba(148, 163, 184, 0.22)',
};

export const SceneShell: React.FC<{
  eyebrow: string;
  title: string;
  caption: string;
  section: string;
  children: React.ReactNode;
}> = ({eyebrow, title, caption, section, children}) => {
  const frame = useCurrentFrame();
  const {fps} = useVideoConfig();

  return (
    <AbsoluteFill style={{
      background: 'radial-gradient(circle at 78% 14%, #17345A 0%, #081426 42%, #050B14 100%)',
      color: colors.ink,
      fontFamily: '"Microsoft YaHei", "Noto Sans SC", Arial, Helvetica, sans-serif',
      padding: '50px 60px 145px',
      overflow: 'hidden',
      display: 'grid',
      gridTemplateRows: 'auto minmax(0, 1fr)',
      rowGap: 16,
    }}>
      <div style={{position: 'absolute', inset: 0, opacity: 0.18, backgroundImage: 'linear-gradient(rgba(116,167,255,.12) 1px, transparent 1px), linear-gradient(90deg, rgba(116,167,255,.12) 1px, transparent 1px)', backgroundSize: '46px 46px'}} />
      <header style={{position: 'relative'}}>
        <div style={{display: 'flex', alignItems: 'center', justifyContent: 'space-between'}}>
          <div style={{fontSize: 18, fontWeight: 700, letterSpacing: 2.2, color: colors.cyan}}>{eyebrow}</div>
          <div style={{fontSize: 16, color: colors.muted, letterSpacing: 1}}>SENTINELPAY / {section}</div>
        </div>
        <Interactive.Div
          name="Scene title"
          style={{
            fontSize: 56,
            fontWeight: 800,
            lineHeight: 1.04,
            letterSpacing: -1.8,
            margin: '10px 0 0',
            maxWidth: 1120,
            opacity: interpolate(frame, [0, 0.7 * fps], [0, 1], {
              extrapolateLeft: 'clamp',
              extrapolateRight: 'clamp',
              easing: Easing.bezier(0.16, 1, 0.3, 1),
            }),
            translate: interpolate(frame, [0, 0.7 * fps], ['0px 20px', '0px 0px'], {
              extrapolateLeft: 'clamp',
              extrapolateRight: 'clamp',
              easing: Easing.bezier(0.16, 1, 0.3, 1),
            }),
          }}
        >
          {title}
        </Interactive.Div>
        <div style={{fontSize: 17, color: colors.muted, marginTop: 8}}>{caption}</div>
      </header>
      <main style={{position: 'relative', minHeight: 0, overflow: 'hidden'}}>{children}</main>
    </AbsoluteFill>
  );
};

export const Panel: React.FC<{children: React.ReactNode; style?: React.CSSProperties}> = ({children, style}) => (
  <div style={{background: colors.panel, border: `1px solid ${colors.line}`, borderRadius: 20, boxShadow: '0 22px 70px rgba(0,0,0,.30)', ...style}}>{children}</div>
);

export const Pill: React.FC<{children: React.ReactNode; tone?: 'cyan' | 'blue' | 'amber' | 'red'}> = ({children, tone = 'cyan'}) => {
  const toneColor = {cyan: colors.cyan, blue: colors.blue, amber: colors.amber, red: colors.red}[tone];
  return <span style={{display: 'inline-flex', padding: '7px 12px', borderRadius: 999, border: `1px solid ${toneColor}80`, background: `${toneColor}18`, color: toneColor, fontSize: 17, fontWeight: 700}}>{children}</span>;
};

export const EvidenceLine: React.FC<{label: string; value: string; delay?: number}> = ({label, value, delay = 0}) => {
  const frame = useCurrentFrame();
  const opacity = interpolate(frame, [delay, delay + 16], [0, 1], {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'});
  const x = interpolate(frame, [delay, delay + 16], [18, 0], {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'});
  return <div style={{display: 'grid', gridTemplateColumns: '190px 1fr', gap: 12, padding: '12px 0', borderBottom: `1px solid ${colors.line}`, opacity, translate: `${x}px 0px`}}><span style={{color: colors.muted, fontSize: 18}}>{label}</span><span style={{fontSize: 19, fontWeight: 700}}>{value}</span></div>;
};

export const BrowserFrame: React.FC<{src: string; alt: string; children?: React.ReactNode; imageStyle?: React.CSSProperties}> = ({src, alt, children, imageStyle}) => (
  <Panel style={{padding: 10, height: '100%', boxSizing: 'border-box', overflow: 'hidden'}}>
    <div style={{height: 30, display: 'flex', alignItems: 'center', gap: 7, paddingLeft: 8}}>
      <i style={{width: 10, height: 10, borderRadius: 20, background: '#FF6B6B'}} />
      <i style={{width: 10, height: 10, borderRadius: 20, background: '#FFD166'}} />
      <i style={{width: 10, height: 10, borderRadius: 20, background: '#35D0BA'}} />
      <span style={{marginLeft: 14, color: colors.muted, fontSize: 14}}>localhost / deterministic demo</span>
    </div>
    <div style={{height: 'calc(100% - 30px)', borderRadius: 12, overflow: 'hidden', position: 'relative', background: '#07111f'}}>
      <Img src={src} alt={alt} style={{width: '100%', display: 'block', ...imageStyle}} />
      {children}
    </div>
  </Panel>
);
