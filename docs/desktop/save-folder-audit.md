# Save folder audit: where IceBreaker puts a save before an emulator has ever run

Audit date: 2026-12-16. It asks, for every Linux emulator except RetroArch, whether IceBreaker and the emulator agree on the save folder when no config or save folder exists yet. The table was read from IceBreaker's code and from upstream source; what was also run is listed below. Upstream links point at branch tips as fetched that day, so line numbers can drift.

**Main result:** the folder names and their upper/lower case are right, except DuckStation's Flatpak folder. What goes wrong is the choice between candidates: `HostSavePaths.existingFirst` falls back to a fixed order (EmuDeck, Flatpak, native) and never asks which install IceBreaker is about to launch.

**Proven or only read.** Proven in the lab: RetroArch's folders for Gambatte (not in this table), problem B (a write into a folder that was missing at start stays in the sandbox), and 1.0.2 uploading nothing when Dolphin does not use the placed save, with a stand-in for Dolphin. Every row of the table below is only read, including Dolphin's own folder.

Short names used below:

- **HSP** = `shared/src/desktopMain/kotlin/com/nendo/argosy/data/emulator/HostSavePaths.desktop.kt`
- **Sigil handler** = `shared/src/commonMain/kotlin/com/nendo/argosy/data/sync/platform/SigilSaveHandler.kt`
- **Save roots** = `shared/src/commonMain/kotlin/com/nendo/argosy/data/sync/platform/EmulatorSaveRoots.kt`
- **Resolver** = `shared/src/commonMain/kotlin/com/nendo/argosy/data/sync/SavePathResolver.kt`
- **Registry** = `shared/src/commonMain/kotlin/com/nendo/argosy/data/emulator/SavePathRegistry.kt`
- **Units server** = a RomM server that takes Sigil save units. The save goes through Save roots, which drops a candidate that lacks the layout's anchor folder (Sigil handler:211, :452). That removes every EmuDeck candidate except Dolphin's. **Older server** = any other; the Resolver and folder handlers use the candidates as listed.
- "Flatpak" paths are under `~/.var/app/<id>/`. Flatpak sets `XDG_DATA_HOME` and `XDG_CONFIG_HOME` to that tree's `data` and `config` ([flatpak-run.c L4166-4167](https://github.com/flatpak/flatpak/blob/main/common/flatpak-run.c#L4166-L4167)).

| Emulator | Folder IceBreaker uses on a fresh install | Emulator's real default | Verdict | Notes |
|---|---|---|---|---|
| Dolphin, GameCube | `~/Emulation/saves/dolphin/GC`, for every install kind (HSP:24, :94, :107; Save roots:77; older server: `GciSaveHandler.kt`:295, :385) | Flatpak `data/dolphin-emu/GC`. Other installs: `~/.dolphin-emu` if it exists, else `~/.local/share/dolphin-emu` ([UICommon.cpp L440-475](https://github.com/dolphin-emu/dolphin/blob/master/Source/Core/UICommon/UICommon.cpp#L440-L475)). GCI folder `GC/<region>/Card A` ([MainSettings.cpp L133-134, L874-884](https://github.com/dolphin-emu/dolphin/blob/master/Source/Core/Core/Config/MainSettings.cpp#L874-L884)) | **WRONG** | Region names `USA`, `EUR`, `JAP` match. Ignored: raw memory card in slot A, custom GCI folder |
| Dolphin, Wii | `~/Emulation/saves/dolphin/Wii/title/00010000`, for every install kind (HSP:25) | Same user folder, `Wii/` below it (source as above; `WII_USER_DIR` in [CommonPaths.h L49](https://github.com/dolphin-emu/dolphin/blob/master/Source/Core/Common/CommonPaths.h#L49)) | **WRONG** | Ignored: `NANDRootPath` ([MainSettings.cpp L344](https://github.com/dolphin-emu/dolphin/blob/master/Source/Core/Core/Config/MainSettings.cpp#L344)) |
| Azahar | Flatpak `data/azahar-emu/sdmc/Nintendo 3DS`, also for an AppImage or native install (HSP:31) | `$XDG_DATA_HOME` or `~/.local/share`, then `azahar-emu/sdmc` ([file_util.cpp L970-975, L1023](https://github.com/azahar-emu/azahar/blob/master/src/common/file_util.cpp#L970-L1023)); both id folders are zeros ([archive.h L22-24](https://github.com/azahar-emu/azahar/blob/master/src/core/hle/service/fs/archive.h#L22-L24)) | **WRONG** for AppImage and native; Flatpak OK | Older server: places nothing until Azahar has made its id folders. Ignored: custom storage |
| DuckStation | Flatpak `data/duckstation/memcards` (HSP:46). Older server: `~/Emulation/saves/duckstation/saves` (Resolver:1062). Card name `<rom name>_1.mcd` (Resolver:1081; `sigil/src/save_layout.c`, `DUCK_CARD`) | Flatpak **`config/duckstation/memcards`**; other installs `~/.local/share/duckstation/memcards`, or `$XDG_CONFIG_HOME/duckstation` when that variable is set ([core.cpp L201-213 at v0.1-12640](https://github.com/stenzek/duckstation/blob/v0.1-12640/src/core/core.cpp#L201), the build [Flathub ships](https://github.com/flathub/org.duckstation.DuckStation/blob/master/org.duckstation.DuckStation.yml)). Card named after the game database title ([settings.h L761](https://github.com/stenzek/duckstation/blob/master/src/core/settings.h#L761), [system.cpp L7123-7155](https://github.com/stenzek/duckstation/blob/master/src/core/system.cpp#L7123-L7155)) | **WRONG**, every kind | Two separate mistakes, folder and file name. The save state folder has the same folder mistake (HSP:81) |
| PCSX2 | Flatpak `config/PCSX2/memcards`, also for AppImage and native (HSP:51), card `Mcd001.ps2` | `$XDG_CONFIG_HOME/PCSX2` or `~/.config/PCSX2`, then `memcards` ([Pcsx2Config.cpp L2244-2261, L2334](https://github.com/PCSX2/pcsx2/blob/master/pcsx2/Pcsx2Config.cpp#L2244-L2261)); card `Mcd001.ps2` ([MemoryCardFile.cpp L250](https://github.com/PCSX2/pcsx2/blob/master/pcsx2/SIO/Memcard/MemoryCardFile.cpp#L250)) | **WRONG** for AppImage and native; Flatpak OK | PCSX2's settings are never read on Linux (see below) |
| PPSSPP | Flatpak `config/ppsspp/PSP/SAVEDATA`, also for AppImage and native (HSP:56) | `$XDG_CONFIG_HOME/ppsspp` or `~/.config/ppsspp`, then `PSP/SAVEDATA` ([PathUtil.cpp L116-117, L308-322](https://github.com/hrydgard/ppsspp/blob/master/Core/Util/PathUtil.cpp#L308-L322)) | **WRONG** for AppImage and native; Flatpak OK | Corrects itself after the first run: the stick with the newest `ppsspp.ini` wins (`PpssppMemoryStick.kt`) |
| Flycast | Flatpak `data/flycast`, also for AppImage and native (HSP:61) | `$XDG_DATA_HOME/flycast` or `~/.local/share/flycast` ([main.cpp L73-95](https://github.com/flyinghead/flycast/blob/master/core/linux-dist/main.cpp#L73-L95)); one card per game by default ([option.cpp L235](https://github.com/flyinghead/flycast/blob/master/core/cfg/option.cpp#L235), [oslib.cpp L50-88](https://github.com/flyinghead/flycast/blob/master/core/oslib/oslib.cpp#L50-L88)) | **WRONG** for AppImage and native; Flatpak OK | `VMUPath` and `PerGameVmu` are read |
| melonDS | None. The phone folders are dropped and nothing replaces them (Registry:464; HSP:122), so a first download has no target | Beside the ROM, `<rom name>.sav`, when `SaveFilePath` is empty ([EmuInstance.cpp L451-490, L1886](https://github.com/melonDS-emu/melonDS/blob/master/src/frontend/qt_sdl/EmuInstance.cpp#L451-L490)) | **WRONG**, every kind | Upload does work: an existing `.sav` beside the ROM is found (`MelonDsSaveFolder.kt`:78). Ignored: `SaveFilePath` |
| Ryujinx | Flatpak `config/Ryujinx/bis/user/save`, else `~/.config/Ryujinx/bis/user/save` (HSP:36) | `ApplicationData/Ryujinx` ([AppDataManager.cs L52-80](https://git.ryujinx.app/projects/Ryubing/src/branch/master/src/Ryujinx.Common/Configuration/AppDataManager.cs#L52)), which .NET resolves to `$XDG_CONFIG_HOME` or `~/.config` ([Environment.GetFolderPathCore.Unix.cs L155-157](https://github.com/dotnet/runtime/blob/main/src/libraries/System.Private.CoreLib/src/System/Environment.GetFolderPathCore.Unix.cs#L155)) | Folder OK; restore **WRONG** | Every restore is refused on Linux, fresh install or not (see below). Flathub manifest not verified: its repository blocks access |
| Cemu | Units server: nothing is written until Cemu has an account. The root it looks in is Flatpak `data/Cemu`, then `~/.local/share/Cemu` (HSP:26) | `$XDG_DATA_HOME/Cemu` or `~/.local/share/Cemu` ([CemuApp.cpp L143-164](https://github.com/cemu-project/Cemu/blob/main/src/gui/wxgui/CemuApp.cpp#L143-L164)), then `mlc01` ([ActiveSettings.cpp L269-294](https://github.com/cemu-project/Cemu/blob/main/src/config/ActiveSettings.cpp#L269-L294)), `usr/save/<high>/<low>` ([SaveInfo.cpp L16](https://github.com/cemu-project/Cemu/blob/main/src/Cafe/TitleList/SaveInfo.cpp#L16)) | **RISK** | Paths and case match. Ignored: `mlc_path`, the `portable` folder |
| Eden | Units server: nothing is written until Eden has a user. Flatpak `data/eden/nand/user/save`, then `~/.local/share/eden/nand/user/save` (HSP:41) | `$XDG_DATA_HOME/eden` or `~/.local/share/eden`, then `nand` ([path_util.cpp L150-154](https://git.eden-emu.dev/eden-emu/eden/src/branch/master/src/common/fs/path_util.cpp#L150)), `user/save` ([savedata_factory.cpp L36, L137-140](https://git.eden-emu.dev/eden-emu/eden/src/branch/master/src/core/file_sys/savedata_factory.cpp#L36)) | **RISK** | Paths match. Ignored: `nand_directory`, `save_directory` ([config.cpp L278-284](https://git.eden-emu.dev/eden-emu/eden/src/branch/master/src/frontend_common/config.cpp#L278)), a `user` folder in the working directory |
| RPCS3 | Units server: nothing is written until RPCS3 has a user. Flatpak `config/rpcs3/dev_hdd0`, then `~/.config/rpcs3/dev_hdd0` (HSP:71) | `$XDG_CONFIG_HOME/rpcs3` or `~/.config/rpcs3` ([File.cpp L2704-2713](https://github.com/RPCS3/rpcs3/blob/master/Utilities/File.cpp#L2704-L2713)), `dev_hdd0` ([vfs_config.h L12-13](https://github.com/RPCS3/rpcs3/blob/master/rpcs3/Emu/vfs_config.h#L12-L13)), `home/<user>/savedata` ([System.cpp L632-633](https://github.com/RPCS3/rpcs3/blob/master/rpcs3/Emu/System.cpp#L632-L633)) | **RISK** | Paths match. Ignored: a moved `/dev_hdd0/`. Older server: always user `00000001` |
| Vita3K | Units server: nothing is written until Vita3K has a user. `~/.local/share/Vita3K/Vita3K/ux0` (HSP:66) | `$XDG_DATA_HOME` or `~/.local/share`, then `Vita3K/Vita3K` ([app_init.cpp L400-406](https://github.com/Vita3K/Vita3K/blob/master/vita3k/app/src/app_init.cpp#L400-L406)), `user/<id>/savedata/<title>` ([io.cpp L188](https://github.com/Vita3K/Vita3K/blob/master/vita3k/io/src/io.cpp#L188)) | **RISK** | Path and case match. Ignored: `pref-path`, the `portable` folder. Older server: always user `00` |
| mGBA | None: save sync is off (`linkboy`, `supported = false`, Registry:814) | Beside the ROM ([directories.c L62-65, L126](https://github.com/mgba-emu/mgba/blob/master/src/core/directories.c#L62-L65)) | Not synced | Cannot lose a save |
| Rosalie's Mupen GUI | None: the phone folder is dropped (Registry:73; HSP:122) | Not checked | Not synced | The config counts as supported, but has no folder |
| xemu, ScummVM, MAME, DOSBox | None: `hakux` needs root (Registry:709), the others are `supported = false` (Registry:796, :806, :850) | Not checked | Not synced | |
| Snes9x and every `linux_*` entry | None: no save config exists | Not checked | Not synced | ares, bsnes, Mednafen, Mesen, DeSmuME, shadPS4 and others |

## Problems shared by several emulators

### A. The install kind is ignored (Dolphin, Azahar, PCSX2, PPSSPP, Flycast, DuckStation)

**What happens.** With no folder on disk, IceBreaker takes the first candidate in the list. For an AppImage or native install that is the Flatpak tree; for Dolphin it is the EmuDeck folder. It creates that folder and writes the save there. The emulator starts with its own empty folder, so the game is blank.

**It does not heal.** The folder IceBreaker created now exists and comes first in the list, so later syncs keep using it and the player's new progress is never read. PPSSPP is the exception: after its first run IceBreaker follows the real `ppsspp.ini`, and the blank save found there can be uploaded.

**Same cause, other trigger.** Data left over from another install kind also wins. Example: the player moves from a native package to the Flatpak. The old native folder exists, the Flatpak's does not yet, so the old one is used.

**Smallest fix.** Pass the detected `LinuxInstall.kind` to `HostSavePaths` and put that kind's folder first. Use an EmuDeck folder only when it already exists. `EdenInstall.rootFor` already chooses by kind and is the pattern to copy. `HostSavePathsTest.emuDeckThenFlatpakThenNativeWhenNothingExists` asserts today's order and has to change. An install that already wrote to a wrong folder needs a one-time move.

### B. IceBreaker's own Flatpak cannot see a folder that did not exist when it started (all emulators)

**What happens.** The manifests grant the emulator folders without `:create` (`desktopApp/flatpak/*.yml`). Flatpak only creates a missing folder for `:create` ([flatpak-run.xml L504](https://github.com/flatpak/flatpak/blob/main/doc/flatpak-run.xml#L504)), and otherwise leaves it out of the sandbox ([flatpak-exports.c L953-960](https://github.com/flatpak/flatpak/blob/main/common/flatpak-exports.c#L953-L960)). So on a fresh install even a correct path would be written inside the sandbox only. The folder the emulator then creates stays invisible until IceBreaker restarts. The lost write was confirmed by hand in the lab; 1.0.2 now refuses such a write and tells the player.

**Smallest fix.** When the chosen root is missing, create it on the host through `HostShell` (as `HostFolderAccess.grant` does) and ask for a restart of IceBreaker before restoring. Do not add `:create` everywhere: it would make empty native folders that then count as existing, and an empty `~/.dolphin-emu` would change which folder a native Dolphin uses.

### C. EmuDeck folders are dropped on a units server (DuckStation, PCSX2, Cemu, Azahar, Eden, RPCS3, Vita3K)

**What happens.** EmuDeck configures these emulators to keep saves elsewhere. Examples: PCSX2 uses `~/Emulation/saves/pcsx2/saves` ([emuDeckPCSX2QT.sh L91](https://github.com/dragoonDorise/EmuDeck/blob/main/functions/EmuScripts/emuDeckPCSX2QT.sh#L91)), DuckStation its `saves` folder ([emuDeckDuckStation.sh L76-82](https://github.com/dragoonDorise/EmuDeck/blob/main/functions/EmuScripts/emuDeckDuckStation.sh#L76-L82)), RPCS3 and Vita3K the EmuDeck storage folder. Those paths have no `memcards`, `mlc01`, `sdmc`, `nand`, `dev_hdd0` or `ux0` in their name, so Save roots discards them and uses the emulator's default folder, which the emulator does not read.

**Smallest fix.** Resolve the EmuDeck link to its real path before looking for the anchor folder; that covers Cemu, Azahar, Eden, RPCS3 and Vita3K (Eden also needs an EmuDeck entry in HSP:41). PCSX2 and DuckStation need their settings read (below).

## Per emulator

### Dolphin (WRONG)

- **Player:** on a machine without EmuDeck, the GameCube or Wii save goes to `~/Emulation/saves/dolphin`, which Dolphin never reads. The game starts blank, with any install kind, and stays unsynced (problem A).
- **Fix:** fix A.
- **Also a risk:** IceBreaker passes no Dolphin settings to Sigil (`optionsFor`, Sigil handler:706, handles PCSX2 only). A player who uses a raw memory card in slot A, a custom GCI folder or a moved Wii NAND starts blank. Read `SlotA`, `GCIFolderAPath` and `NANDRootPath` from `Dolphin.ini`; that needs `xdg-config/dolphin-emu` in the manifests. When both native folders exist, Dolphin takes `~/.dolphin-emu` but IceBreaker lists `~/.local/share/dolphin-emu` first; swap them.

### DuckStation (WRONG)

- **Player, Flatpak:** the card goes to `data/duckstation/memcards`; DuckStation reads `config/duckstation/memcards`. The real folder is not in the list at all, so cards and save states are never found or restored, even after DuckStation has run. IceBreaker's own emulator list already has the right tree for screenshots (`linux-emulators.json`, `config/duckstation/screenshots`).
- **Player, every kind:** for a game in DuckStation's database the card is named after the database title, not the ROM file. Unless the two happen to be equal, the restored card is ignored and the game starts blank. On an older server, uploads find the card by the serial inside it (`DuckStationCardFinder.kt`); on a units server they do not. `sigil/docs/platforms/psx.md` lists this as an open item.
- **Fix:** change `data/duckstation` to `config/duckstation` in HSP:46 and HSP:81, plus fix A. For the name, restore into the card `DuckStationCardFinder` finds. When there is none yet, the title is needed from DuckStation's game database; until then, tell the player instead of placing a card that will not be read.
- **Also a risk:** `[MemoryCards] Card1Type` and `Directory` in `settings.ini` are ignored.

### PCSX2 (WRONG for AppImage and native)

- **Player:** the card goes to the Flatpak tree and the game starts blank.
- **Fix:** fix A.
- **Also a risk:** `Pcsx2DataFolder.INI_NAME` is `PCSX2-Android.ini` (line 24), but desktop PCSX2 writes `inis/PCSX2.ini` ([QtHost.cpp L1368](https://github.com/PCSX2/pcsx2/blob/master/pcsx2-qt/QtHost.cpp#L1368)). A different cards folder or slot 1 card is therefore ignored and `Mcd001.ps2` is used. Fix: accept `PCSX2.ini` too.
- **Older server:** a fresh PCSX2 has a file card, and IceBreaker only restores into folder cards there, so nothing is placed and the game starts blank.

### Azahar, PPSSPP, Flycast (WRONG for AppImage and native)

- **Player:** the save goes to the Flatpak tree of an emulator that is not installed, and the game starts blank.
- **Fix:** fix A.
- **Also a risk:** Azahar's custom storage folder (`sdmc_directory`, [config.cpp L514-519](https://github.com/azahar-emu/azahar/blob/master/src/citra_qt/configuration/config.cpp#L514-L519)) is ignored.

### melonDS (WRONG)

- **Player:** on a new device there is no `.sav` beside the ROM, so IceBreaker has nowhere to put the server's save and reports "no save found". The game starts blank, melonDS writes a new `.sav`, and IceBreaker finds that one and can upload it.
- **Fix:** on desktop, treat `melonds` as `savesBesideRom = true`, as the `seedlessds` config does. Reading `SaveFilePath` can follow.

### Ryujinx (WRONG: restores are always refused)

- **Player:** on a units server the restore fails every time. `ryujinx` is in `CLOSED_EMULATOR_LAYOUTS` (Sigil handler:289), so a restore needs proof that the emulator is closed (:853). `emulatorIsClosed` (:1020) asks Android's root shell, which is never available on desktop, so the answer is always "not closed". The game starts without the server's save, and the new save can still be uploaded. On an older server the Switch handler does not recognise Ryujinx's folder layout and places nothing either.
- **Fix:** give desktop its own `emulatorIsClosed` that checks the host's running processes.

### Cemu, Eden, RPCS3, Vita3K (RISK)

- **Player:** on a units server IceBreaker does not guess. `lacksEmulatorUser` (Sigil handler:549) sees that the emulator has no user and writes nothing. The first session starts blank, and the save is restored on a later launch. The risk is that first session: its blank save can be uploaded before the server's save was ever restored. Not traced to the end; whether the server's version check stops it needs a live test. Problem B can also keep the new user invisible until IceBreaker restarts.
- **Fix:** do not upload from a session that started without a pending restore. Better, ask the player to open the emulator once before the first game.
- **Also a risk:** moved data folders are ignored: Cemu `mlc_path`, Eden `nand_directory` and `save_directory`, RPCS3 `/dev_hdd0/`, Vita3K `pref-path`. EmuDeck sets one for each of them (problem C).
- **Older server:** saves always go to RPCS3 user `00000001` and Vita3K user `00`, so a player using another user starts blank.

## Portable mode

Dolphin, DuckStation, PCSX2, Cemu, Eden, Azahar, RPCS3, Ryujinx, Vita3K and melonDS can all keep their data beside the program instead (`portable.txt`, or a `portable` or `user` folder). IceBreaker looks for none of these, so such a setup starts blank unless the player sets the save path by hand.

## Not verified

- Problem B, and whether a blank first session is really uploaded for each emulator: needs a live test.
- Ryujinx's Flathub manifest: GitHub answers "Repository access blocked".
- Distribution packages that patch their default folders: not checked.
- Save locations of the emulators marked "Not synced", other than mGBA.
