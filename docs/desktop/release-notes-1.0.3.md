# IceBreaker 1.0.3

<!-- DRAFT: the "Tested with" line is filled in after the lab run. Nothing here is released yet. -->

**Please update.** In a few situations, 1.0.2 could replace or stop tracking a good save.

## What could happen, and to whom

- **You started another game while one was still running.** IceBreaker synced the first game's save before its emulator had finished writing it. If the emulator was a Flatpak, or started through a script, it could also keep running unseen, and what you played after that was not synced. Quitting IceBreaker in Game Mode while a game ran had the same effect.
- **You pressed Sync on a game page while IceBreaker still had a question open about two saves.** It could upload the older one and stop asking.
- **You updated from 1.0.1 and had saves still waiting to upload.** An old one could be uploaded over the save you had just chosen to keep, or a good copy could be removed because a damaged one looked the same.
- **You play GameCube games with Dolphin's GCI folder.** If a game had two different files for the same save, putting a save in place or restoring one could delete a file for good. IceBreaker could also create the second file itself. Switching to another RomM account could also lose such files: a save that had not been backed up could be replaced by the other account's.
- **Many programs were running.** IceBreaker could crash at every start. This had nothing to do with your saves.

## What changed

- **Starting another game now closes the first one properly.** IceBreaker asks the emulator to close, waits until it has, syncs its save, and only then starts the next game. If it does not close, for example because it asks you something first, the new game does not start and IceBreaker asks you to close the first one.
- **Sync no longer chooses for you.** If there are two saves to choose between, it offers to start the game, where you choose, or asks you right there.
- **After you keep the save on this computer, older ones still waiting to upload no longer replace it.** They stay on this computer as locked versions, which are not cleaned up.
- **If you choose the save from RomM, an older upload still waiting no longer undoes that choice.** What was waiting stays on this computer, usually as a locked version. The same goes for keeping the save on this computer, wherever IceBreaker asks.
- **If you choose the save from RomM, but this computer has sent a newer one since, IceBreaker asks again** and shows you the newer date.
- **Restoring an older version, or switching to another slot, sticks.** An upload that was still waiting is no longer sent over it later.
- **What you just played is sent last.** If an older save is still uploading when you quit a game, the new one waits its turn.
- **IceBreaker no longer replaces a save in the background once you have started the game or chosen to keep yours.**
- **Starting a game keeps it on the slot you chose.** If you play on a second slot, IceBreaker now syncs that slot when the game starts. Before, it always synced the default one, and could switch you back to it. A new slot that is still empty now stays chosen too, also when RomM gets a newer save for another one.
- **Each slot uploads its own save.** Before, if you changed slots while an upload was waiting, the save of the one slot could end up in the other on RomM.
- **Switching to another RomM account stops the uploads of the first one,** so they can't end up in the wrong account. If a save is still being transferred after ten seconds, IceBreaker does not switch and tells you; try again a little later.
- **If an earlier save of the game is still uploading when you choose, IceBreaker waits up to ten seconds for it.** If that is not enough, nothing is changed and it tells you. When you start a game you can try again, or play right away with the save on this computer; sync then waits for that game and can ask you again.
- **A good copy is only removed as a duplicate if the other one is checked and can be restored.**
- **IceBreaker leaves a GameCube card alone if two different files on it hold the same save.** It can't tell which one your game uses. It shows you both files with their dates and folder, and sync is off for that game until you have moved one of them away. If you restore a version meanwhile, IceBreaker puts it in a folder of its own next to the card instead of replacing anything.
- **IceBreaker starts when many programs are running.**
- **You can tell IceBreaker that a game is closed.** If a program that belongs to the game is still open, or IceBreaker can't tell, it asks. The save is synced once the game counts as closed.

## If a save looks wrong

Do this before you play the game many more times: RomM and IceBreaker each keep only about ten versions of a save.

1. Close the game. In IceBreaker, open the game's details, then choose **Options > Manage Cached Saves**.
2. Pick the version from before the problem by its date and choose **Restore**. Copies made just before IceBreaker replaced something are called **Rollback**.
3. Start the game and check your progress. If it looks wrong, try the version before or after it.
4. If the version you need is not there, look at the game's saves on your RomM server.

A GameCube file that 1.0.2 or earlier already deleted cannot be brought back by this update, unless one of those places still has a copy.

## Good to know

- Tested with: _to be filled in after the lab run (RomM 5.1.0 and 5.5.2)_.
- If IceBreaker is stopped while it puts a GameCube save with several files in place, some files can be new and some old. IceBreaker then asks which save to use before it syncs that game again. The complete earlier card is under **Manage Cached Saves** as a **Rollback** version. If you switch accounts first, the half-placed card is only kept as a **Rollback** version and is never uploaded.
- Restoring a GameCube version replaces all of that game's files on the card, also if the version holds only one. The card as it was before is kept as a **Rollback** version.
- If a GameCube card holds identical copies of a save, IceBreaker may ask once which save to use after this update. Both answers are safe.

## Known problems

- If you switch to the default slot while it is still empty, a newer save from another slot on RomM can still switch the game to that slot. No save is lost; choose the slot you want again.
- If you play two slots of the same game offline, the second one is uploaded first. The other follows at a later sync.
- If IceBreaker or the connection stops during an upload, RomM may still store that older save as its newest. Your other saves stay on RomM as older versions.
- Only choose "The Game Is Closed" when the game really is closed. If it still runs, a half-written save can be uploaded.
- If you move one of two different GameCube files away, IceBreaker may still ask about that game once, saying a save could not be restored. Both answers work.
- If you quit IceBreaker while a game is still running, the next start may sync that game's save before you have finished playing.
- After a power cut while a save is being put in place, a file can be missing or old. Restore the version you want under **Manage Cached Saves**.
- A platform switched on while the library syncs may only sync the next time.
