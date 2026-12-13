# Upstream v2.31–v3.1.1: what IceBreaker takes as is, and what it rebuilds for Linux

First analysis 2026-11-29, for Phase 6 step 8.

- **Our base:** upstream **v2.31.0** (`29e350f7b`), merged into `main` on 2026-11-21, plus our Phase 6 steps 2–7.
- **Target:** **v3.1.1** (`a1496b753`, tag `v3.1.1`, also `origin/upstream`). 190 non-merge commits: v3.0.0-beta.1 … beta.10, v3.0.0, v3.0.1, v3.1.0, v3.1.1.
- **Size:** 1,768 files changed (839 added, 911 modified, 18 deleted; +246k / −20k lines, about 100k of it exported schema JSON).

**Addendum 2026-12-11:** upstream has since released v3.2.0, v3.3.0, v3.4.0 and v3.5.0 (`593585618`; stable; the v3.6.0 betas are ignored). 168 more non-merge commits, `git diff --shortstat v3.1.1 v3.5.0`: 1,421 files changed, +176,689 / −14,740 lines (about 90k of the added lines are in `libretrodroid/` submodules and exported schema JSON). The section "Addendum: v3.1.1 → v3.5.0" sits before "Suggested order"; the owner decisions are renumbered to start with the target question.

Nothing was merged; this is a read-only triage. The 2.31 triage (`docs/desktop/upstream-2.31-triage.md`) pre-sorted betas 1–10 from release notes; the last section says what changed now that the code has landed.

## How the three buckets are meant

- **Direct port.** Take upstream's code through the merge as is. This is logic in `shared/commonMain` (data, sync, repositories, view models, screens), strings and Sigil. The desktop gets the change for free; the work is conflict resolution and a desktop check.
- **Merge, keep gated off on desktop.** Code for things the desktop doesn't have (built-in libretro, dual-screen, streaming in a WebView, root/Magisk, the accessibility service, Android installers, Social). It still comes through the merge, because Android and the desktop share one codebase and `app/` must stay upstream-exact, but it needs no desktop work beyond hiding any new entry point behind `PlatformFeatures`.
- **Clean-room for Linux.** The feature is worth having, but upstream's implementation is Android-only. We take the **behaviour** from the release notes, tests and UI (the spec) and write our own Linux implementation in `desktopMain`, behind the shared interface where one exists.

Commit count by bucket (all 190 sorted; a mixed commit counts once, under its main part): **85 direct port, 64 gated off, 12 clean-room, 29 chores** (17 version bumps and changelogs, test-only fixes, KDoc trims, issue forms, F-Droid and IzzyOnDroid metadata, the RA skill text).

## Merge mechanics (measured)

`git merge-tree --write-tree --name-only -X find-renames=40% main v3.1.1` (dry run, no ref or file written):

- **506 conflicts in 498 files** (v2.31: 200; the 2.31 triage measured 515 against beta.10):
  - 343 "file location": new upstream files in folders we moved. 246 are Kotlin (`ui/components` 70, `ui/screens` 47, `data/emulator` 24, `ui/common` 17), 96 are new string files (they go to `shared` resources), 1 is a root script (`unsystemize-argosy.sh`, `androidMain`).
  - 143 content conflicts: 103 in `commonMain`, 38 in `androidMain`, 1 in `app/src/test`, 1 in the `spikes/` copy of `GameListRow` (rename detection paired it again).
  - 11 modify/delete and 9 rename/delete. Upstream deleted `FirstRunScreen`, `FirstRunViewModel`, `FirstRunInputHandler`, `QrScanner`, `SocialOverlayService`, `AchievementPopup`, `RAConnectionNotification`, `QuickMenuOrbRow` and `FuzzySearch`, all of which we had moved: accept the deletions and remove their desktop `actual`s and callers. `SystemKeyFilter` and `DownloadIndicatorMapper` are our moved copies that rename detection missed: apply upstream's change by hand (`apply_delta.py`).
- **Most-contested files** (288 hunks, about 11k conflicted lines): `UserPreferencesRepository` (one 1,350-line hunk; patched by hand last time too), `RunningAppsViewModel`, `LibraryViewModel`, `strings_settings.xml` (8 locales), `PermissionsSection` and `PermissionsSettingsDelegate`, `SystemStatusBar`, `LibraryScreen`, `GamepadInputHandler`, `BackgroundGames`, `AboutSection` (11 hunks), `FooterHint` (10), `RadioController`, `ConnectedControllerTracker`, `SettingsAboutRouter`, `AmbientAudioManager`, `ArgosyViewModel`, `ArgosyApp`, `NavigationSection`, `InterfaceSection`, `DualScreenManager`, `SettingsModels`, `ScreenshotUploadNotices`.
- **Database:** 222 → 235 (13 migrations). We have none of our own, so upstream's apply as they are on Android:
  - 222→223 resumable download columns on `download_queue`; 223→224 `games.videoNormalizedPath`; 224→225 `home_tiles.parentTileId` (grid folders); 225→226 `managed_installers.includePrereleases`; 226→227 `save_sync.localIdentityHash` (no re-upload of unchanged saves); 227→228 `platform_libretro_settings.audioLatencyMs`; 228→229 `play_sessions.foldedIntoTotal` (other devices' play time).
  - 229→233 music tables (downloads, RomM tracks and index state, game contexts and tags, listens, listen artists, playlist order).
  - 233→234 `changeSeq` on `games` and `game_art`, plus change-stamp triggers; 234→235 rebuilds `music_downloads` scoped by owner and server.
  - **Desktop:** `gen_desktop_migrations.py` copies SQL-only migrations. 231→232 (an index loop), 233→234 (calls `GameChangeTriggers` and `GameArtChangeTriggers`) and 234→235 (reads the active account first) are not SQL-only; the generator stops on them, so port them by hand. Upstream also adds `DatabaseCallbacks` (create the triggers on create, recreate stale ones on open) on `SupportSQLiteDatabase`; `DesktopDatabaseFactory` needs the same through the KMP `SQLiteConnection`. Without the triggers, `changeSeq` never moves and the "lists update from changed rows" work (`24a2192e9`) never refreshes a list on desktop. Extend `DesktopMigrationsTest` to 214 → 235 and add a trigger check.
- **Build and packaging:**
  - JavaSteam moves from the vendored 1.8.1 fork to `in.dragonbra:javasteam` 1.6.0 on Maven Central, and CameraX is dropped (`8200199be`). The desktop classpath changes, so regenerate `desktopApp/flatpak/generated/gradle-sources.json` (`scripts/desktop/flatpak/gradle-sources.py`) or the Flathub offline build fails.
  - Sigil moves twice (`bc9571fee`, `86bd3e4cf`). The Flatpak builds `libsigil-jni` from the submodule, so the bump rebuilds it; check `.nup` title ids and PCSX2 folder-card names on desktop.
  - `beb7a684f` adds an `fdroid` build property to `app/` only; nothing for us.
- **Our own work since v2.31 that meets upstream** (keep ours unless noted):
  - Phase 6 step 2 (`9b60a4258`: catalog v5, Flycast saves, multi-disc launch, `EdenInstall`): `ddb8049e1` moves `FlycastStandaloneConfig` to a shared `IniSections` parser. Take upstream's parser and keep our Linux path. `32c80d2b6` makes Eden saves follow the installed build's save folder (`SavePathRegistry`, `EmulatorSaveRoots`, `SigilSaveHandler`). Check that our Linux Eden roots in `HostSavePaths.desktop.kt` still resolve (save zone).
  - Step 3 (`e60bc288b`, RetroArch core downloader): no upstream overlap. Upstream's `GameLauncher` changes (`398f6f2d8`, `165102bc3`, `32202073b`) are in the Android launcher. Check only that `LaunchProgress` gained a phase that `GameLauncher.desktop.kt` must handle or ignore.
  - Step 4 (`ffaa9a318`, screenshot upload queue): `8172c5bbc` moves screenshot notices onto the one notification card (`ScreenshotUploadNotices`, 3 hunks). Take upstream's card and keep our `DesktopSessionScreenshots` feed.
  - Step 5 (`6a618ec5e`, sysfs readings, status-only Connections): `558680f0a` and `65204b9dc` redesign Connections with per-radio access levels and Bluetooth pairing. `8172c5bbc` adds battery and controller notices that read `HardwareStatsReader`. Map our desktop `RadioController` onto the "read only" access level, and keep our sysfs reader feeding the new notices.
  - Step 6 (`8ff618271`, built-in pads): `662514ddd` (a disconnected saved pad gives up its seat) and `39d673f75` (pads settle before they count) change `ConnectedControllerTracker` and `ControllerPortResolver`. Take both; keep `PlatformInputDevice.desktop.kt`'s built-in list.
  - Step 7 (`55f1c8f6c`, Select+Start quit combo): `577fc553a` adds a Global Hotkeys group under Controls. Its rows are accessibility-service combos (gate off). Our combo can become a desktop row in that group later.
  - Issues #3 and #4 (`PlaySessionPull`, `PlaySessionBackfill`, `RomMConnectionManager`): `9395f07f0` (other devices' sessions count, `foldedIntoTotal`), `3f06e232d` (device-less RomM sessions shown as streaming), `dbcfb0b72` and `123727981` all touch the pull. `PlaySessionPull`, `PlaySessionDao` and `PlaySessionPullTest` conflict. Merge both sides; our full-pull key stays.
  - Our desktop first-run work (Display profile step, Flatpak folder grants, `~/Games` default, the managed-emulators step, Start-is-Next, the Steam shortcut offer from `5dcca9c1b`) lives in `FirstRun*`, which upstream deleted. It has to be rebuilt on the new Setup (section 3, item 1).

## 1. Direct port (shared logic; desktop benefits once merged)

**Security and privacy (take first):**
- `48f3be2cd`, `62315f14c`, `60cb13541`: downloads validate retained requests, canonicalise temp and target paths, keep owner-separated transfer paths and isolate partial files. Part of the download rework below.
- `74d84a0eb`: a client certificate is presented only to its own server, not after redirects or to absolute URLs from the server. It goes with the mTLS feature (section 3); take it in the same batch.
- `6afbf4864`: the QuayPass advert drops its fixed id (#627). Social is off on desktop, but the code is shared.
- `6ad998737`: the accessibility key log records only Home, Back and pad buttons, never typed keys. Android only, but `20b12093c` logs every key without it, so the two must land together.
- Review, not take-first: `af7abe474` tries `https://` then `http://` for an address typed without a scheme. A RomM token could then go over plain HTTP. Acceptable because it matches RomM's own behaviour, but say so in the desktop walk notes.

**Save sync and states** (fragile zone: live-data proof after the merge):
- `39ef4dda9` (#643, `localIdentityHash`) and `3547309fa`: unchanged or clock-only saves are no longer re-uploaded.
- `fd9bd8549`: a save matching the server's newest copy is marked synced, not a conflict.
- `fbcc96d50`, `a14d38387`: background downloads keep a server save inside its channel.
- `f30898ada`: RomM 5.5 snapshot sync from the heartbeat's `SAVE_SYNC` block.
- `2e5850192` (part): a save missing from disk is restored before launch.
- `e8f0525b1`: session end off the main thread for every caller.
- `6f9af1869`: a game launched with an unknown app skips save sync.
- `e12516c22`: save checks read the launching build's folder for shared-config emulators.
- `32c80d2b6`: Eden builds keep separate saves (#648); check against our Linux Eden paths.
- States: `d94ba8589`, `84a664567`, `b92d7272c`, `7dc2b600e`, `9bea978eb`, `b7788d768`. Another core's state never lands in a live slot; states upload under the core named in their header; one server copy per slot per core. These also apply to host RetroArch on Linux.
- Disc serials: `f427d1dcf`, `70e8c9d05`, `7d99a1f5a`, `9cdc37677`. DuckStation and PPSSPP states match by Sigil-read serial; DuckStation memory cards are found by serial. This meets our open DuckStation Flatpak memory-card check (`config/duckstation` vs `data/duckstation`); settle it with live data in the same walk.
- Wii under RetroArch's Dolphin core: `f2283c779`, `b824e1b21`, `b0d0e824e`. They follow `retroarch.cfg`'s save folder, which our host RetroArch layout also reads.

**Downloads** (`ef1ff7c85` plus `6bf1c71c5`, `6b158cfe2`, `febc04da1`, `935941426`, `04964dc3f`, `59051433e`, `eedec2677`, `39f7bf743`): resumable transfers with validated checkpoints and retries (#584, #566), cleaner queue admission, platform syncs that are never dropped, and full folders for PC, DOS and ScummVM (#619). "Release idle wake locks" goes through our wake-lock seam; check that the desktop no-op still compiles.

**Library, Home and collections:**
- Columns Home, the new default for fresh installs: `2e5850192`, `39ef4dda9`, `0a2d6217a`, `33cc11cb3`, `de428d01f`, `f9dc80d60`, `d989b8443`, `26ac4d2c3`. Check it on our Handheld, Desktop and TV display profiles before it becomes the desktop default (`NewInstallHomeLayoutSeed`).
- Building your Library and the cover wall: `2e5850192`, `27220ceb7`, `4f674e099`.
- Change-stamped lists: `24a2192e9`, `27022b331` (needs the desktop triggers above).
- Collections: grid layout, filters and sort (`45cd2a033`, #650), covers for Collection and Library Link tiles (`ee8f33bcd`, #654), `578547e40`, `5cb641464`.
- Grid folders, images and stickers, the Quick Menu and Search redesign, Settings search, the Activity page: `ddb8049e1`. The Power page in the same commit is section 3.
- Menus and lists: `f98738bac`, `877650f6b`, `e8e0d6cea`, `cdd1fde19`, `a69b307f1`, `f5bda9811`, `5e49f38c7`.
- Nested folders in a game's Files list: `f658bcacb`.
- Platform folders can use the server's folder names (`b691f687b`). It moves files through the storage migration; walk it on a desktop library.

**Setup, notifications and keyboard:**
- The rebuilt Setup: `4586cdb5c`, `5fb3c9044`, `fb47ed539`, `6f83d3665`, `3b5b996ff`, `4b8cc7356`, `d793d6f0a`. Shared Compose, but it replaces our `FirstRun*` desktop work (section 3, item 1). `LegacySetupMigration` must run on desktop so existing installs don't see Setup again.
- One notification card everywhere, and battery and controller notices: `8172c5bbc`. The hold-Home Resume overlay in the same commit is bucket 2.
- Controller-driven on-screen keyboard with paste: `2d1dfb666`, `2e8b6db75`. Moved here from the beta pre-triage's clean-room list: it is Compose with the clipboard behind `ClipboardManager`, so it runs in our window. Check that a physical keyboard still types straight into a field, and that Game Mode's Steam keyboard doesn't open over it.

**Play time and RomM:**
- Play time: `9395f07f0`, `3f06e232d` (merge with our issue #3 and #4 code).
- RomM: `72550f50f` (avatar and username stay current), `af7abe474` (addresses without a scheme).
- Remote installs: `3574aee3e` closes the device socket while the screen is off. The new `ScreenInteractivity` needs a desktop actual that always reports on.

**RetroAchievements** (shared parts; run the ra-compliance check): `c47740412` reads achievement comments through `RAWebApi` (#625; new endpoint and models). Its in-game pane is built-in only.

**Music** (`9283ebdaf`, `8d9fde6c0`, `91394aead`, `167801862`; v3.1.0): Navidrome and RomM libraries, playlists, offline downloads, listening stats and music during games. Library, sources, stats and screens are shared and port directly. Upstream lists music as a maintainer domain, so take it unchanged. Desktop playback is section 3, item 4.

**Other shared:** `08ced5948` (the Include Prereleases flag on `managed_installers` and in `GitHubReleaseClient`; our Linux installers can read it, section 3); `86bd3e4cf`, `bc9571fee` (Sigil); `8200199be` (JavaSteam); every new string file, including the music, setup, permissions and network strings.

## 2. Merge, keep gated off on desktop (no Linux work)

| Area | Commits | Note |
|---|---|---|
| Built-in libretro: process slots, Resume with last frames, one copy per game, skip-return-prompt, armGBA, SwanStation, PBP disc swap, audio latency, N64 options, C/Z, launch hang | `123727981`, `0a47059af`, `7a969fae5`, `70554e81f`, `918fdc9ff`, `00f2ef3bd`, `376a9d9c1`, `054c30e58`, `6a9c89e6d`, `9374152cf`, `d33c06877`, `e3300ea43` | `00f2ef3bd`, `054c30e58` and `6a9c89e6d` touch `libretrodroid/` (native, maintainer-locked): take them byte for byte. `7a969fae5` (Resume Hardcore never resumes a casual copy) is RA: the ra-compliance check covers it on Android. The Audio Latency row and the 227→228 column must stay hidden on desktop. |
| RA sign-in reminder | `8732902bd` | Moved here from the beta pre-triage's direct-port list: it fires only in built-in games. |
| Dual-screen, presentation screen, dashboard, Cemu GamePad, app dock on the second screen | `0446c9e37`, `438d941a4`, `79c8056cb`, `0f7de580c`, `bb432feae`, `2739e61fd`, `103cd3146`, `c11ea797e`, `5e2afb588`, `a89d36fd4`, `f7ba4aa36`, `d7f3aa0c2` | No dual-screen on desktop. The YouTube trailer in `5e2afb588` stays off (YouTube trailers stay empty on desktop, PORT_PLAN). |
| RomM emulator streaming (WebView, Selkies, virtual gamepad, stream-first mode) | `6b9ef643e`, `ffabce008`, `1ed19aa58`, `1f8873985`, `dbcfb0b72`, `59b364adb`, `62229a9c0`, `27c68ac01`, `4e309ca64`, `23bad633d`, `f78a733c1`, `55997fb38`, `8940b27a4`, `0c899910f`, `7900fd180`, `3e0e7e435` | Android WebView. Hide the Stream action and stream-first mode on desktop. A Linux take is an owner decision (section 3, item 6). |
| Root, Magisk, pad driver, accessibility service, Home and Back handling, systemized installs | `5dbb8d334`, `c9000c4dc`, `6d76fba39`, `c4a9afa61`, `291c29b3c`, `cde6edae4`, `e2dd71a77`, `6c5d1e26c`, `2d317f89e`, `20b12093c`, `6ad998737`, `577fc553a`, `1652195aa` | Android device plumbing. `577fc553a`'s Global Hotkeys rows are accessibility combos; hide them. "Remove from System Apps" (in `7cf30646c`) is hidden too. |
| Bluetooth pairing and Switch Online pads | `65204b9dc` | Root and Android Bluetooth. On Linux, SDL3 handles these pads itself; nothing to build unless a tester reports one. |
| Android emulators and launch quirks | `712f1cbe6` (Pizza Boy DS), `32202073b` (DuckStation content URIs) | Android packages and intents. |
| In-app APK updates, debug update switches, logcat in diagnostics | `2ac9277b2`, `d66750195`, `8c32b4647`, `9c1ea18be` | The desktop updates through Flatpak; About already hides upstream's updater. |
| Social: Friends Playing, QuayPass | `989471222`, `6afbf4864` | Social is off on desktop (take `6afbf4864` anyway, above). |
| LED brightness in the Quick Menu | `8144ac72d` | Hide unless `AmbientLedManager.desktop` reports a controllable LED. |

## 3. Clean-room for Linux (behaviour from upstream, our own implementation)

Ordered by need: items 1–3 block a sound merge; the rest are value order.

1. **Setup on desktop** (`5fb3c9044` and the setup commits above; part of the merge, not optional).
   - Upstream's pages: RomM sign-in by QR or short code, live permission rows, folder choices with free space, save sync on or off, the controller check, quick customization, the home-app choice and the dual-screen Screens step.
   - Desktop pages: put our Display profile step, the Flatpak folder grants (`/.flatpak-info`), the `~/Games/IceBreaker` default, the managed-emulators step and the Steam shortcut offer back as Setup pages. Hide home-app and Screens.
   - The new `PermissionRegistry` and `SaveSyncGate` refuse to turn save sync on while a "sync-required" permission is missing. The desktop registry must report our Flatpak filesystem grants there, or desktop users can never enable save sync. Save zone: prove it live.
   - "Setup resumes at the first missing step" reads the same registry. A desktop install with nothing missing must open straight to Home.
   - QR sign-in renders a code for a phone to scan. That is Compose and works; the deleted `QrScanner` (camera) goes.
2. **Per-controller layouts and swaps** (`7cf30646c`; beta 9; the question the 2.31 triage left open).
   - **What upstream shipped:**
     - `core/input/ControllerProfiles.kt` holds `ControllerProfile`: `controllerLayout` ("auto", "nintendo", "xbox") plus `swapAB`, `swapXY` and `swapStartSelect`.
     - `data/preferences/ActiveControllerProfiles.kt` edits the profile of the pad that last sent input (`ConnectedControllerTracker.activeController`).
     - Profiles are stored as JSON under the DataStore key `CONTROLLER_PROFILES` in `ControlsPreferencesRepository`. The old global layout and swap keys become the `defaults` for pads without a profile.
     - Profiles are keyed by `controllerIdOf(device)` = `"vendorId:productId:descriptor"` (decimal ids, Android `InputDevice.descriptor`). Lookup tries the exact id, then the first saved id with the same `"vendorId:productId:"` prefix (same model); vendor and product 0 never match by model.
     - `GamepadInputHandler`, `ButtonGlyphs`, `SystemHotkeyDetector`, `QuickSettingsController`, `NavigationSection` and `ControlsSettingsDelegate` all read the active pad's profile. Built-in remaps also fall back to the same model (`ControllerMappingDao`; libretro only).
   - **What we have:**
     - `NavigationButtonMaps` (commonMain, DataStore key `navigation_button_maps`, in the backup keys) holds per-controller key-code permutations, keyed by SDL GUID.
     - `SdlGamepadSource` builds the device descriptor as `"<GUID>:<location>"`, and `NavigationButtonRemapper.controllerKey` keeps the GUID.
     - `DesktopGamepadDispatcher` applies the map before `GamepadInputHandler`, and the swaps are applied after it. Today those swaps are global.
     - The Button Mapping screen (`ButtonMappingSection`) and the controller input mode (Auto / Steam Input / SDL3) sit on top.
   - **Where they collide:**
     - (a) Two per-pad stores with different keys for one pad.
     - (b) If the desktop `controllerIdOf` is built from our descriptor as is, the USB location becomes part of the id, so a pad moved to another port loses its exact match and falls back to the model match.
     - (c) Under Steam Input every virtual pad reports 28de:11ff, so the model fallback gives all of them one profile, and "auto" layout detection sees Steam's pad rather than the real one.
     - (d) `ControlsSettingsDelegate`, `NavigationSection`, `GamepadInputHandler` and `ButtonGlyphs` conflict with our mapping code (4–6 hunks each).
     - (e) Two per-controller settings places: Navigation (layout and swaps) and Button Mapping (remaps).
   - **Recommendation:**
     - Take upstream's profiles for layout and swaps; they replace our global swaps with no data migration.
     - Keep `NavigationButtonMaps` as the remap layer beneath them; upstream has no equivalent.
     - Give the desktop actual of `controllerIdOf` the form `"vendorId:productId:<GUID>"` (no location), so both stores name a pad the same way.
     - Feed "auto" from SDL3's `SDL_GetGamepadType` instead of the device name.
     - Show Button Mapping under Navigation as "for this controller".
     - Under Steam Input, accept the shared profile: Steam's own per-pad config is the right place there.
3. **Expect/actual drift for the new Android classes.** As with v2.31, upstream grew classes our `expect`s mirror, so the desktop needs new members or new actuals:
   - `ConnectedControllerTracker.activeController`;
   - `RadioController` access levels;
   - `AmbientAudioManager` (+347 lines: queue, seek, track end, game playback policy);
   - `HardwareStatsReader`, used by the battery notices;
   - `BackgroundGames`, `PowerActions`, `ScreenInteractivity`, `PermissionRegistry`, `EmulatorDataAccess`;
   - the music `TrackDecoder` (`MediaCodec`) and `MusicDirectoryManager`.
   Run `expect_drift.py`, `expect_orphans.py` and `sigdiff.py`.
4. **Music playback on desktop** (v3.1.0). Our `AmbientAudioManager.desktop.kt` already plays theme audio through libmpv; extend it to upstream's queue, seek and track-end API. `TrackDecoder` (loudness and spectrum) can decode through libmpv or be a no-op on desktop at first. Media keys and the shell's now-playing come from MPRIS on the session bus (`--own-name=org.mpris.MediaPlayer2.<app id>`). Owner decision: enable music on desktop in this merge, or keep its entry points hidden until a follow-up step.
5. **Client-certificate RomM servers** (`aff1659d8`, `74d84a0eb`; beta 6). The OkHttp side is shared. Android picks the certificate through `KeyChain`. On Linux: a PKCS#12 file chosen through the FileChooser portal and copied into the app's data folder (mode 0600), with its password in the Secret portal (libsecret). Jellyfin is off on desktop, so only RomM matters.
6. **RomM emulator streaming** (`693ee7116`, `3e0e7e435`; RomM 5.3+). Upstream embeds Selkies in a WebView, with a virtual gamepad bridged into the page. Linux: open the stream page in the user's browser through the OpenURI portal, where the browser's own Gamepad API works. Stream claims and the 5-minute grace already go through `PlaySessionTracker` (shared). Owner decision: there is no web view on desktop, and under Game Mode a browser window is awkward.
7. **Gameplay videos in a game's screenshots** (`7cf30646c`, `videoNormalizedPath`). The viewer UI is shared; on desktop, play through our libmpv surface (the video-wallpaper path) instead of ExoPlayer. RomM-hosted videos only; YouTube stays off.
8. **About debug tools** (`3f08ea916`, `e58676531`). Diagnostics export and the crash recorder are shared; hook our desktop uncaught-exception handler into it. The controller test should read SDL3 events (it can show both the raw SDL button and the remapped key). Display info should list our display profile and the monitor list instead of Android `Display`.
9. **Power page** (in `ddb8049e1`). Upstream sleeps, restarts and powers off through root or the accessibility service, after pushing saves. Linux: `org.freedesktop.login1` (Suspend, Reboot, PowerOff) through `flatpak-spawn --host systemctl`, which our existing `org.freedesktop.Flatpak` talk-name allows; keep the save push before it. Under Game Mode, Steam owns power, so hide the page there. The Activity page is Argosy's own notice log and ports directly.
10. **Launch a game with any installed app** (`f906c883d`, #651; `6f9af1869` skips save sync for it). On desktop, the app picker would list host `.desktop` entries (host Flatpaks and native apps) through the existing host app list behind our app tiles, launched with `flatpak-spawn --host`. Save sync stays off for such a launch, as upstream does.
11. **Edit external emulator settings** (`165102bc3`, `a12b12ac3`, `398f6f2d8`; root on Android). The config specs (Dolphin, DuckStation, Eden, Cemu, ARMSX2, Vita3K) and the INI/XML/YAML readers and patchers are shared; `EmulatorDataAccess` is the root seam. On Linux the files are plain user files. The emulators we already grant (Dolphin, DuckStation, Eden, Cemu, PCSX2, Ryujinx, RetroArch) are writable today, but the relative paths differ, so each spec needs a Linux path table, kept in our catalog. Upstream checked these tables against the emulators' sources; do the same for the Linux paths (upstream mandate). Owner decision on scope.
12. **Include Prereleases for managed installers** (`08ced5948`). The column and the GitHub client are shared. Make `ManagedInstallerManager.desktop` pick prerelease and nightly AppImage assets when it's set.
13. **Switch 2 (.nup) through the Eden NX2 fork** (`320f856e7`). Sigil reads the title id on desktop too. Launching needs a Linux NX2 build; add a catalog entry only if one exists, verified against its sources. Upstream keeps save sync off for it, and so do we.

## v3.0.0 betas 1–10: what landed against the 2.31 pre-triage

- **Unchanged:** settings search, reduced motion, Columns Home, Building your Library, grid folders and stickers, the Quick Menu and Search redesign, resumable downloads, full PC/DOS folders, RomM 5.5 snapshot sync, missing-save restore, DuckStation/PPSSPP serial matching, RetroArch Dolphin Wii saves, the large-save freeze fix, the menu input-leak fix, the library filter fix and the crash recorder: all direct port, as pre-triaged. The bucket 2 list (several built-in games at once, armGBA, Switch Online pads, dual-screen videos, Android managed installers, Remove from System Apps, the Thor and Retroid Home fixes, APK update prompts, ARMSX2 memory cards) is unchanged.
- **Moved:** the RA sign-in reminder (beta 1) is built-in only, so it is bucket 2. C and Z on six-button pads (beta 3) is built-in only, so it is bucket 2; the library-filter half stays direct. The controller keyboard with paste (betas 1, 3) is a direct port with a desktop check, not clean-room.
- **Grew:** per-controller layouts (beta 9) landed as the profile model above, now with a concrete recommendation. Include Prereleases (beta 8) is partly shared (DB column and GitHub client). Power and Activity (beta 7) splits: Activity is direct, Power is clean-room.
- **Dropped:** nothing. Every pre-triaged item shipped in v3.0.0.
- **New since beta 10** (v3.0.0 final to v3.1.1):
  - music;
  - launch with any app;
  - collections layout and covers;
  - nested Files folders;
  - external emulator config editing;
  - SwanStation and Pizza Boy DS;
  - platform folders by server name;
  - Eden build-specific saves;
  - RA comments;
  - play time from every device;
  - the #643 no-re-upload fix;
  - change-stamped lists;
  - scheme-less addresses;
  - the LED row.

## Addendum: v3.1.1 → v3.5.0 (168 commits)

Upstream shipped v3.2.0 (custom grid edit mode, surface materials, notice redesign), v3.3.0 (RomM-less mode, BIOS import), v3.4.0 (Steam Cloud backups, performance profiles, newer RetroArch cores) and v3.5.0 (shaders, GBA DS, Joey64, azahar-rf, Windows 3.x and 9x) after the sections above were written. Buckets mean the same as above. Commit count: **90 direct port, 38 gated off, 7 clean-room, 33 chores** (version bumps, changelogs, test-only and KDoc commits, a skill update, two debug harnesses). Everything in sections 1–3 above still stands unless this addendum says it moved.

### Merge mechanics, v3.5.0 against `main`

`git merge-tree -X find-renames=40% main v3.5.0` (dry run): **761 conflicts** (v3.1.1: 506):
- 508 file location (v3.1.1: 343): 165 more new upstream files in folders we moved. The custom grid editor, notice band, RA tiles and shader files are most of them.
- 223 content (v3.1.1: 143): 218 under `shared/src`, 2 in `app/src`, 1 in `spikes/`, 1 in `gradle/libs.versions.toml`, 1 in `RomScanner`.
- 15 modify/delete and 14 rename/delete (v3.1.1: 11 and 9), plus 1 directory-rename split on `data/social/discord`.
- New deletions to accept, all files we moved: `FeatureTileSetup`, `FeatureTileSetupModal`, `FeatureTileSetupController`, `HomeTilePickerModal`, `PageChooserModal` (the custom grid pickers replace them). Remove their callers and any desktop `actual`s. The v3.1.1 deletions (`FirstRun*`, `QrScanner`, `FuzzySearch` and the rest) are unchanged.
- Still the same hand-patch files: `UserPreferencesRepository` (+68 lines upstream), `SystemKeyFilter` and `DownloadIndicatorMapper` (modify/delete, `apply_delta.py`).
- Newly heavy files (most lines changed upstream, each with our moved copy in `commonMain`): `HomeViewModel` (731), `HomeScreen` (517), `HomeInputHandler` (472), `CustomGridState` (730), `HomeCustomGrid` (383), `GameDao` (736), `BiosRepository` (448), `RaSummaryTile` (925, rewritten), `ShaderChainManager` and `ShaderPreviewRenderer` (524 and 599; we have `desktopMain` actuals for both), `LibretroActivity` (495, gated). The new files are big: `GridEditorModels` (926), `NoticeBand` (784), `GridEditorController` (778), `FullScreenPicker` (502).
- Settings: `SettingsModels`, `SettingsInitRouter`, `PerformanceProfilesSection` (new), `ShaderPickerModal`, `BiosSection`, `InterfaceSection` and the string files conflict again; the `strings_*` files conflict again in every locale.

**Database:** upstream 235 → 245 (10 migrations; ours is 222, so one jump of 23 from our side):
- 235→236 reset `games.saveFeatures` for Game Boy platforms (re-detect with the new `save.sram` rule).
- 236→237 `games.playableInPeanuts`.
- 237→238 `home_grid_pages` gets `gridKind`, `startLine`, `blurPercent`, `dimPercent` and a re-keyed unique index; `home_tiles.fillRow`.
- 238→239 `games.metadataState` (RomM-less local metadata).
- 239→240 `firmware.isLocal`.
- 240→241 `romm_steam_games`.
- 241→242 `performance_profiles` and `performance_profile_assignments`.
- 242→243 `platforms.decompressNsw` (NSZ/XCZ downloads).
- 243→244 rebuilds `romm_steam_games` keyed by owner (reads `romm_accounts`) and drops `performance_profiles.targetFps`.
- 244→245 `performance_profiles.autoTargetFps` and `auto_tuning_games`.
All ten are plain `execSQL` calls with no Kotlin logic, so `gen_desktop_migrations.py` should take them as they are; 243→244 is the one to read before trusting (its `INSERT ... SELECT` joins `romm_accounts`, which our schema has). The hand-ports from before (231→232, 233→234, 234→235) are unchanged. New: `DatabaseCallbacks` now also calls `GameIdHighWaterMark.raise(db)` on open; `DesktopDatabaseFactory` needs it next to the change-stamp triggers. Extend `DesktopMigrationsTest` to 214 → 245 and add a grid-page row check. The performance and Steam tables are inert on desktop but must exist for the exported schema to match.

**Build:** `gradle/libs.versions.toml` adds `coil-gif` and `coil-video` (Android decoders; `commonMain` must not take them, see the GIF item below). `.gitmodules` adds `glslang` and `SPIRV-Cross` under `libretrodroid/` (gated; do not fetch them for the Flatpak). The `sigil` pointer moves again (`5053840ba`, `3aa322593`): rebuild `libsigil-jni`. The v3.1.1 JavaSteam/Gradle source regeneration still stands, and `JavaSteamClientDriver` grows by 193 lines; regenerate `gradle-sources.json` once, after the final merge.

### 1. Direct port (90)

**Security and privacy (take first):** none new. The v3.1.1 list stands. `c92804c14` is the nearest: a save clear can no longer delete a save root or the folders above it, so take it with the save batch below.

**Save sync and states** (fragile zone: `GET /api/saves`, negotiate `no_op` twice, one launch and quit with an upload, on Android and on desktop):
- GBA and Game Boy: `5053840ba` (GBA saves through Sigil for PokeDaisy and the mGBA, VBA-M, gpSP and VBA Next cores, RTC footer split out), `3aa322593` (a GBA save in another emulator's form restores in the target's form, on every server), `ee2753759` (single-file Game Boy saves go up as `save.sram`), plus migration 235→236. This revisits the v3.1.1 `localIdentityHash` work; re-run its proof.
- Emulator switches: `3d8aa7916` (RetroArch states resolve the game's own core, switching emulators no longer re-pushes a save the server already has). It touches the same state-slot code as v3.1.1's states batch (`d94ba8589`, `b92d7272c`); take both together.
- Folders: `b0d50b570` (MAME and FB Alpha 2012 saves in their cores' folders), `b087a68e2` (melonDS follows its save folder), `ccc63c2ec` (a missing save folder reads as absent, only unlistable storage is unreadable), `5dc273e3e` (Switch 2 saves reach Sigil as `switch2`), `c92804c14` (above).
- Smaller: `fa9a2ffa3` (pending downloads that are no-ops are dropped), `0b54faf86` (no backup notice with no save on disk), `e5d5db67d` (no save is Absent, not a failed cache). v3.3.0's "false save conflicts after a game session" and "Peanuts saves on older RomM servers" fall inside the commits above and `6e84a2ba4`.
- Play sessions (overlaps our issues #3 and #4): `2885979b9` (upload on every RomM connect and on leaving the foreground, pull on return), `5d6270a14` (pulls reach back past the newest held session), `644e409ba` (pulls find other devices through the session listing, which device tokens can read). `PlaySessionPull` grows another 226 lines and `PlaySessionPullScheduler` 37. This is a third round on the file we already merge by hand: keep our full-pull key and re-run the pull test.
- Downloads: `3511819cb` stages ROM downloads in Argosy's folder on the destination volume and finishes by rename or an append-only copy, never truncating in the ROM folder. It sits on top of the v3.1.1 download rework; check it against our `~/Games` default and Flatpak grants (a rename across the sandbox bind mounts can fail and must fall back to the copy).
- BIOS and firmware, shared parts: `8ba32b8b2` (firmware copied once, unchanged rows not rewritten), `1a8def8cb` (BIOS prune skips firmware the user skipped and confirms), migration 239→240.

**RetroAchievements** (run ra-compliance before the merge lands): `2e7971186` and the tile commits `0bb41216e`, `af717fad9`, `dcec9485b` (tiles open the achievement list, follow-a-game shelf, local rows first), `9b11d5798` (unlock notice shows what RA records), `57155d276` (friends see hardcore only when RA recorded it), `8dd1bacbf` (hardcore warns that unlocks count as softcore until approval). No wire-shape change to `RAApi`; the checks are the hardcore flags and text. The built-in hardcore commits are bucket 2.

**Home, custom grid and look** (all shared Compose; heavy conflicts in `HomeViewModel`, `HomeScreen`, `CustomGridState`):
- Custom grid edit mode and its pickers: `148921b9b`, `98157b753`, `917d9a4a6`, `2f0608d8d`, `f9bddb2c2`, `b347962f0`, `f127f7042`, `15b81a0a4`, `b67cf07ba`, `74f9cf0b4`, `dc3dcd9f2`, `46a3121ea`, `5b1242ecf`, `45492e4c6` (empty footer band; the PICO-8 half is gated). Hold A opens it on a pad; it needs a mouse and keyboard path on desktop (decision 4 below). `52959e31b` moves its controls to the second screen and is gated.
- Card stacks for collections and Library Links: `fb42f9cf6`, `9fb1b05d7`, `abc2da87e`, `5f03c87c8`, `a76f22f40`.
- Surface materials (Auto, Solid, Translucent, Glass), cover glow, light-theme ink: `438ee5fe7`, `cd2823c6b`, `ae498eeaa`, `f72471a86`, `cd462f3c8`, `4618ff0b9`, `ebf66784e`, `47c3ea744`, `b8f75a086`, `13773082f`, `ab933a515`. Glass blurs the scene; check frame cost on the Desktop profile under software GL, and leave Auto on Solid there if it stutters.
- Columns Home: `8c417e7d8` (marks running games, Resume shows the game in an external emulator). v3.3.0's redesigned launch animation is in the Home commits above. The earlier recommendation holds (Columns Home default for Handheld and TV; walk Desktop first), but the walk now includes the edit mode.
- Smaller UI: `c6a3b049b` (compact status bar), `bc5fb986a` (no unseen-activity dot), `8e0b512d8` (mini quick menu below 720 dp, useful for a small window), `48cb3f657`, `a6d79bb3e`, `276f02d1d` (music pill only), `ef28555ac` and `e39e4eb34` (upright 3D boxes; `ImageCacheManager` conflicts, check the image redraw is not Android `Bitmap`), `a347ca5cc`, `7ebfd2a64`, `f94bec691` (solid 7z unpack), `1f720280a`, `8fc4a9b2e`, `2fed28554` (manuals reopen on the last page), `65d69c749` (recap not blank), `ed915fa72`, `ba429bbed`, `cc863b90d`, `600a7c274`, `7dd1e5c2a`.
- Notices: `1549c5a7c`, `46334bb4e` replace `NotificationCard` with `NoticeBand` (capsule on the nearest edge, stacked and batched, corner setting). This revisits the v3.1.1 step-4 and step-5 note ("take upstream's card, keep our screenshot feed and sysfs notices"): the advice holds, but the target is `NoticeBand`, and `ScreenshotUploadNotices` and `SessionEndNotices` conflict again.
- Music UI trims only; the v3.1.1 music recommendation (take it, keep hidden) holds.

**Library, platforms, emulators (shared registries):** `6e84a2ba4` (RomM-less mode: metadata providers, ROM scanning, safe deletes; its Peanuts and Banana half is gated), `39b5b93ff` (library sync links existing local games), `f8940ed0f`, `ff71eb460`, `b01a60654`, `f74190649` (sync writes a page per transaction, runs once), `b473adabe` (switch-2 maps to Switch 2), `1d1a51efd` (Windows 3.x and 9x as DOSBox Pure platforms; add them to our catalog v5 and the `.dosz` and `.jsdos` rule), `491dd379a` (NSZ and XCZ kept compressed; show the row only for an emulator that reads them), `c3113ef89` (deleting a Switch game removes `.nup` build files), `6312f1c75`, `e16e0148a` (Model 2 and 3, FBNeo for MAME), `30a7250e3` (picker names each download's source; check it against our managed emulators), `dc3dcd9f2`. `GameDao` grows 736 lines: the library queries are the most likely place for a silent behaviour change, so run the library tests.

### 2. Gated off on desktop (38)

- **Built-in libretro, native and process work** (`libretrodroid/` is maintainer-locked: take byte for byte): `ed9bbb614` and `96c704216` (slang and glslp shader presets with `glslang` and SPIRV-Cross; adds two submodules), `d76336365` (analog triggers). The rest are Android process and state commits: `0668e6d6e`, `35c3cdb5e`, `21c0debd9`, `b421b74e6`, `7d4d67c32`, `5e0696529`, `ba57c18b6`, `d5b1f7cd1`, `7aa737b1c`, `8ce9810cf`, `8b21f1c80`. `0668e6d6e` (hardcore games run in their own process) and `8dd1bacbf` are RA; the check covers them on Android.
- **GBA DS** (`8991d64f4`, `70477aa91`): built-in core with a second screen on the other display, and a root install into RetroArch's folder. Hide both.
- **Performance profiles** (`3aab8daf1`, `61b0383f3`, `668afbd2c`, `920f3d3e9`; rooted Qualcomm clocks, Auto tuning): hide the Settings section and the quick menu rows. Tables 241→245 stay empty. Our sysfs readings are read-only on purpose and stay that way.
- **Dual-screen:** `52959e31b`, `82e7b021b`.
- **Android emulators:** `a0a0c6f27` (PokeDaisy), `3ce6c0a5b`, `fbd511c91`, `e7d21d2d4`, `974725eb6` (Peanuts and Banana Native, root keys), `bbbee87f6` (azahar-rf), `10299f4d9` (Joey64), `58852fbab` (ARMSX1), `b457140ac`, `4226d635c` (DroidDeck). Their save-path rules are shared and ride the merge; none has a Linux build we ship. If a Linux `azahar` Flatpak id differs from the build detection added in `bbbee87f6`, check that the detection does not misfire.
- **Launch and Android quirks:** `e9b16b82c` (launch art held until the game draws), `0e0b21484` (Home double-tap passthrough), `3b56dfcc1`, `08692f230` (Android usage scans), `9676620eb` (manuals from a separate process).

### 3. Clean-room for Linux (7)

1. **Shader picker on desktop** (`9716f1e6c`, `8ad146ebb`). Upstream's picker now installs presets from any GitHub URL and imports `.zip`, `.glslp` and `.glsl` files, and `ShaderChainManager` and `ShaderPreviewRenderer` were rewritten to match. Our `desktopMain` actuals for both break at compile time. Port the picker UI; on desktop, presets land in host RetroArch's `shaders/` folder (a Flatpak grant we already hold) rather than the built-in pipeline. Fix the `actual`s first, since this blocks the build.
2. **BIOS for RetroArch and external launches** (`cc07c6cad`, `8ff43c74d`, plus BIOS import in `6e84a2ba4`). Needs a Linux destination table per emulator (RetroArch `system/`, Flatpak data dirs, DuckStation and PCSX2 folders) verified against each emulator's own docs (upstream mandate). Without it the shared code writes Android paths.
3. **Steam Cloud save backups to RomM** (`2dbbd7a47`, migrations 240→241 and 243→244). Reads Steam's per-app data through JavaSteam and uploads it as saves. On Linux the data would come from the host Steam userdata (grant needed) or from JavaSteam alone. Save zone and a Steam credential: hide for 1.1.0 (decision 7).
4. **Newer RetroArch cores** (`52f41b295`: PS2, PS3, Vita, Wii U, Xbox 360). Our Phase 6 core downloader reads the libretro buildbot index; check which of those cores exist for Linux x86_64 and aarch64 and add them to the catalog only if they do.
5. **Animated GIF and video backdrops** (`4ecdbe5f7`; `coil-gif`, `coil-video`). Android decoders. On desktop, Skia can decode animated GIFs and libmpv (already used for the video wallpaper) can play video backdrops; first show a still frame and keep animation for a later step.

### Where 3.2–3.5 revisits a v3.1.1 item

- **Setup and permission registry:** `PermissionRegistry`, `SaveSyncGate` and `SetupRouter` are barely touched (3 to 4 lines). RomM-less mode adds a Providers page (`SetupProvidersPage`, `SetupProvidersDelegate`). Recommendation holds; add the page to the desktop Setup and keep the empty-registry-opens-Home rule.
- **Controller profiles:** `ControllerProfiles`, `ControllerPortResolver` and `ConnectedControllerTracker` conflict only in the trackers we already merge by hand. Holds.
- **Music, hidden:** holds. **Columns Home:** holds, with the edit-mode walk. **Change-stamp triggers:** holds; `GameDao`'s +736 lines make the trigger check more important, not less. **JavaSteam and Gradle sources:** holds, regenerate once at the end.
- **Notifications:** see the Notices bullet above.

### Overlaps with our Phase 6 desktop work

- **Catalog v5, Flycast, multi-disc, `EdenInstall`:** no new upstream change; `1d1a51efd` adds platforms to the catalog (above).
- **RetroArch core downloader:** `52f41b295` and the shader and BIOS items above.
- **Screenshot upload queue and sysfs notices:** `NoticeBand` (above).
- **Connections and `RadioController`:** conflicts again in the file, no new feature.
- **Select+Start quit combo, handheld seat picker:** none; `d76336365` reads triggers in the built-in core only.
- **Play sessions (issues #3, #4):** three new commits (above).

### Target: v3.1.1 or v3.5.0

Recommend **v3.5.0, in one merge**. Against v3.1.1, v3.5.0 has 255 more conflicts (761 vs 506), but about 165 of them are file-location moves that `rewrite_imports.py` and the move helpers resolve mechanically, and the content conflicts concentrate in Home and the custom grid, which would be hit again by a second merge anyway. Merging v3.1.1 first and v3.5.0 shortly after means resolving `HomeScreen`, `HomeViewModel`, `PlaySessionPull`, `GameDao`, `SettingsModels` and the string files twice, running two live-data save proofs and two Flatpak walks, and two database ports (222 → 235, then 235 → 245). The 1.1.0 Flathub submission wanted the merge first; one merge puts us on the newest stable, and Flathub reviewers see one jump. The cost is a larger walk surface (custom grid, glass, BIOS, notices) and a later 1.1.0 date. If the first pass leaves far more hand conflicts than the 2.31 and 3.1.1 estimates, fall back to the `v3.1.1` tag on the same branch; nothing in this triage depends on the choice.

## Suggested order

1. **Prepare.**
   - Delete the 71 old v2.24 copies under `spikes/compose-desktop-library/src/upstream/` on the merge branch first (rename detection paired one again), or run `landing_check.py` afterwards.
   - Merge in a worktree (`../argosy-desktop-merge`, branch `merge/upstream-3.1.1`) with the helpers in `scripts/desktop/merge/` (README): `resolve_hunks.py` for imports and `androidMain`, `auto2.py` for rewriter-only hunks, `pick.py` and `hunkdiff.py` for the rest, `rehome_blocks.py` and `extracted_deletions.py` for moved blocks.
   - Then `rewrite_imports.py`, de-duplicate imports, and run `node scripts/gen-tokens.mjs`.
2. **Take upstream's side** of bucket 2 and the 96 string files; place the 246 new Kotlin files: pure Kotlin goes to `commonMain`, Android imports go to `androidMain` with a seam.
3. **Resolve bucket 1**, security items first, keeping our issue #3/#4 pull code and the Phase 6 desktop files.
4. **Desktop DB:** regenerate `DesktopMigrations`, hand-port 231→232, 233→234 and 234→235, wire the change-stamp callbacks into `DesktopDatabaseFactory`, and extend `DesktopMigrationsTest` to 214 → 235.
5. **Clean-room items 1–3** (Setup pages and the permission registry, controller profiles, expect drift), so all three targets compile and the desktop is usable.
6. **Packaging:** regenerate `gradle-sources.json`; build Sigil from the bumped submodule.
7. **Gates:**
   - `:shared:desktopTest` and `:app:testDebugUnitTest` (test sources), run through `quiet.sh`;
   - `landing_check.py 29e350f7b <target tag>` (v3.5.0 if the owner agrees);
   - a Flatpak build and a start on a copy of a 222 database (migration to 235, or to 245 for v3.5.0; lists refresh after a library sync);
   - save-sync live check on Android (plain v3.1.1 APK vs the merge from snapshot `saves-baseline`, `no_op` twice) and on desktop (`GET /api/saves`, negotiate `no_op` twice, one launch and quit with an upload);
   - the DuckStation memory-card check;
   - `node scripts/pii-scan.mjs scan`.
8. **Open a PR to `main`** from the merge branch (the owner merges; never push to `main`), then publish to icesuite-test as a closed step.
9. **Later steps**, in order: clean-room items 4–13, after the owner decisions below.

## Owner decisions needed

**Answered 2026-12-12 (owner): Decision 0 is v3.5.0 in one merge; decisions 1–12 accepted as recommended below.**

0. **Target: answered 2026-12-12 (owner): v3.5.0 in one merge.** The numbering below keeps its earlier order; decisions 8 to 12 are new.
1. **Per-controller layouts:** take upstream's profiles for layout and swaps, keep our remaps beneath them, key both by `vendor:product:GUID`. *Recommend yes.*
2. **Music on desktop:** enable it in this merge through libmpv (with MPRIS later), or merge it hidden and enable it in its own step. *Recommend hidden now, own step next: it needs playback API work and a desktop walk.*
3. **RomM streaming:** keep hidden, or open the stream in the browser through the portal. *Recommend hidden for 1.1.0; revisit if testers ask.*
4. **Client certificates:** build the PKCS#12-file version for RomM. *Recommend yes, after the merge; it's small and self-contained.*
5. **Power page:** suspend, restart and power off through host `systemctl`, hidden under Game Mode. *Recommend yes, suspend and power off only, behind a confirmation.*
6. **External emulator config editing:** build Linux path tables for the emulators we already grant, or leave it hidden. *Recommend hidden for 1.1.0; it is a large, upstream-verified data job.*
7. **Columns Home as the desktop default** for new installs. *Recommend yes for the Handheld and TV profiles, and keep the current default for the Desktop profile until it has been walked.*
8. **Custom grid edit mode on desktop:** hold A on a pad; add a right-click or key to open it, or hide it until a walk. *Recommend hide for 1.1.0 and enable after a Desktop-profile walk; no data loss either way (migration 237→238 is harmless).*
9. **RomM-less mode** (v3.3.0, experimental): show local-library setup on desktop. *Recommend hidden for 1.1.0; our desktop users all have RomM, and it adds a Providers Setup page and a scanner to prove.*
10. **Shader presets and BIOS tables:** build the Linux destination tables for shaders and BIOS (clean-room items 1 and 2). *Recommend BIOS yes after the merge (it fixes RetroArch launches), shaders when the compile break is fixed.*
11. **Steam Cloud backups:** keep hidden. *Recommend hidden: it needs a Steam login and host Steam data, and writes saves to the server.*
12. **Glass and Translucent materials as options on desktop:** *Recommend yes, with Auto resolving to Solid on the Desktop profile until frame cost is measured.*

Decisions 1 to 7 are unchanged by 3.2 to 3.5. Decision 2 (music hidden) now also covers the three music-pill UI commits.
