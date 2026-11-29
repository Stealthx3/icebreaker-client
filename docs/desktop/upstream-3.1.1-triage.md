# Upstream v2.31–v3.1.1: what IceBreaker takes as is, and what it rebuilds for Linux

First analysis 2026-11-29, for Phase 6 step 8.

- **Our base:** upstream **v2.31.0** (`29e350f7b`), merged into `main` on 2026-11-21, plus our Phase 6 steps 2–7.
- **Target:** **v3.1.1** (`a1496b753`, tag `v3.1.1`, also `origin/upstream`). 190 non-merge commits: v3.0.0-beta.1 … beta.10, v3.0.0, v3.0.1, v3.1.0, v3.1.1.
- **Size:** 1,768 files changed (839 added, 911 modified, 18 deleted; +246k / −20k lines, about 100k of it exported schema JSON).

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
   - `landing_check.py 29e350f7b v3.1.1`;
   - a Flatpak build and a start on a copy of a 222 database (migration to 235; lists refresh after a library sync);
   - save-sync live check on Android (plain v3.1.1 APK vs the merge from snapshot `saves-baseline`, `no_op` twice) and on desktop (`GET /api/saves`, negotiate `no_op` twice, one launch and quit with an upload);
   - the DuckStation memory-card check;
   - `node scripts/pii-scan.mjs scan`.
8. **Open a PR to `main`** from the merge branch (the owner merges; never push to `main`), then publish to icesuite-test as a closed step.
9. **Later steps**, in order: clean-room items 4–13, after the owner decisions below.

## Owner decisions needed

1. **Per-controller layouts:** take upstream's profiles for layout and swaps, keep our remaps beneath them, key both by `vendor:product:GUID`. *Recommend yes.*
2. **Music on desktop:** enable it in this merge through libmpv (with MPRIS later), or merge it hidden and enable it in its own step. *Recommend hidden now, own step next: it needs playback API work and a desktop walk.*
3. **RomM streaming:** keep hidden, or open the stream in the browser through the portal. *Recommend hidden for 1.1.0; revisit if testers ask.*
4. **Client certificates:** build the PKCS#12-file version for RomM. *Recommend yes, after the merge; it's small and self-contained.*
5. **Power page:** suspend, restart and power off through host `systemctl`, hidden under Game Mode. *Recommend yes, suspend and power off only, behind a confirmation.*
6. **External emulator config editing:** build Linux path tables for the emulators we already grant, or leave it hidden. *Recommend hidden for 1.1.0; it is a large, upstream-verified data job.*
7. **Columns Home as the desktop default** for new installs. *Recommend yes for the Handheld and TV profiles, and keep the current default for the Desktop profile until it has been walked.*
