# Phase 6 · After 1.0: Flathub and Linux depth — handoff (current phase)

Rewritten (not appended) at the end of every work unit, so a fresh session can start from it alone. History and reasoning live in `DEVLOG.md` (Phase 6 section). Phase 5's summary: `phase-5.md`.

**Updated:** 2026-12-12 (evening). Resumed (owner). Steps 1–7 done; PRs #6 (steps 2–7) and #5 (decisions) open with APPROVE summaries, blocked only by the takt CI's `pull_request_target` policy (owner, sitting queue item 22, option (a)). **Step 8: v3.5.0 merge, unit 1 done (WIP).** Branch `merge/upstream-3.5.0` in `../argosy-desktop-merge` (local only: the verification guard refuses pushing Kotlin that hasn't passed tests). All 762 conflicts resolved (`d5b7cde80`), 261 new upstream files rehomed from `app/` (`20c768c6c`), desktop DB to 245 with hand-ported migrations and change-stamp callbacks. Owner accepted triage decisions 1–12 as recommended. **Units 2-4 done 2026-12-15:** everything compiles; `:shared:desktopTest` 232/232 and `:app:testDebugUnitTest` 9,593/9,593 (DEVLOG 2026-12-15); desktop Setup rebuilt; decisions 1-12 visibility applied. **PR #8 is open; its CI failures (rules, lint, build heap) are fixed on this branch (DEVLOG 2026-12-16).** **Then the live checks**, telling the coordinator before starting the guest `argosy-lab-fedora-kde` (`qemu:///session`; testbed RomM on 8093 is the throwaway server): start on a copy of a 1.0.1 database, the Setup pages, a download to a second file system, save sync with negotiate `no_op` twice. The vmlab scripts still use the old app ID. The custom grid editor stays hidden in #8 (queue item 25); #5 to #8 wait for the Takt check, so later work stacks on this branch. Owner rule, 16 Dec: take the recommended option for anything reversible and log it; owner-only items go to the coordinator for the Wednesday report.
**Queued:** forkkit 1.0.0 move (one PR: `.icesuite.json` pin + `fork` section without `reapply`, `upstream.yml` mirror + canary, replace `sync-upstream-release.yml`; forkkit suggests `adopt: none` since releases need our merge helpers; that departs from the owner's "review mode" decision, so flag it in the PR). Pacing (coordinator, 15 Dec): checkpoint at 75% weekly or 80% of a 5-hour window; push only when tests pass, then message the coordinator and push nothing more.

## State

- **PR rule (owner via the coordinating session, 2026-11-29):** after opening any PR, message the coordinating IceSuite session with the repo, PR number, one line on what it does and how it was tested. It reviews and merges; don't build on a PR until it says continue. Stable/Flathub publishing, tags, releases, app IDs, licenses, history rewrites and renames are still held for the owner (SITTING-QUEUE).

- **Pacer:** `working`. **Branches:** `feat/phase-6-steps-2-7` (pushed, PR pending), `feat/phase-6-step-8` (local + pushed; triage, DEVLOG, handoff). Local `main` still holds the 7 commits; leave it, don't push it. Usage limits are suspended for this project (owner, 2026-11-28).
- **Git:** remote `git@github.com:Stealthx3/icebreaker-client.git` (renamed 2026-11-28). Tags `icebreaker-v1.0.1` (at `cd3ee5457`), `icebreaker-v1.0.0`, `icebreaker-v0.5.0`. No history rewrite.
- **Other sessions' uncommitted files:** `docs/desktop/flathub-plan.md`, `docs/desktop/upstream-2.31-triage.md`, `scripts/desktop/vmlab/lab.sh`, `gm-define.sh`, `qemu-venus.sh`. Leave them alone.
- **Lab VMs** are shut down (owner pause, 2026-11-27). Start only what a step needs; the IceFin guests are shared.

## Done before the gate: app ID `io.github.stealthx3.icebreaker-client` (1.0.1, 2026-11-28)

Owner decisions: new ID, repo renamed to `Stealthx3/icebreaker-client`, name stays IceBreaker, existing installs move by end-of-life rebase, shipped as 1.0.1; usage limits ignored for this project until the owner says otherwise.

- **Code:** ID, file names, URLs; `BrandRelocation` moves data from either earlier Flatpak ID (marker version 2); a version-1 marker sets `.steam-shortcut-stale`, so the Steam screen offers Add, which updates the old shortcut in place. `:shared:desktopTest` 186/186. Not run locally: `testDebugUnitTest` (CI Build covers it).
- **Tag** `icebreaker-v1.0.1` at `cd3ee5457`; `main` pushed to the renamed repo.
- **Published:** Pages `https://stealthx3.github.io/icebreaker-client/` (1.0.1; a fresh throwaway install works); the old address `https://stealthx3.github.io/IceBreaker/` is the user-site folder `IceBreaker/` with the end-of-life rebase (`flatpak update` on a throwaway 1.0.0 install rebased it to 1.0.1); GitHub Release `icebreaker-v1.0.1` (x86_64 bundle from the local build; CI's x86_64 and aarch64 bundles replace it when the CI run finishes).
- **Not verified:** a real start of 1.0.1 (it would move the owner's real data out of the old ID's folder); the Steam re-add on a real Steam; the data move after a real rebase on a machine.
- **icesuite-test (owner: "Yes, publish it"):** catalog PR #7 merged (`app_id` now the new ID); `gh-pages` `8f56a153b8d3`: `io.github.stealthx3.IceBreaker` end-of-life with the rebase, `io.github.stealthx3.icebreaker-client` 1.0.1 added; 516.6 MB of 950. A throwaway 0.5.0 install from icesuite-test rebased to 1.0.1 on `flatpak update`. Published on `lab-icefin-qa2` (lent by IceFin QA, with a QA walk running: fresh site clone, low priority, their `~/icesuite-site` untouched); IceFin QA told to sync.

## Phase 6 plan (owner-confirmed 2026-11-28)

1. **Flathub follow-through.** The owner writes the manifest, runs the generator and opens the PR; Claude fixes app-side review findings in this repo only. (Waits on the owner.)
2. **Catalog and Eden (5c).** Done (`9b60a4258`, xemu duplicate fixed in `ffaa9a318`).
3. **RetroArch core installs (5d).** Done (`e60bc288b`).
4. **Screenshot upload (5e).** Done (`ffaa9a318`).
5. **Live hardware readings and status-only Connections (5f).** Done (`6a618ec5e`).
6. **Handheld seat picker (5g).** Done (`8ff618271`): Deck and ROG Ally X only (SDL-listed ids).
7. **Quit combo (5h, narrowed).** Done (`55f1c8f6c`).
8. **Upstream merge (target v3.5.0, owner 2026-12-12; the file keeps its 3.1.1 name).** In progress: triage written (2026-11-29, `docs/desktop/upstream-3.1.1-triage.md`); the merge waits on its review. Merge-tree dry run: 506 conflicts; DB 222 → 235 with three hand-port migrations and change-stamp triggers for `DesktopDatabaseFactory`; regenerate the Flathub Gradle sources (JavaSteam moved to Maven Central). 194 upstream commits from v2.31.0 to `origin/upstream` (`a1496b753`, "Bump version to 3.1.1"). Do it like v2.31: a triage file `docs/desktop/upstream-3.1.1-triage.md` first (keep / adapt / desktop-gap per commit; the 2.31 one and DEVLOG 2026-11-21 show the shape), merge in a worktree (`../argosy-desktop-merge`), helpers in `scripts/desktop/merge/` (README), regenerate desktop migrations (`python3 -I scripts/desktop/gen_desktop_migrations.py`), gates: `:shared:desktopTest`, `:app:testDebugUnitTest`, a Flatpak build and start. The 2.31 triage lists the v3.0 beta items that land with 3.1.1 (per-controller layouts and swaps, gameplay videos, Switch 2 via Eden NX2, and more).

**After step 8, in order:**
- **History rewrite with a careful list** (owner): write context-aware literal/regex patterns (full home paths, hostname, real emails) into a new file next to `~/.config/pii-redaction/rewrite-argosy-desktop/replacements.txt`; prove no pattern matches today's tree (`git grep`); rewrite in a fresh clone with `git filter-repo --refs main <our tags> ^upstream --prune-empty never --prune-degenerate never` (keeps upstream's commits; `git-filter-repo` from Ubuntu's package via `apt-get download`, see DEVLOG 2026-11-28); require: tree of `main` identical, upstream ref unchanged, `pii-scan history` clean for our commits; then force-push `main` and our tags (the owner's choice of this option is the go-ahead).
- **Release 1.1.0:** `packageVersion`, metainfo release (stable), screenshots pinned to the tag, tag `icebreaker-v1.1.0`, CI green on both arches, publish to the Pages repo (`/icebreaker-client/`) and a GitHub Release with CI bundles; refresh the old-ID end-of-life folder only if needed.
- **Tell the owner it's ready for Flathub:** the tag and its commit, the guide's step 4 command with the new tag, and the two remaining `AI-DISCLOSURE.md` lines.

**Live checks owed (no hardware here):** a multi-disc launch, an Eden keys/firmware install, a core download, a screenshot upload, the quit combo, the seat picker on a Deck; the DuckStation Flatpak memory-card folder (`config/duckstation` vs our `data/duckstation`, DEVLOG 2026-11-28; save zone, don't change from code reading alone).

## Must-do in the upstream merge (PR #8), left over from 1.0.2

From the five reviews of `release/1.0.2` (2026-12-16). Merge that branch first, then:

1. **Snapshot servers (before #8 may merge):** every RomM 5.5 server takes the snapshot path there. Check declined and open choices before the router, keep "local is newer" for a declined save, record the pushed id and hash, use the right version.
2. **Sync while a question is open:** it can upload the old placed file and close the question of a misplaced save (`SaveSyncRepository.forceSyncChannel`). Refuse while any question is open.
3. **An upload can delete the good copy in favour of a damaged twin** (`SaveUploader`, duplicate rows after an upload). Only restorable rows count as duplicates.
4. **GameCube, several save files plus twins from 1.0.1:** `GciSaveHandler` keeps one file per header. Find out with a real Dolphin which twin it loads. Never delete the twin.
5. **Merging duplicates can drop a lock** (`dedupeIdenticalCaches`).
6. **Kept files read unchecked:** uploads (`SyncCoordinator`), copy to a slot, emulator switches (`nativeFiles`). One shared helper. Old zipped twins are not recognised beforehand; a save that is itself a zip without a `.zip` name; format conversion when restoring across emulators.
7. **States** go by the system's usual core (`CoreVersionExtractor`), and are exchanged before a version is restored, so they change even when that restore fails.
8. **Identical uploads:** RomM 5.1 answers with the older entry, so another device can briefly see the save in between as the newest.
9. **Port the three fixes made on release/1.0.2 on 2026-12-17** (the question shows RomM's newest save and is asked again before "this computer" is uploaded; the chosen save is queued without RomM and the queue replaces only a save the player passed over; a hardcore download is kept under the checksum of the file written). The merge brings them; check they survive the conflict resolution and run their tests.
10. **Left from 1.0.2's last review (2026-12-17):** the launch stops without a message when a newer save reaches RomM between the answer and the upload (the question returns next time); "Keep mine" closes its dialog without saying why nothing was uploaded; the conflict list uploads when RomM does not answer its check; a cache-marked upload left by 1.0.1 (a version still flagged as needing upload, not a queue row) is not covered by the stale-upload drop.
11. **Earlier findings:** the `PlatformSyncQueue` race, findings 10, 12 and 13 of the first review, hardcore downgrades that fail halfway.

## Owner items

- **History rewrite:** the scanner's rewrite inputs (`~/.config/pii-redaction/rewrite-argosy-desktop/`) are unsafe as generated: 261 of 290 literals also occur in current files (short fragments, version numbers). A tree-safe subset (29 entries, `replacements.tree-safe.txt`) changes no current file but leaves the short identity fragments in old commits. Owner decides: tree-safe subset only, a curated context-aware list, or no rewrite. Any rewrite moves every port commit hash and the tags, so do it before the Flathub manifest pins a commit. Test clone: `build/history-rewrite/` (`--refs main <our tags> ^upstream` keeps upstream's commits intact).
- **Flathub name:** Flathub already has `org.mattdm.icebreaker` (a game named "icebreaker"); decide on the store name before submitting.

- Fill in the two "Owner to confirm" lines left in `AI-DISCLOSURE.md` after the submission.
- Reorganize icesuite-test into testing and stable branches. Until then, stable releases go to IceBreaker's own Pages repo and GitHub Releases (owner, 2026-11-28).

## Publishing (owner decision 2026-11-28)

Stable releases go to IceBreaker's own Pages Flatpak repo (`https://stealthx3.github.io/icebreaker-client/`) and to a GitHub Release with `.flatpak` bundles. The recipe is in `docs/desktop/gotchas.md`.

## Gotchas

- Never run two Gradle or bundle builds at once (they share `desktopApp/build`).
- `build-alpha.sh` installs into the user installation: run it with a throwaway `FLATPAK_USER_DIR` so the owner's install keeps its origin.
- A Flatpak run can't be pointed at other data folders (`--env` is ignored for XDG); use `FLATPAK_USER_DIR` for a separate install, but data is still shared.
- After each upstream merge, regenerate desktop migrations: `python3 -I scripts/desktop/gen_desktop_migrations.py`.
