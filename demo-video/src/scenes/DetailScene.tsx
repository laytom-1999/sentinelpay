import React from 'react';
import {interpolate, staticFile, useCurrentFrame} from 'remotion';
import {BrowserFrame, colors, Panel, Pill, SceneShell} from '../components/SceneShell';

export const DetailScene: React.FC = () => {
  const frame = useCurrentFrame();
  return (
    <SceneShell
      eyebrow="DURABLE TRANSACTION EVIDENCE"
      title="交易哈希不是支付成功"
      section="04 / FINALITY"
      caption="Separate operations and append-only attempts preserve nonce, signed bytes, receipt, block, and finality evidence"
    >
      <div style={{display: 'grid', gridTemplateColumns: '2.25fr .75fr', gap: 20, height: '100%'}}>
        <BrowserFrame src={staticFile('payment-detail.png')} alt="Finalized payment detail" imageStyle={{translate: interpolate(frame, [50, 560], ['0px 0px', '0px -860px'], {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'}), transformOrigin: 'top center'}} />
        <div style={{display: 'flex', flexDirection: 'column', gap: 10, justifyContent: 'center'}}>
          <Panel style={{padding: 16}}><Pill tone="blue">APPROVAL OP</Pill><div style={{fontSize: 15, color: colors.muted, marginTop: 8}}>独立 nonce / attempt / receipt</div></Panel>
          <Panel style={{padding: 16}}><Pill>PAYMENT OP</Pill><div style={{fontSize: 15, color: colors.muted, marginTop: 8}}>独立 nonce / attempt / finality</div></Panel>
          <Panel style={{padding: 16}}><div style={{fontSize: 27, fontWeight: 900}}>FINALIZED</div><div style={{color: colors.muted, fontSize: 15, lineHeight: 1.35, marginTop: 5}}>receipt → confirmations → canonical finality</div></Panel>
          <Panel style={{padding: 16}}><div style={{fontSize: 16, color: colors.amber, fontWeight: 800}}>APPEND-ONLY</div><div style={{fontSize: 15, lineHeight: 1.35, marginTop: 6}}>原 attempt、trace 与区块证据不会被后续恢复覆盖。</div></Panel>
        </div>
      </div>
    </SceneShell>
  );
};
