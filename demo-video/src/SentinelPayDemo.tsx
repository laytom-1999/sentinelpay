import React from 'react';
import {TransitionSeries, linearTiming} from '@remotion/transitions';
import {fade} from '@remotion/transitions/fade';
import {sceneFrames, transitionFrames} from './constants';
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
import {CaptionTrack, ProgressBar} from './components/CaptionTrack';

const transition = (
  <TransitionSeries.Transition
    presentation={fade()}
    timing={linearTiming({durationInFrames: transitionFrames})}
  />
);

export const SentinelPayCapstone: React.FC = () => (
  <>
    <TransitionSeries>
      <TransitionSeries.Sequence durationInFrames={sceneFrames.intro}><IntroScene /></TransitionSeries.Sequence>
      {transition}
      <TransitionSeries.Sequence durationInFrames={sceneFrames.architecture}><ArchitectureScene /></TransitionSeries.Sequence>
      {transition}
      <TransitionSeries.Sequence durationInFrames={sceneFrames.payments}><PaymentsScene /></TransitionSeries.Sequence>
      {transition}
      <TransitionSeries.Sequence durationInFrames={sceneFrames.detail}><DetailScene /></TransitionSeries.Sequence>
      {transition}
      <TransitionSeries.Sequence durationInFrames={sceneFrames.ledger}><LedgerScene /></TransitionSeries.Sequence>
      {transition}
      <TransitionSeries.Sequence durationInFrames={sceneFrames.recovery}><RecoveryScene /></TransitionSeries.Sequence>
      {transition}
      <TransitionSeries.Sequence durationInFrames={sceneFrames.safeAction}><SafeActionScene /></TransitionSeries.Sequence>
      {transition}
      <TransitionSeries.Sequence durationInFrames={sceneFrames.safety}><SafetyScene /></TransitionSeries.Sequence>
      {transition}
      <TransitionSeries.Sequence durationInFrames={sceneFrames.observability}><ObservabilityScene /></TransitionSeries.Sequence>
      {transition}
      <TransitionSeries.Sequence durationInFrames={sceneFrames.reconciliation}><ReconciliationScene /></TransitionSeries.Sequence>
    </TransitionSeries>
    <CaptionTrack />
    <ProgressBar />
  </>
);
