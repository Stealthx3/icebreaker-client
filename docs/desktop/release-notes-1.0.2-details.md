# IceBreaker 1.0.2 in detail

The full list behind the short [release notes](release-notes-1.0.2.md). History and reasoning are in `DEVLOG.md` (2026-12-16).

## What changed

- **The right folder for every core.** IceBreaker uses the name each installed RetroArch core reports. For 65 of the 107 cores we could check, 1.0.1 used a different name.
- **The save folder always follows the core the game starts on.** 1.0.1 could place saves for another core on PC Engine, PC Engine CD and MAME. Where that left two different saves, IceBreaker asks which to use. It could also place them for the core RetroArch used last, and it found no save at all after playing on a core that is unusual for the system. Played in the lab with Gambatte, mGBA and bsnes 2014 Accuracy; a test covers every system.
- **Short sessions count when the save changed.** 1.0.1 ignored a session under 30 seconds unless it noticed the save being written.
- **An empty file left by a crashed emulator is no longer taken for a save.**
- **Saves and save states in the old folders are copied** to the folder RetroArch reads, once, at the first start. Nothing is moved, replaced or deleted. Where the two differ, both are kept and IceBreaker asks.
- **IceBreaker asks before replacing a save that was never uploaded**, also when you played in the emulator directly.
- **If a game did not use the save IceBreaker put in place, nothing is uploaded until you choose** which save to continue from, and you are told. This covers emulators other than RetroArch too.
- **The question shows both saves**: which computer or device each comes from, when it was saved and how big it is. Once you answered, IceBreaker does not ask about the same two saves again.
- **The question about unsent changes shows RomM's newest save**, also when another device uploaded it after this computer last synced. The question about two copies on this computer keeps offering the version RomM already had. Whichever question it is, if you keep the save on this computer, IceBreaker checks RomM again just before uploading it. If a newer save has arrived meanwhile, it asks again with that one; nothing is uploaded over a save you weren't shown. "Keep mine" in the list of saves to check does the same: if a newer save is on RomM, the entry shows that one and nothing is uploaded.
- **If RomM can't be reached after you keep the save on this computer**, that save is uploaded once RomM is back, in place of any older upload still waiting. It replaces RomM's newest save only if that is the one you passed over; otherwise IceBreaker asks. When the upload goes through at once, older uploads still waiting are dropped, so none of them can replace it later.
- **Hardcore saves from the Argosy app** are kept under the checksum of the file IceBreaker writes, without the marker at the end. Restoring such a save no longer asks between two identical saves, and works without RomM. This applies only to downloaded saves that carry the marker, on Android too; every other download is kept under RomM's checksum as before.
- **You can still choose a save RomM has since removed**, as long as this computer kept a copy. That also works if the connection drops while the question is open. If there is no copy and it cannot be fetched, the game does not start and nothing is changed. The question returns next time.
- **Every kept version has a file of its own.** Two versions made within the same second shared one file before, so a backup could be replaced by the save that came after it. Deleting or clearing out one of them no longer removes the file the other still uses. If this already happened to a version that is a single file, IceBreaker no longer restores it in the other's name, and the save on your computer stays. For saves made of several files, IceBreaker cannot tell beforehand.
- **If restoring a version or downloading a save fails, your earlier save is put back.** A backup is made first. Switching to an empty save slot also backs up the save first.
- **If RomM has a save for a game you just downloaded, and another one is already on this computer**, IceBreaker keeps yours and asks at the first start.
- **An upload counts only once the file is really on the server.**
- **Removing old versions spares** the last save of each of your other devices, and saves kept after a problem.
- **If an emulator's save folder does not exist yet, IceBreaker says so** instead of writing the save where it would be lost. Start the emulator once, then restart IceBreaker.

## Known limits

- A computer still on 1.0.1 that you renamed in RomM cannot be told apart from another device by its name. Its saves are taken as usual.
- A save whose device was deleted from RomM counts as unknown: IceBreaker asks. A save that names no device, such as one from RomM's browser player, is taken as usual.
- Save states still go by the system's usual core. If you chose another core, or one that is unusual for the system, states may not sync. Your saves are not affected. A later version corrects this.
- GameCube: 1.0.1 could leave two files for the same save in Dolphin's card folder. 1.0.2 does not delete either of them. Which one Dolphin loads has not been tested. IceBreaker's handling of GameCube and PSP saves was tested with real save files, but with stand-ins for Dolphin and PPSSPP, and not for PS2.
- If RomM cannot be reached when you start a game, IceBreaker does not ask: the game starts on the save on this computer, and the question comes the next time RomM is reachable.
- A save another device uploads during the few seconds of your upload can still end up older than yours. It stays in RomM's history.
- If a newer save reaches RomM in the moment between your answer and the upload, the game does not start and no message says why. The question returns, with that save, the next time you start the game.
- When you choose "Keep mine" in a save dialog or the list of saves to check and RomM has a newer save, nothing is uploaded and the dialog closes without saying why. The list then shows the newer save.
- If RomM does not answer the check behind "Keep mine" in the list of saves to check, the upload goes ahead as in 1.0.1.
- A hardcore save from the Argosy app that version 1.0.1 downloaded keeps its old checksum. Restoring that one version may still ask between two identical saves; both are the same.
- If RetroArch is set to keep a core's saves in a folder of its own, IceBreaker asks after each session which save to continue from.
- With save sync turned off, switching a game to another emulator works as in 1.0.1: IceBreaker does not ask, and backs up a save before it replaces it.
- Tested with RomM 5.1 and 5.5.2. RomM 5.5 keeps saves in channels with snapshots; 1.0.2 still uses the older save routes there, which RomM 5.5.2 accepts.
- After playing on from a save state made on another device, your state is stored on RomM as a new entry. The other device's state stays as it is.
- The first start after this update waits with syncing until the old save folders have been checked, normally a few seconds and at most about two minutes.
- Some other emulators may still get a save in the wrong folder the first time you use them. 1.0.2 should notice and upload nothing; correcting those folders comes in a later version. The ones we know of from their code: Azahar, Cemu, DuckStation, Eden, Flycast, melonDS, PCSX2, PPSSPP, RPCS3, Ryujinx and Vita3K.
