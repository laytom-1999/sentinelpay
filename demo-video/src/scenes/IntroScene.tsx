import React from 'react';
import {interpolate, spring, useCurrentFrame, useVideoConfig} from 'remotion';
import {colors, Panel, Pill, SceneShell} from '../components/SceneShell';

export const IntroScene: React.FC = () => {
  const frame = useCurrentFrame();
  const {fps} = useVideoConfig();

  return (
    <SceneShell
      eyebrow="FINAL CAPSTONE / SILENT CUT / 06:21"
      title="在不确定链上结果中，保持支付与资金可追溯"
      section="01 / PURPOSE"
      caption="Local/testnet reference implementation · simulated assets · no custody or production claim"
    >
      <div style={{display: 'grid', gridTemplateColumns: '1.08fr .92fr', gap: 30, height: '100%'}}>
        <div style={{display: 'flex', flexDirection: 'column', justifyContent: 'center', paddingLeft: 8}}>
          <div style={{display: 'flex', gap: 10, marginBottom: 20}}>
            <Pill>Java 21</Pill><Pill tone="blue">EVM reliability</Pill><Pill tone="amber">Safe Agent</Pill>
          </div>
          <div style={{fontSize: 27, lineHeight: 1.42, maxWidth: 680, color: '#D6E2F3'}}>
            从幂等请求、nonce 与广播未知，到 ledger、reorg、人工审批和只读 MCP，
            每个结论都回到持久状态与可执行测试。
          </div>
          <div style={{marginTop: 26, display: 'grid', gridTemplateColumns: 'repeat(3, 1fr)', gap: 12}}>
            {['NO MAINNET', 'NO CUSTODY', 'NO BLIND RETRY'].map((item) => (
              <Panel key={item} style={{padding: '15px 12px', textAlign: 'center', color: colors.muted, fontSize: 16}}>{item}</Panel>
            ))}
          </div>
        </div>
        <div
          style={{
            position: 'relative',
            display: 'grid',
            placeItems: 'center',
            translate: interpolate(frame, [0, 375], ['0px -8px', '0px 12px'], {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'}),
          }}
        >
          <div style={{position: 'absolute', width: 350, height: 350, borderRadius: 999, border: `1px solid ${colors.blue}45`, boxShadow: `0 0 80px ${colors.blue}22`, scale: spring({frame: frame - 5, fps, config: {damping: 200}})}} />
          <div style={{position: 'absolute', width: 260, height: 260, borderRadius: 999, border: `1px dashed ${colors.cyan}88`, rotate: `${frame / 8}deg`}} />
          <Panel style={{width: 220, height: 220, borderRadius: 999, display: 'grid', placeItems: 'center', textAlign: 'center', scale: spring({frame: frame - 8, fps, config: {damping: 18, stiffness: 90}})}}>
            <div><div style={{fontSize: 62, fontWeight: 900, letterSpacing: -4}}>SP</div><div style={{fontSize: 16, color: colors.cyan, letterSpacing: 2}}>EVIDENCE FIRST</div></div>
          </Panel>
        </div>
      </div>
    </SceneShell>
  );
};
