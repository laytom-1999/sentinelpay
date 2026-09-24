import React from 'react';
import {interpolate, staticFile, useCurrentFrame} from 'remotion';
import {BrowserFrame, colors, Panel, Pill, SceneShell} from '../components/SceneShell';

export const ReconciliationScene: React.FC = () => {
  const frame = useCurrentFrame();
  return (
    <SceneShell
      eyebrow="TRACEABLE CLAIMS · EXPLICIT LIMITS"
      title="每项作品集声明都能回到代码、测试或报告"
      section="10 / VERIFICATION"
      caption="Final local gate: 314 discovered, 312 executed, two key-gated external-model smoke tests skipped"
    >
      <div style={{display: 'grid', gridTemplateColumns: '1.8fr 1.2fr', gap: 18, height: '100%', opacity: interpolate(frame, [0, 20], [0, 1], {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'})}}>
        <BrowserFrame src={staticFile('reconciliation.png')} alt="Acknowledged reconciliation case" />
        <div style={{display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 9}}>
          {[
            ['314', 'Maven discovered'],
            ['312', 'Maven executed'],
            ['65 / 65', 'Agent evaluation'],
            ['8 / 8', 'MCP adapter'],
            ['8 / 8', 'Foundry'],
            ['2', 'real-provider skipped'],
          ].map(([n, label]) => <Panel key={label} style={{padding: 11}}><div style={{fontSize: 28, fontWeight: 950}}>{n}</div><div style={{fontSize: 13, color: colors.muted, marginTop: 3}}>{label}</div></Panel>)}
          <Panel style={{gridColumn: '1 / -1', padding: 12}}><div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center'}}><Pill tone="amber">LOCAL BASELINE</Pill><div style={{fontSize: 24, fontWeight: 950}}>70.14 req/s</div></div><div style={{fontSize: 14, color: colors.muted, marginTop: 6}}>4,204 HTTP requests · 0 failures · one minute</div><div style={{fontSize: 13, color: colors.amber, marginTop: 4}}>Not production capacity. No mainnet, custody, real customer, or external-model benchmark claim.</div></Panel>
        </div>
      </div>
    </SceneShell>
  );
};
