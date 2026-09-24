import React from 'react';
import {interpolate, useCurrentFrame} from 'remotion';
import {colors, Panel, Pill, SceneShell} from '../components/SceneShell';

const FlowCard: React.FC<{title: string; detail: string; tone: 'cyan' | 'blue' | 'amber'; delay: number}> = ({title, detail, tone, delay}) => {
  const frame = useCurrentFrame();
  return (
    <Panel style={{padding: '13px 15px', opacity: interpolate(frame, [delay, delay + 16], [0, 1], {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'}), translate: `${interpolate(frame, [delay, delay + 16], [16, 0], {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'})}px 0px`}}>
      <Pill tone={tone}>{title}</Pill>
      <div style={{fontSize: 15, lineHeight: 1.35, color: colors.muted, marginTop: 8}}>{detail}</div>
    </Panel>
  );
};

export const LedgerScene: React.FC = () => (
  <SceneShell
    eyebrow="ERC20 FUNDS · 6 + 18 DECIMALS"
    title="入金、冻结、结算与重组都写成平衡凭证"
    section="05 / LEDGER"
    caption="Available and frozen balances are derived from append-only journals, not mutable counters"
  >
    <div style={{display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 18, height: '100%'}}>
      <Panel style={{padding: 18, display: 'flex', flexDirection: 'column', gap: 9}}>
        <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center'}}><div style={{fontSize: 22, fontWeight: 900}}>DEPOSIT</div><Pill>finality-gated</Pill></div>
        <FlowCard title="1 · DETECT" detail="allow-listed Transfer + stable chain event key" tone="blue" delay={10} />
        <FlowCard title="2 · CONFIRM" detail="未达到 finality，不增加 available" tone="amber" delay={30} />
        <FlowCard title="3 · CREDIT" detail="balanced journal · available + atomic amount" tone="cyan" delay={50} />
      </Panel>
      <Panel style={{padding: 18, display: 'flex', flexDirection: 'column', gap: 9}}>
        <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center'}}><div style={{fontSize: 22, fontWeight: 900}}>WITHDRAWAL</div><Pill tone="blue">no overdraft</Pill></div>
        <FlowCard title="1 · FREEZE" detail="available → frozen · same PostgreSQL transaction" tone="blue" delay={20} />
        <FlowCard title="2 · SETTLE" detail="receipt + finality · frozen → clearing" tone="cyan" delay={40} />
        <FlowCard title="3 · CORRECT" detail="failure release · reorg reversal / restore" tone="amber" delay={60} />
      </Panel>
      <Panel style={{gridColumn: '1 / -1', padding: '12px 18px', display: 'grid', gridTemplateColumns: '1.2fr 1fr 1fr', alignItems: 'center', gap: 16}}>
        <div><div style={{fontSize: 15, color: colors.muted}}>JOURNAL INVARIANT</div><div style={{fontSize: 24, fontWeight: 900, marginTop: 4}}>Σ debit = Σ credit</div></div>
        <div><div style={{fontSize: 15, color: colors.muted}}>CONCURRENCY</div><div style={{fontSize: 18, fontWeight: 800, marginTop: 4}}>two instances · one balance lock</div></div>
        <div><div style={{fontSize: 15, color: colors.muted}}>CORRECTION</div><div style={{fontSize: 18, fontWeight: 800, marginTop: 4}}>append, never delete</div></div>
      </Panel>
    </div>
  </SceneShell>
);
