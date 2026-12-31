# SentinelPay Capstone video source

This Remotion project defines a silent, captioned 6:21, 1920x1080 Capstone video. The UI
images in `public/` were captured from the local Next.js console and Grafana after the deterministic
demo drill ran against local Anvil and simulated MockUSDC. Ledger, recovery, safe-action, Agent, and
MCP scenes are evidence diagrams linked to executable tests rather than fabricated product screens.
Before sharing a render, review the [recording checklist](../docs/portfolio/demo-video-script.md#recording-acceptance-checklist).

Run these commands from `demo-video/`. Use `npm run studio` for an optional preview.

```powershell
npm ci
npm run render
```

The render command writes its local artifact to the ignored `out/sentinelpay-capstone.mp4` path.
No MP4 is included in the checkout or currently available from GitHub Releases.
The [Chinese captions](public/captions.zh.json) reflect the original demo. For the later test
counts and the conditions for running the two optional provider checks, see the
[verification report](../docs/test-report.md).
