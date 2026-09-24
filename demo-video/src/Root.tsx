import React from 'react';
import {Composition, Folder} from 'remotion';
import {SentinelPayCapstone} from './SentinelPayDemo';
import {FPS, HEIGHT, totalFrames, WIDTH} from './constants';
import {IntroScene} from './scenes/IntroScene';
import {ArchitectureScene} from './scenes/ArchitectureScene';
import {PaymentsScene} from './scenes/PaymentsScene';
import {DetailScene} from './scenes/DetailScene';
import {ObservabilityScene} from './scenes/ObservabilityScene';
import {SafetyScene} from './scenes/SafetyScene';
import {ReconciliationScene} from './scenes/ReconciliationScene';
import {LedgerScene} from './scenes/LedgerScene';
import {RecoveryScene} from './scenes/RecoveryScene';
import {SafeActionScene} from './scenes/SafeActionScene';
import {sceneFrames} from './constants';

export const Root: React.FC = () => (
  <>
    <Composition
      id="SentinelPayCapstone"
      component={SentinelPayCapstone}
      durationInFrames={totalFrames}
      fps={FPS}
      width={WIDTH}
      height={HEIGHT}
    />
    <Folder name="Scenes">
      <Composition id="Intro" component={IntroScene} durationInFrames={sceneFrames.intro} fps={FPS} width={WIDTH} height={HEIGHT} />
      <Composition id="Architecture" component={ArchitectureScene} durationInFrames={sceneFrames.architecture} fps={FPS} width={WIDTH} height={HEIGHT} />
      <Composition id="Payments" component={PaymentsScene} durationInFrames={sceneFrames.payments} fps={FPS} width={WIDTH} height={HEIGHT} />
      <Composition id="PaymentDetail" component={DetailScene} durationInFrames={sceneFrames.detail} fps={FPS} width={WIDTH} height={HEIGHT} />
      <Composition id="Ledger" component={LedgerScene} durationInFrames={sceneFrames.ledger} fps={FPS} width={WIDTH} height={HEIGHT} />
      <Composition id="Recovery" component={RecoveryScene} durationInFrames={sceneFrames.recovery} fps={FPS} width={WIDTH} height={HEIGHT} />
      <Composition id="SafeAction" component={SafeActionScene} durationInFrames={sceneFrames.safeAction} fps={FPS} width={WIDTH} height={HEIGHT} />
      <Composition id="Observability" component={ObservabilityScene} durationInFrames={sceneFrames.observability} fps={FPS} width={WIDTH} height={HEIGHT} />
      <Composition id="AgentSafety" component={SafetyScene} durationInFrames={sceneFrames.safety} fps={FPS} width={WIDTH} height={HEIGHT} />
      <Composition id="Reconciliation" component={ReconciliationScene} durationInFrames={sceneFrames.reconciliation} fps={FPS} width={WIDTH} height={HEIGHT} />
    </Folder>
  </>
);
