# IceBreaker 1.0.2 (draft, not released)

> Draft for the owner. Items marked **[to confirm]** are not proven yet and must be checked or removed before release.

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

A computer still on 1.0.1 can keep uploading such a save. After updating one computer, IceBreaker 1.0.2 there does not take a newer save from an older IceBreaker by itself: it keeps yours and asks when you start the game. The Android app cannot do this, so update all your computers before you play on your phone again. **[to confirm]**

## Getting a save back

Do this before playing the game many more times.

1. In IceBreaker, open the game, then **Details > Options > Manage Cached Saves**.
2. Pick the version from before the problem by its date and choose **Restore**.
3. Start the game and check your progress. The next upload makes it the newest save on RomM.

If your progress is only on one computer, IceBreaker 1.0.2 does not replace it by itself. When you start the game, it asks which save to use. **[to confirm]**

## What changed

- **The right folder for every core.** IceBreaker uses the name each installed RetroArch core reports. For 65 of the 107 cores we could check, 1.0.1 used a different name. **[to confirm in the app]**
- **Saves and save states in the old folders are copied** to the folder RetroArch reads, once, at the first start. Nothing is moved, replaced or deleted. Where the two differ, both are kept and IceBreaker asks. **[to confirm]**
- **IceBreaker asks before replacing a save that was never uploaded**, also when you played in the emulator directly. **[to confirm]**
- **If a game did not use the save IceBreaker put in place, nothing is uploaded** and you are told. This covers emulators other than RetroArch too. **[to confirm]**
- **An upload counts only once the file is really on the server.** **[to confirm]**
- **Removing old versions spares** the last save of each of your other devices, and saves kept after a problem. **[to confirm]**
- **If an emulator's save folder does not exist yet, IceBreaker says so** instead of writing the save where it would be lost. Start the emulator once, then restart IceBreaker. **[to confirm]**

## Known limits

- Some other emulators may still get a save in the wrong folder the first time you use them. 1.0.2 should notice and upload nothing; correcting those folders comes in a later version. **[to confirm: list the emulators proven and the ones only read from code]**
