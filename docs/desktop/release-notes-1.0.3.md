# IceBreaker 1.0.3

**Please update.** In a few situations, 1.0.2 could replace or stop tracking a good save.

**Did you install IceBreaker from a downloaded file, or do you use an ARM device?** Then you get no notice and no automatic update. Download the 1.0.3 file for your computer from this release page and install it over your version, as described under "Install". Your settings and saves stay.

## What could happen, and to whom

- **You started another game while one was still running.** IceBreaker synced the first game's save before its emulator had finished writing it. If the emulator was a Flatpak, or started through a script, it could also keep running unseen, and what you played after that was not synced. Quitting IceBreaker in Game Mode while a game ran had the same effect.
- **You pressed Sync on a game page while IceBreaker still had a question open about two saves.** It could upload the older one and stop asking.
- **You updated from 1.0.1 and had saves still waiting to upload.** An old one could be uploaded over the save you had just chosen to keep, or a good copy could be removed because a damaged one looked the same.
- **You played on a second save slot.** When you quit, IceBreaker stored that save in the default slot instead, on this computer and on RomM, and put the game back on the default slot. Every version with save sync had this fault, from 0.3.0 to 1.0.2. See "If you used a second slot" below.
- **You used "Delete Download" or "Reset Save Cache".** IceBreaker also deleted saves on this computer that RomM had once stored but has cleaned up since. Those were then gone for good. The same could happen when you removed an account or signed out of one, or reset the library or the app.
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
- **What you play on a slot stays in that slot.** IceBreaker notes the slot when the game starts. The save goes there when you quit, also if IceBreaker stops before the game ends. If it can't tell the slot, it stores nothing until it can, and your save stays where the game wrote it.
- **While a game runs, its save slots stay as they are.** You can't switch, restore, create, copy, rename or delete a slot of that game until you have closed it and its save is stored. IceBreaker tells you so.
- **"Delete Download" keeps what RomM doesn't have.** IceBreaker now asks RomM at that moment which saves it still holds, and only deletes those with the same content. Everything else stays, also if RomM can't be reached, and IceBreaker tells you how many. The save in play and locked and archived versions always stay, and the game stays on its slot. The kept saves are there again when you download the game again. A save that was still waiting to upload is put back in place and sent then; an older one from RomM no longer takes its place. If the save lies in the folder of the game itself and IceBreaker has no copy yet, it is kept first. You find it as a **Rollback** version under **Manage Cached Saves**; the next download puts your other save in play, so choose **Restore** if you want this one. If the folder holds other saves without a copy, for example from melonDS, nothing is deleted. IceBreaker names the files, so that you can move them out of the folder and try again. Put the file back beside the game after the next download. While the game runs, or until its save is stored, nothing is deleted either. "Reset Save Cache" and clearing the save states follow the same rule.
- **Larger deletions ask first.** If you remove a RomM account or sign out of it, or reset the library or the app, IceBreaker checks which saves are only on this computer. If there are any, it tells you how many and for which games, and only deletes them after you say yes again. They are then gone for good: 1.0.3 can't keep saves through such a reset and attach them to their games again. That is planned for 1.0.4.
- **A save inside a game's own folder is looked after.** Some games are a whole folder, and an emulator can keep the save in it. "Remove Local Files" on a platform's page now keeps such a save first, as a **Rollback** version under **Manage Cached Saves**. It skips a game that is still running, or with a save it can't keep, and names it at the end. Hard Reset and Factory Reset include these saves in their question and name the games. All of them recognize saves by where your emulator normally puts them, or by the end of the file name, such as .sav or .srm.
- **Moving your games to another folder no longer deletes a folder that is already there.** If one has the same name, IceBreaker renames it, for example to "Harbor.kept-1". You find it beside the moved game. A game that is still running stays where it is; the message at the end counts it as failed and doesn't name it.
- **Starting a game keeps it on the slot you chose.** IceBreaker now syncs that slot when the game starts. Before, it always synced the default one, and could switch you back to it. A new slot that is still empty stays chosen too, also when you open the game's page or RomM gets a newer save for another slot.
- **An upload that waited takes the save of its own slot.** Before, if you changed slots while an upload was waiting, the save of the one slot could end up in the other on RomM.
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

## If you used a second slot

The saves from your second slot are in the default slot, under the time you quit the game. 1.0.3 does not move them by itself, because it can't tell which ones belong where. RomM keeps only the ten newest saves of a slot, so after about ten such sessions your own default save is gone from RomM. IceBreaker still has it on the computer you played on, marked **[Local]**.

**Don't use "Delete Download" or "Reset Save Cache" and don't remove IceBreaker's data until you have updated and sorted the saves.** Up to 1.0.2, both also remove saves on this computer that RomM no longer has.

1. Update to 1.0.3 on every computer you play on. With an older version, every further session on the second slot adds another save to the default one. If the game is running, close it first.
2. Open the game's details, then **Options > Manage Cached Saves**, and choose the default slot (**autosave**).
3. Pick the version with the time of your last game on the second slot. Choose **Copy to Slot** and then the second slot. The game is now on that slot, with that save.
4. To get your own default save back, go to the default slot again and pick the last version from before you began the second slot. Choose **Restore**. The game is now on the default slot.
5. Choose the slot you want to play on. Start the game and check your progress.

## Good to know

- Tested with: RomM 5.5.2 and, for a shorter list, RomM 5.1.0, on Fedora KDE with RetroArch 1.22.2 from Flathub and test games. GameCube, DS and DOS saves were tested with files laid out as the emulators do, not with the real Dolphin, melonDS or DOS emulators. Not tried in the running app: a real Game Mode session, a second computer with IceBreaker (its saves were put on RomM by hand), and switching or removing a RomM account, as the test servers have only one.
- If IceBreaker doesn't delete a game because of a save: open the game's folder, move the file IceBreaker names somewhere else, then delete the game. Put the file back beside the game after the next download. Unless you chose another place, the folder is in `~/Games/IceBreaker`, under the platform's short name, for example `nds`.
- If IceBreaker is stopped while it puts a GameCube save with several files in place, some files can be new and some old. IceBreaker then asks which save to use before it syncs that game again. The complete earlier card is under **Manage Cached Saves** as a **Rollback** version. If you switch accounts first, the half-placed card is only kept as a **Rollback** version and is never uploaded.
- Restoring a GameCube version replaces all of that game's files on the card, also if the version holds only one. The card as it was before is kept as a **Rollback** version.
- If a GameCube card holds identical copies of a save, IceBreaker may ask once which save to use after this update. Both answers are safe.

## Known problems

- If you switch to the default slot while it is still empty, a newer save from another slot on RomM can still switch the game to that slot. No save is lost; choose the slot you want again.
- IceBreaker keeps a limited number of save states for each game and removes the oldest unlocked ones without asking, also those that were never uploaded. Lock a state you want to keep.
- Before you delete games in RomM or have RomM scan them again, let IceBreaker send its saves. If RomM no longer has a game, or gives it a new number, and the game isn't downloaded, it leaves IceBreaker's library. Its kept saves stay on this computer, but you can't reach them from IceBreaker, and waiting ones are not sent.
- IceBreaker only finds saves where it expects them for your emulator, or with a file name that ends like a save. Copy any others out of the game's folder before you delete the game. This applies above all to DOS games, and to save states an emulator puts beside the game. For a DOS game, the question before Delete Download says so too.
- Saves that melonDS or mGBA puts beside the game are not synced. IceBreaker only makes sure that they aren't deleted with the download.
- If you download a game again into a folder that still exists, files in it with the same name as one in the download are replaced. If your save is in that folder and the download contains a file with its name, copy your save somewhere else first.
- If you play two slots of the same game offline, the second one is uploaded first. The other follows at a later sync.
- If you go back to that other slot before the sync, the saves list can already show its save as "Synced" although it is not on RomM yet. It is uploaded at the next full sync. If another computer saves in that slot first, IceBreaker asks after your next session which save counts, and keeps both.
- If IceBreaker was closed or crashed while a game was running, look at the time of the save before you play on after switching slots. If it is an older one, the newer save is in Save Management under "Archived".
- If IceBreaker or the connection stops during an upload, RomM may still store that older save as its newest. Your other saves stay on RomM as older versions.
- Only choose "The Game Is Closed" when the game really is closed. If it still runs, a half-written save can be uploaded.
- If you move one of two different GameCube files away, IceBreaker may still ask about that game once, saying a save could not be restored. Both answers work.
- If you quit IceBreaker while a game is still running, the next start may sync that game's save before you have finished playing.
- After a power cut while a save is being put in place, a file can be missing or old. Restore the version you want under **Manage Cached Saves**.
- A platform switched on while the library syncs may only sync the next time.
- If IceBreaker is stopped during "Remove Local Files", a game can still show as downloaded although its file is gone. Play then says "ROM file not found". **Delete Download** and a new download fix it; your saves are not affected.
