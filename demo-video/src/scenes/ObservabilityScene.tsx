import React from 'react';
import {interpolate, staticFile, useCurrentFrame} from 'remotion';
import {BrowserFrame, colors, Panel, Pill, SceneShell} from '../components/SceneShell';

export const ObservabilityScene: React.FC = () => {
  const frame = useCurrentFrame();
  const glow = interpolate(Math.sin(frame / 22), [-1, 1], [0.25, 0.75]);
  return (
    <SceneShell
      eyebrow="PROMETHEUS · TEMPO · GRAFANA"
      title="可观测性帮助定位，但不替代业务事实"
      section="09 / OPERATIONS"
      caption="Six deterministic operator drills connect symptoms to payment evidence, trace, metrics, case, and recovery"
    >
      <div style={{display: 'grid', gridTemplateColumns: '2.15fr .85fr', gap: 18, height: '100%'}}>
        <BrowserFrame src={staticFile('observability.png')} alt="Grafana payment troubleshooting dashboard" />
        <div style={{display: 'flex', flexDirection: 'column', gap: 9, justifyContent: 'center'}}>
          <Panel style={{padding: 15, boxShadow: `0 0 ${30 * glow}px rgba(53,208,186,.3)`}}><Pill>6 DRILLS</Pill><div style={{fontSize: 16, fontWeight: 800, lineHeight: 1.35, marginTop: 9}}>happy path · RPC fault · duplicate event · injection · approval · observability</div></Panel>
          <Panel style={{padding: 15}}><Pill tone="blue">TRACE</Pill><div style={{fontSize: 15, lineHeight: 1.4, marginTop: 9}}>paymentId → transaction evidence → metrics → Tempo → case</div></Panel>
          <Panel style={{padding: 15}}><div style={{fontSize: 15, color: colors.amber, fontWeight: 800}}>BOUNDARY</div><div style={{fontSize: 15, lineHeight: 1.4, marginTop: 7}}>Dashboard 解释症状；状态机、receipt、ledger 与 reconciliation 才决定结论。</div></Panel>
        </div>
      </div>
    </SceneShell>
  );
};
