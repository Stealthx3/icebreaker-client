# IceBreaker 1.0.2 (draft, not released)

> Draft for the owner. Everything below was tested in the lab on 2026-12-16 unless it is marked otherwise. Those marks, and this note, go before release.

## Please update: 1.0.1 could lose track of RetroArch saves

In 1.0.1, IceBreaker could put your save from RomM into a folder RetroArch does not read. The game then started as if you had never played it.

**Who is affected.** Anyone who syncs saves with RomM and plays a game in RetroArch on a core that has not been used on that computer before. It is not limited to new RetroArch installs. Starting RetroArch once beforehand does not prevent it.

**What could happen.**

- The game starts without your progress, with no warning.
- The new, nearly empty save can be uploaded as the newest one. Your other devices can then take it over as soon as IceBreaker starts there.
- From reading its code, the Argosy app on Android can take that save too, even in the background. **[read, not tested on a phone]**
- In another form of the same problem, IceBreaker says "Save already in sync" while your real progress stays only on that computer.
- RomM and IceBreaker each keep about ten versions of a save, so an older good save can be removed after about ten more sessions.

## Update every computer

A computer still on 1.0.1 can keep uploading such a save. After updating one computer, IceBreaker 1.0.2 there does not take a newer save from an older IceBreaker by itself: it keeps yours and asks when you start the game. The Android app cannot do this, so update all your computers before you play on your phone again.

## Getting a save back

Do this before playing the game many more times.

1. In IceBreaker, open the game, then **Details > Options > Manage Cached Saves**.
2. Pick the version from before the problem by its date and choose **Restore**.
3. Start the game and check your progress. The next upload makes it the newest save on RomM.

If your progress is only on one computer, IceBreaker 1.0.2 does not replace it by itself. When you start the game, it asks which save to use.

## What changed

- **The right folder for every core.** IceBreaker uses the name each installed RetroArch core reports. For 65 of the 107 cores we could check, 1.0.1 used a different name.
- **The save folder always follows the core the game starts on.** 1.0.1 could place saves for another core on PC Engine, PC Engine CD and MAME. Where that left two different saves, IceBreaker asks which to use. It could also place them for the core RetroArch used last, and it found no save at all after playing on a core that is unusual for the system. Played in the lab with Gambatte, mGBA and bsnes 2014 Accuracy; a test covers every system.
- **Short sessions count when the save changed.** 1.0.1 ignored a session under 30 seconds unless it noticed the save being written.
- **An empty file left by a crashed emulator is no longer taken for a save.**
- **Saves and save states in the old folders are copied** to the folder RetroArch reads, once, at the first start. Nothing is moved, replaced or deleted. Where the two differ, both are kept and IceBreaker asks.
- **IceBreaker asks before replacing a save that was never uploaded**, also when you played in the emulator directly.
- **If a game did not use the save IceBreaker put in place, nothing is uploaded until you choose** which save to continue from, and you are told. This covers emulators other than RetroArch too.
- **The question shows both saves**: which computer or device each comes from, when it was saved and how big it is. Once you answered, IceBreaker does not ask about the same two saves again.
- **You can still choose a save RomM has since removed**, as long as this computer kept a copy. That also works if the connection drops while the question is open. If there is no copy and it cannot be fetched, the game does not start and nothing is changed. The question returns next time.
- **Every kept version has a file of its own.** Two versions made within the same second shared one file before, so a backup could be replaced by the save that came after it. Deleting or clearing out one of them no longer removes the file the other still uses. If this already happened to a version that is a single file, IceBreaker no longer restores it in the other's name, and the save on your computer stays. For saves made of several files, IceBreaker cannot tell beforehand.
- **A save is not removed before its replacement is in place.** If restoring a version or downloading a save fails halfway, your save comes back. Switching to an empty save slot backs up the save first.
- **If RomM has a save for a game you just downloaded, and another one is already on this computer**, IceBreaker keeps yours and asks at the first start.
- **An upload counts only once the file is really on the server.**
- **Removing old versions spares** the last save of each of your other devices, and saves kept after a problem. **[unit tests only for other devices' saves]**
- **If an emulator's save folder does not exist yet, IceBreaker says so** instead of writing the save where it would be lost. Start the emulator once, then restart IceBreaker.

## Known limits

- A computer still on 1.0.1 that you renamed in RomM cannot be told apart from another device by its name. Its saves are taken as usual. **[read, not tested]**
- A save whose device was deleted from RomM counts as unknown: IceBreaker asks. A save that names no device, such as one from RomM's browser player, is taken as usual.
- Save states still go by the system's usual core. If you chose another core, or one that is unusual for the system, states may not sync. Your saves are not affected. A later version corrects this. **[read, not tested]**
- GameCube: 1.0.1 could leave two files for the same save in Dolphin's card folder. 1.0.2 does not delete either of them. Which one Dolphin loads has not been tested. **[read, not tested]**
- If RomM cannot be reached when you start a game, IceBreaker does not ask: the game starts on the save on this computer, and the question comes the next time RomM is reachable.
- If RetroArch is set to keep a core's saves in a folder of its own, IceBreaker asks after each session which save to continue from.
- With save sync turned off, switching a game to another emulator works as in 1.0.1: IceBreaker does not ask, and backs up a save before it replaces it.
- Tested with RomM 5.1 and 5.5.2. RomM 5.5 keeps saves in channels with snapshots; 1.0.2 still uses the older save routes there, which RomM 5.5.2 accepts.
- After playing on from a save state made on another device, your state is stored on RomM as a new entry. The other device's state stays as it is.
- The first start after this update waits with syncing until the old save folders have been checked, normally a few seconds and at most about two minutes.
- Some other emulators may still get a save in the wrong folder the first time you use them. 1.0.2 should notice and upload nothing; correcting those folders comes in a later version. **[tested with a stand-in for Dolphin, not a real game; the others are read from code: Azahar, Cemu, DuckStation, Eden, Flycast, melonDS, PCSX2, PPSSPP, RPCS3, Ryujinx, Vita3K]**
