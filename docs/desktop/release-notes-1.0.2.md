# IceBreaker 1.0.2

**Please update every computer that runs IceBreaker.** Version 1.0.1 could lose track of RetroArch saves.

## First: update every computer

Update all your computers before you play on your phone again. A computer still on 1.0.1 can keep uploading a nearly empty save. IceBreaker 1.0.2 does not take such a save by itself: it keeps yours and asks. The Argosy app on Android cannot do that.

## If a game lost your progress

Do this before you play the game many more times. RomM and IceBreaker each keep about ten versions of a save, so an old good one can disappear.

1. In IceBreaker, open the game's details, then choose **Options > Manage Cached Saves**.
2. Pick the version from before the problem by its date and choose **Restore**.
3. Start the game and check your progress. The next upload makes it the newest save on RomM.

If the progress looks wrong, try the version just before or after it. If Restore reports an error, the save on your computer has not changed: pick another version.

If your progress is only on one computer, start the game there with 1.0.2. It asks which save to use.

## What went wrong in 1.0.1

IceBreaker could put your save from RomM into a folder RetroArch does not read. The game then started as if you had never played it, and that nearly empty save could be uploaded as the newest one.

- **Who can be affected:** anyone who syncs saves with RomM and plays a game in RetroArch on a core that had not been used on that computer before. PC Engine, PC Engine CD and MAME can be affected on any core.
- **Your phone:** from its code, the Argosy app can take such a save too, even in the background. We haven't tested this on a phone.

## What changed

- **Saves go to the folder RetroArch really reads.** Saves and save states left in the old folders are copied there once, at the first start. The old files stay where they are.
- **IceBreaker asks before it replaces progress that was never uploaded.** The question shows RomM's newest save, where each save comes from, when it was saved and how big it is. The other save is kept too. If you keep the save on this computer, it never replaces a newer save you weren't shown; IceBreaker asks again instead. If RomM can't be reached, it's uploaded once RomM is back.
- **If a game did not use the save IceBreaker put in place, nothing is uploaded until you choose.**
- **If restoring a version or downloading a save fails, your earlier save is put back.** A backup is made first.
- **Older versions are safer.** Two versions made in the same second could overwrite each other. If that already happened to a save that is a single file, IceBreaker now refuses to restore the wrong one.
- **Short sessions count** when the save changed, and an empty file left by a crash is no longer taken for a save.
- **If an emulator's save folder does not exist yet, IceBreaker tells you.** Start the emulator once, then restart IceBreaker.

## Good to know

- The first start after this update checks the old save folders before it syncs. That normally takes a few seconds, and about two minutes at most.
- If RomM cannot be reached when you start a game, it starts with the save on this computer. Any question comes the next time RomM is reachable.
- If you chose an unusual RetroArch core for a system, save states may not sync. Your saves are not affected.
- If RetroArch keeps a core's saves in a folder of its own, IceBreaker asks after each session which save to continue from.
- Some other emulators may still get a save in the wrong folder the first time you use them, such as Azahar, Cemu, DuckStation, Eden, Flycast, melonDS, PCSX2, PPSSPP, RPCS3, Ryujinx and Vita3K. IceBreaker should notice and upload nothing. We know these from their code and haven't tested each one.
- We tested with RomM 5.1 and 5.5.2, and with Game Boy, Game Boy Advance and Super Nintendo games in RetroArch. For GameCube and PSP we used real save files, but not the real Dolphin and PPSSPP. We haven't tried PS2 saves in the app.
- The version for ARM computers (aarch64) was built, but we haven't run it.

[Everything that changed, in detail](https://github.com/Stealthx3/icebreaker-client/blob/icebreaker-v1.0.2/docs/desktop/release-notes-1.0.2-details.md)
