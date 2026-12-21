# Claude Code entry point

Before acting, read `docs/AI_CONTEXT.md`, the Claude section of `AGENTS.md`, and the current
pull request description.
`AI_HANDOFF.md` defines the review protocol; live status belongs in the pull request.
For every new or changed UI, follow the Native design system section of `docs/AI_CONTEXT.md` and
`docs/UI_WORKFLOW.md`, and record current-head screenshot evidence before asking for review.
Role in this repository: active implementation is temporarily assigned to Antigravity (Claude when active). ChatGPT handles independent audit and review only. Antigravity merges after `VERDICT: PASS <sha>` on the exact head with green required CI checks and publishes preview releases.

Launcher work (issue #243, plan v1.3) follows section 4 of `AGENTS.md`: Claude implements and merges, ChatGPT is the mandatory independent reviewer of every launcher-related pull request (`VERDICT: PASS` on the exact head plus green required CI), Gemini reviews second, and Antigravity coordinates prompts only, with no merge authority. Unrelated DriveLift work keeps its existing process.
