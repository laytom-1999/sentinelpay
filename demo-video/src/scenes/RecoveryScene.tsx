import React from 'react';
import {interpolate, useCurrentFrame} from 'remotion';
import {colors, Panel, Pill, SceneShell} from '../components/SceneShell';

const State: React.FC<{name: string; delay: number; tone?: 'cyan' | 'blue' | 'amber' | 'red'}> = ({name, delay, tone = 'blue'}) => {
  const frame = useCurrentFrame();
  return <div style={{opacity: interpolate(frame, [delay, delay + 15], [0, 1], {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'}), scale: interpolate(frame, [delay, delay + 15], [0.94, 1], {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'}), padding: '11px 13px', borderRadius: 13, border: `1px solid ${colors.line}`, background: 'rgba(8,20,38,.92)'}}><Pill tone={tone}>{name}</Pill></div>;
};

export const RecoveryScene: React.FC = () => (
  <SceneShell
    eyebrow="UNKNOWN RESULT · REORG · OUTBOX"
    title="不确定结果进入恢复流程，而不是盲目重试"
    section="06 / RECOVERY"
    caption="Persist first, classify uncertainty, recover from evidence, and preserve every prior attempt"
  >
    <div style={{display: 'grid', gridTemplateColumns: '1.08fr .92fr', gap: 18, height: '100%'}}>
      <Panel style={{padding: 18}}>
        <div style={{display: 'flex', justifyContent: 'space-between'}}><div style={{fontSize: 21, fontWeight: 900}}>RPC TIMEOUT</div><Pill tone="red">BROADCAST_UNKNOWN</Pill></div>
        <div style={{display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 9, marginTop: 14}}>
          <State name="PREPARED" delay={8} /><State name="SIGNED" delay={24} />
          <State name="LOCAL HASH" delay={40} tone="amber" /><State name="QUERY RECEIPT" delay={56} tone="amber" />
          <State name="SAME BYTES" delay={72} tone="cyan" /><State name="NO NEW NONCE" delay={88} tone="cyan" />
        </div>
        <div style={{fontSize: 16, lineHeight: 1.35, color: colors.muted, marginTop: 13}}>签名字节、nonce 与 attempt 先落库；精确 rebroadcast 不产生新的业务意图。</div>
      </Panel>
      <div style={{display: 'flex', flexDirection: 'column', gap: 12}}>
        <Panel style={{padding: 17, flex: 1}}><div style={{display: 'flex', justifyContent: 'space-between'}}><div style={{fontSize: 20, fontWeight: 900}}>CHAIN REORG</div><Pill tone="amber">CANONICAL LOSS</Pill></div><div style={{fontSize: 16, lineHeight: 1.45, marginTop: 12}}>parent hash break → orphan evidence → cursor rewind → reversal / restore → reconciliation</div></Panel>
        <Panel style={{padding: 17, flex: 1}}><div style={{display: 'flex', justifyContent: 'space-between'}}><div style={{fontSize: 20, fontWeight: 900}}>OUTBOX</div><Pill>ATOMIC</Pill></div><div style={{fontSize: 16, lineHeight: 1.45, marginTop: 12}}>business state + outbox row 同事务；publisher 可重启，consumer ledger 去重并保持 aggregate ordering。</div></Panel>
      </div>
    </div>
  </SceneShell>
);
