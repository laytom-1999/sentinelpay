export const FPS = 15;
export const WIDTH = 1280;
export const HEIGHT = 720;

export const sceneFrames = {
  intro: 375,
  architecture: 525,
  payments: 525,
  detail: 600,
  ledger: 750,
  recovery: 675,
  safeAction: 750,
  safety: 675,
  observability: 450,
  reconciliation: 525,
} as const;

export const transitionFrames = 15;
export const totalFrames =
  Object.values(sceneFrames).reduce((sum, frames) => sum + frames, 0) -
  transitionFrames * 9;
