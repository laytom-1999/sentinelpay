# SentinelPay final Capstone video

This Remotion project renders the silent, captioned 6:21, 1920x1080 final Capstone video. The UI
images in `public/` were captured from the local Next.js console and Grafana after the deterministic
demo drill ran against local Anvil and simulated MockUSDC. Ledger, recovery, safe-action, Agent, and
MCP scenes are evidence diagrams linked to executable tests rather than fabricated product screens.
No real wallet, key, asset, customer data, or mainnet endpoint appears.

```powershell
npm ci
npm run studio
npm run render
```

The render command writes its local artifact to the ignored `out/sentinelpay-capstone.mp4` path.
Generated renders are not tracked in the public repository and should be distributed as GitHub
Release assets; the historical V1 recording remains archive-only. Chinese subtitles are maintained
as Remotion `Caption` JSON in `public/captions.zh.json`. All claims shown in the video are traceable to
`docs/test-report.md`, `docs/performance-report.md`, `docs/capstone-evidence.md`, or the deterministic
drill. The two real-provider smoke tests remain explicitly skipped without a dedicated API key.
