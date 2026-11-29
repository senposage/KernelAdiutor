# grabbag Kernel Adiutor project rules

- Document every code change in Markdown in the same work session. Record
  the files or symbols changed, the rationale, the relevant user expectation,
  and the commit containing the exact diff. Record decisions and failed
  attempts so they survive a handoff or context compaction.
- Keep APK build and test records in `docs/releases/t227u-ka-trainer.md`.
  Record version, source commit, artifact and hash, and which kernel ABI
  was tested. Distinguish host checks from verified device behavior.
- Before resuming after a pause or context compaction, read the latest
  records and check the current branch and worktree status. The active
  kernel DVFS handoff is `docs/DVFS_HANDOFF.md` in the T227U kernel tree.
- Keep grabbag and Suez changes in their existing branches. Document kernel
  endpoint changes with the app's expectations and compatibility behavior.

- Validate every code change through its normal entry point, including
  affected callers, callees and competing writers. Record the checks.
  For hardware controls, exercise the actual action on the target and
  compare requested, effective and physical readback. Check whether
  vendor firmware, PPM, thermal policy or hotplug takes over the setting
  as relevant. Treat host-only builds as test candidates until hardware
  behavior is verified.

- Use GrabBag 22X and `grabbag-22x-*` tags for shared releases. Use
  model-specific tags for kernel releases.
