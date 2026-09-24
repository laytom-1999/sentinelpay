import React from 'react';
import {interpolate, useCurrentFrame} from 'remotion';
import {colors, Panel, Pill, SceneShell} from '../components/SceneShell';

const Node: React.FC<{name: string; detail: string; accent?: string}> = ({name, detail, accent = colors.blue}) => (
  <Panel style={{padding: '13px 16px', borderColor: `${accent}66`, minHeight: 56}}>
    <div style={{fontSize: 19, fontWeight: 800}}>{name}</div>
    <div style={{fontSize: 14, color: colors.muted, marginTop: 4}}>{detail}</div>
  </Panel>
);

export const ArchitectureScene: React.FC = () => {
  const frame = useCurrentFrame();
  const flow = interpolate(frame % 100, [0, 100], [0, 100]);
  return (
    <SceneShell
      eyebrow="LOCAL · ISOLATED · REPRODUCIBLE"
      title="一条事实主线，多层可删除适配器"
      section="02 / ARCHITECTURE"
      caption="PostgreSQL owns consistency; protocol, UI, chain, messaging, and model integrations stay outside the core rules"
    >
      <div style={{display: 'grid', gridTemplateColumns: '1.06fr .94fr', gap: 24, height: '100%'}}>
        <div style={{display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 11, alignContent: 'center'}}>
          <Node name="Next.js + REST" detail="merchant-scoped operations views" accent={colors.cyan} />
          <Node name="Read-only MCP" detail="fixed four-tool local adapter" accent={colors.cyan} />
          <div style={{gridColumn: '1 / -1', height: 3, margin: '-2px 72px', background: `linear-gradient(90deg, ${colors.cyan} ${flow}%, ${colors.line} ${flow}%)`}} />
          <div style={{gridColumn: '1 / -1'}}><Node name="Spring Boot modular monolith" detail="payment · chain · funds · reconciliation · Agent" /></div>
          <div style={{gridColumn: '1 / -1', height: 3, margin: '-2px 72px', background: `linear-gradient(90deg, ${colors.blue} ${flow}%, ${colors.line} ${flow}%)`}} />
          <Node name="PostgreSQL + pgvector" detail="state · ledger · audit · retrieval" accent={colors.amber} />
          <Node name="Anvil + Redpanda" detail="EVM evidence · event delivery" accent={colors.amber} />
        </div>
        <Panel style={{padding: 22, display: 'flex', flexDirection: 'column', justifyContent: 'space-between'}}>
          <div>
            <Pill tone="blue">CORE INVARIANTS</Pill>
            <div style={{fontSize: 26, fontWeight: 850, lineHeight: 1.2, margin: '14px 0 10px'}}>Submission ≠ finality</div>
            <div style={{fontSize: 18, lineHeight: 1.42, color: colors.muted}}>支付、资金和审批只由确定性代码推进。模型输出、文档、RPC 与消息都只是外部证据。</div>
          </div>
          <div style={{display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 10}}>
            {[
              ['Idempotency', 'request hash'],
              ['Nonce', 'row-locked'],
              ['Ledger', 'append-only'],
              ['Agent', 'policy-gated'],
            ].map(([a, b]) => <div key={a} style={{padding: 12, borderRadius: 12, background: 'rgba(116,167,255,.08)', border: `1px solid ${colors.line}`}}><div style={{fontSize: 17, fontWeight: 800}}>{a}</div><div style={{fontSize: 13, color: colors.muted, marginTop: 3}}>{b}</div></div>)}
          </div>
        </Panel>
      </div>
    </SceneShell>
  );
};
