# IceBreaker 1.0.3

<!-- DRAFT: the "Tested with" line is filled in after the lab run. Nothing here is released yet. -->

**Please update.** In a few situations, 1.0.2 could replace or stop tracking a good save.

## What could happen, and to whom

- **You started another game while one was still running.** IceBreaker synced the first game's save before its emulator had finished writing it. If the emulator was installed as a Flatpak, it could also keep running unseen, and what you played after that was not synced.
- **You pressed Sync on a game page while IceBreaker still had a question open about two saves.** It could upload the older one and stop asking.
- **You updated from 1.0.1 and had saves still waiting to upload.** An old one could be uploaded over the save you had just chosen to keep, or a good copy could be removed because a damaged one looked the same.
- **You play GameCube games with Dolphin's GCI folder.** If a game had two files for the same save, putting a save in place could delete one of them for good.

## What changed

- **Starting another game now closes the first one properly.** IceBreaker asks the emulator to close, waits until it has, syncs its save, and only then starts the next game. If the emulator does not close, the new game does not start and IceBreaker tells you.
- **Sync leads you to the open question** instead of choosing for you.
- **After you keep the save on this computer, older ones no longer upload over it.** They stay on this computer.
- **A copy only counts as a duplicate if it can still be restored.**
- **GameCube files are copied before any is removed.** If the copy fails, nothing changes and IceBreaker tells you.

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
