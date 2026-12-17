# Usage Plan — IceBreaker (Argosy Desktop)
_Standard: TOKEN-USAGE-OPTIMIZATION-STANDARD v1.3 (master in the ai-assets folder, `TOKEN-USAGE-OPTIMIZATION-STANDARD.md`) · Created 2026-12-17_
_Plan: Claude Max · weekly reset: see Settings > Usage · pacing thresholds suspended by the owner since 2026-11-28 (CLAUDE.md)_

## Routing (A)
Project default effort (`.claude/settings.json` → `effortLevel`): medium
| Task type | Tier | Effort | Why |
|---|---|---|---|
| Scoping, triage, reviews, root-cause analysis | opus | high | decisions and save-sync faults are expensive to reverse |
| Porting and building to an agreed plan | opus | medium | default build work |
| Running gates, lookups, logs, reports | opus or haiku | low | mechanical; conclusion only |
| Save sync, signing, publishing, history | opus | high | risk to user data or releases (AGENTS.md fragile zones) |

## Agents (B)
| Agent | Model | Effort | Tools | Used for |
|---|---|---|---|---|
| Explore | haiku | low | read-only | locate code across the KMP source sets |
| general-purpose | inherit | medium | no shell (`.claude/CLAUDE.md`) | bounded code reading or drafting; the root thread builds |

## Tools (C)
| Tool | Path | Scope | Replaces |
|---|---|---|---|
| quiet.sh | scripts/desktop/quiet.sh | project | full build and test logs in context |
| progress-page.py | scripts/desktop/progress-page.py | project | hand-written progress updates |
| pii-scan.mjs | scripts/pii-scan.mjs | project | manual PII checks before a push |
| review.sh (takt) | scripts/review.sh | project | ad-hoc PR review |
| vmlab scripts | scripts/desktop/vmlab/ | project | manual guest setup and walks |
Candidates to watch: merge-conflict reports for upstream merges; test-failure summaries from JUnit XML.

## Pacing (D)
One session per 5-hour window when pacing is on (§6.1). Long Gradle runs go to the background with `quiet.sh`.
| Session | Covers | Size | Checkpoint |
|---|---|---|---|
| Phase 6 step 8 | upstream v3.5.0 merge (PR #8) with the 1.0.2 fixes | L | merge committed, both suites green, replays pass |

## Context (E)
- Never read by default: `DEVLOG.md` and `PORT_PLAN.md` whole (search or read a line range), build output, test XML.
- On-demand docs: `docs/desktop/handoff/phase-<n>.md` (always first), `docs/desktop/gotchas.md`, `docs/save-id-to-path.md`.
- CLAUDE.md line budget: 60

## Log
- 2026-12-17 — plan created; default effort medium (owner approved).

## Handoff
See `docs/desktop/handoff/README.md` for the current phase and its next action.
