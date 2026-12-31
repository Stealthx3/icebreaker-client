# IceBreaker 1.0.3

<!-- DRAFT: the "Tested with" line is filled in after the lab run. Nothing here is released yet. -->

**Please update.** In a few situations, 1.0.2 could replace or stop tracking a good save.

## What could happen, and to whom

- **You started another game while one was still running.** IceBreaker synced the first game's save before its emulator had finished writing it. If the emulator was a Flatpak, or started through a script, it could also keep running unseen, and what you played after that was not synced. Quitting IceBreaker in Game Mode while a game ran had the same effect.
- **You pressed Sync on a game page while IceBreaker still had a question open about two saves.** It could upload the older one and stop asking.
- **You updated from 1.0.1 and had saves still waiting to upload.** An old one could be uploaded over the save you had just chosen to keep, or a good copy could be removed because a damaged one looked the same.
- **You play GameCube games with Dolphin's GCI folder.** If a game had two files for the same save, putting a save in place or restoring one could delete a file for good.

## What changed

- **Starting another game now closes the first one properly.** IceBreaker asks the emulator to close, waits until it has, syncs its save, and only then starts the next game. If it does not close, for example because it asks you something first, the new game does not start and IceBreaker asks you to close the first one.
- **Sync no longer chooses for you.** If there are two saves to choose between, it offers to start the game, where you choose, or asks you right there.
- **After you keep the save on this computer, older ones still waiting to upload no longer replace it.** They stay on this computer as locked versions, which are not cleaned up.
- **A good copy is only removed as a duplicate if the other one is checked and can be restored.**
- **GameCube files are copied before any is removed or replaced by a different set.** If the copy fails, your files stay as they are and IceBreaker tells you. If IceBreaker is interrupted while putting a GameCube save in place, it finishes the job the next time it starts, so start IceBreaker before you open Dolphin yourself.

## If a save looks wrong

Do this before you play the game many more times: RomM and IceBreaker each keep only about ten versions of a save.

1. Close the game. In IceBreaker, open the game's details, then choose **Options > Manage Cached Saves**.
2. Pick the version from before the problem by its date and choose **Restore**. Copies made just before IceBreaker replaced something are called **Rollback**.
3. Start the game and check your progress. If it looks wrong, try the version before or after it.
4. If the version you need is not there, look at the game's saves on your RomM server.

A GameCube file that 1.0.2 or earlier already deleted cannot be brought back by this update, unless one of those places still has a copy.

## Good to know

- Tested with: _to be filled in after the lab run (RomM 5.1.0 and 5.5.2)_.
- If a GameCube game has two files for the same save, we do not know yet which one Dolphin uses. IceBreaker now keeps a copy of both.
