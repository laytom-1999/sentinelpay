import React from 'react';
import {interpolate, useCurrentFrame} from 'remotion';
import {colors, Panel, Pill, SceneShell} from '../components/SceneShell';

const Gate: React.FC<{index: string; title: string; detail: string; delay: number; tone?: 'cyan' | 'blue' | 'amber' | 'red'}> = ({index, title, detail, delay, tone = 'blue'}) => {
  const frame = useCurrentFrame();
  return (
    <Panel style={{padding: 13, opacity: interpolate(frame, [delay, delay + 14], [0, 1], {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'}), translate: `0px ${interpolate(frame, [delay, delay + 14], [12, 0], {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'})}px`}}>
      <div style={{display: 'flex', alignItems: 'center', gap: 10}}><Pill tone={tone}>{index}</Pill><div style={{fontSize: 18, fontWeight: 900}}>{title}</div></div>
      <div style={{fontSize: 14, lineHeight: 1.35, color: colors.muted, marginTop: 7}}>{detail}</div>
    </Panel>
  );
};

export const SafeActionScene: React.FC = () => (
  <SceneShell
    eyebrow="ONE BOUNDED ERC20_TRANSFER"
    title="模型不能越过确定性安全执行链"
    section="07 / SAFE ACTION"
    caption="The general Agent remains read-only; this separate workflow requires every deterministic gate"
  >
    <div style={{display: 'grid', gridTemplateColumns: 'repeat(4, 1fr)', gap: 11, height: '100%', alignContent: 'center'}}>
      <Gate index="01" title="UNTRUSTED DRAFT" detail="严格 JSON；模型不能提供 signer、nonce、gas 或 calldata" delay={8} tone="red" />
      <Gate index="02" title="POLICY" detail="profile / chain / token / destination / caps / kill switch" delay={24} tone="blue" />
      <Gate index="03" title="SIMULATION" detail="固定 block 的 eth_call；失败即停止" delay={40} tone="amber" />
      <Gate index="04" title="EXACT APPROVAL" detail="规范化 payload hash；任何字段变化都失效" delay={56} tone="amber" />
      <Gate index="05" title="SIGNER GATE" detail="独立于模型与审批记录；默认关闭" delay={72} tone="cyan" />
      <Gate index="06" title="ONE-TIME LEASE" detail="PostgreSQL reservation；跨实例与重启收敛" delay={88} tone="cyan" />
      <Gate index="07" title="SHARED RUNTIME" detail="复用 withdrawal ledger、nonce、attempt 与 finality" delay={104} tone="blue" />
      <Panel style={{padding: 13, display: 'grid', placeItems: 'center', textAlign: 'center', borderColor: `${colors.cyan}66`}}><div><div style={{fontSize: 28, fontWeight: 950}}>ANVIL PROOF</div><div style={{fontSize: 14, color: colors.muted, lineHeight: 1.35, marginTop: 6}}>real local ERC20 transfer · failure release · finality · reorg restore</div></div></Panel>
    </div>
  </SceneShell>
);
