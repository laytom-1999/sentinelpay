import React from 'react';
import {interpolate, staticFile, useCurrentFrame} from 'remotion';
import {BrowserFrame, colors, Panel, Pill, SceneShell} from '../components/SceneShell';

export const PaymentsScene: React.FC = () => {
  const frame = useCurrentFrame();
  return (
    <SceneShell
      eyebrow="REAL LOCAL BROWSER EVIDENCE"
      title="幂等请求只创建一个支付意图"
      section="03 / IDEMPOTENCY"
      caption="The tracked screenshot comes from localhost:3001 after a deterministic Anvil drill"
    >
      <div style={{display: 'grid', gridTemplateColumns: '2.25fr .75fr', gap: 20, height: '100%'}}>
        <BrowserFrame src={staticFile('payments.png')} alt="SentinelPay payments console" imageStyle={{scale: interpolate(frame, [0, 525], [1, 1.045], {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'}), transformOrigin: 'top left'}} />
        <div style={{display: 'flex', flexDirection: 'column', gap: 12, justifyContent: 'center'}}>
          <Panel style={{padding: 17}}><Pill>201 → 200</Pill><div style={{fontSize: 23, fontWeight: 800, marginTop: 11}}>Same paymentId</div><div style={{color: colors.muted, fontSize: 15, lineHeight: 1.35, marginTop: 6}}>同 key + 同 canonical hash 返回既有聚合。</div></Panel>
          <Panel style={{padding: 17}}><Pill tone="blue">FAIL CLOSED</Pill><div style={{fontSize: 17, lineHeight: 1.4, marginTop: 10}}>同 key + 不同参数被拒绝；跨租户资源与不存在资源保持相同语义。</div></Panel>
          <Panel style={{padding: 17}}><div style={{fontFamily: 'monospace', color: colors.amber, fontSize: 14}}>origin: localhost:3001</div><div style={{color: colors.muted, fontSize: 14, marginTop: 5}}>CORS preflight regression-tested</div></Panel>
        </div>
      </div>
    </SceneShell>
  );
};
