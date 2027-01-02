package com.nendo.argosy.ui.common.savechannel

import com.nendo.argosy.core.notification.NotificationManager
import com.nendo.argosy.core.notification.NotificationText
import com.nendo.argosy.core.notification.NotificationType
import com.nendo.argosy.data.emulator.OpenSessionGuard
import com.nendo.argosy.data.emulator.PlaySessionTracker
import com.nendo.argosy.data.sync.SlotBench
import com.nendo.argosy.data.sync.SlotBench.Companion.EMULATOR
import com.nendo.argosy.data.sync.SlotBench.Companion.GAME
import com.nendo.argosy.data.sync.SlotBench.Sent
import com.nendo.argosy.domain.model.UnifiedSaveEntry
import com.nendo.argosy.domain.usecase.save.GetUnifiedSavesUseCase
import com.nendo.argosy.domain.usecase.save.RestoreCachedSaveUseCase
import com.nendo.argosy.domain.usecase.savechannel.ActivateSaveChannelUseCase
import com.nendo.argosy.domain.usecase.savechannel.CopySaveChannelUseCase
import com.nendo.argosy.domain.usecase.savechannel.CreateSaveChannelUseCase
import com.nendo.argosy.domain.usecase.savechannel.DeleteSaveChannelUseCase
import com.nendo.argosy.domain.usecase.savechannel.RenameSaveChannelUseCase
import com.nendo.argosy.domain.usecase.savechannel.RestoreSaveChannelPointUseCase
import com.nendo.argosy.res.ArgosyR as R
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking

class SlotMenuDuringGameTest {
    private val bench = SlotBench()
    private val errors = mutableListOf<Int>()
    private val holder = SaveChannelStateHolder()
    private lateinit var menu: SaveChannelSavesDelegate

    private val twoSlots = mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1"))

    @BeforeTest
    fun setUp() = runBlocking {
        bench.open()
        bench.play("default 1")
        bench.slotWithVersion("Second", "second 1")
        bench.switchTo("Second")
        bench.sent.clear()
    }

    @AfterTest
    fun tearDown() = bench.close()

    private suspend fun openMenu(tracker: PlaySessionTracker) {
        val entries = bench.db.saveCacheDao().getByGame(GAME).map {
            UnifiedSaveEntry(
                localCacheId = it.id, timestamp = it.cachedAt, size = it.saveSize, channelName = it.channelName,
                source = UnifiedSaveEntry.Source.LOCAL, isLocked = true, isLatest = true
            )
        }
        val app = bench.appAround(tracker)
        app.add(holder)
        app.add(mockk<GetUnifiedSavesUseCase>(relaxed = true) { coEvery { this@mockk(any(), any(), any()) } returns entries })
        app.add(mockk<NotificationManager>(relaxed = true) {
            every { show(any(), any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                if (thirdArg<NotificationType>() == NotificationType.ERROR) errors += (secondArg<NotificationText>() as NotificationText.Res).id
                ""
            }
        })
        app.build<OpenSessionGuard>()
        app.build<ActivateSaveChannelUseCase>()
        app.build<RestoreCachedSaveUseCase>()
        app.build<CreateSaveChannelUseCase>()
        app.build<RenameSaveChannelUseCase>()
        app.build<DeleteSaveChannelUseCase>()
        app.build<CopySaveChannelUseCase>()
        app.build<RestoreSaveChannelPointUseCase>()
        menu = app.build()
        holder.currentGameId = GAME
        holder.rawEntries = entries
        val slots = menu.buildSaveSlots(entries, activeChannel = "Second")
        holder.state.value = SaveChannelState(saveSlots = slots, activeChannel = "Second", emulatorId = EMULATOR)
    }

    private fun focus(channel: String) = holder.state.value.let { state ->
        holder.state.value = state.copy(
            saveFocusColumn = SaveFocusColumn.SLOTS,
            selectedSlotIndex = state.saveSlots.indexOfFirst { it.channelName == channel }
        )
    }

    private fun entry(channel: String) = holder.rawEntries.first { it.channelName == channel }

    private val actions: Map<String, suspend CoroutineScope.() -> Unit> = mapOf(
        "switch" to {
            focus("autosave")
            menu.confirmSlotOrHistory(this, EMULATOR, {}, {})
        },
        "restore" to {
            holder.state.value = holder.state.value.copy(showRestoreConfirmation = true, restoreSelectedEntry = entry("autosave"))
            menu.restoreSave(this, EMULATOR, syncToServer = false, onSaveStatusChanged = {})
        },
        "create" to {
            holder.state.value = holder.state.value.copy(showRenameDialog = true, renameText = "Third", renameMode = RenameMode.NEW_SLOT)
            menu.confirmRename(this)
        },
        "save as" to {
            holder.state.value = holder.state.value.copy(
                showRenameDialog = true, renameEntry = entry("Second"), renameText = "Third", renameMode = RenameMode.SAVE_AS
            )
            menu.confirmRename(this)
        },
        "rename" to {
            holder.state.value = holder.state.value.copy(
                showRenameDialog = true, renameEntry = entry("Second"), renameText = "Other", renameMode = RenameMode.RENAME
            )
            menu.confirmRename(this)
        },
        "delete" to {
            holder.state.value = holder.state.value.copy(showDeleteConfirmation = true, deleteTarget = SaveDeleteTarget.Channel("Second"))
            menu.confirmDelete(this) {}
        }
    )

    private suspend fun everyActionIsRefused(reason: Int, onDisk: String) = actions.forEach { (name, act) ->
        errors.clear()
        coroutineScope { act() }
        assertEquals(listOf(reason), errors, name)
        assertEquals(twoSlots, bench.versions(), name)
        assertEquals("Second", bench.slots.getActiveChannel(GAME), name)
        assertEquals(listOf("Second"), bench.slots.registeredChannels(GAME).filter { it != "autosave" }, name)
        assertEquals(onDisk, bench.disk.readText(), name)
        val state = holder.state.value
        assertEquals(false, state.showRestoreConfirmation || state.showRenameDialog || state.showDeleteConfirmation, name)
    }

    @Test
    fun `a slot stays as it is while its game runs and the session ends in it`() = runBlocking {
        val tracker = bench.startApp()
        openMenu(tracker)
        bench.startGame(tracker)
        bench.disk.writeText("second 2")

        everyActionIsRefused(R.string.error_save_slots_game_running, onDisk = "second 2")
        tracker.endSession()

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1", "second 2")), bench.versions())
        assertEquals(listOf(Sent("Second", "second 2")), bench.sent)
    }

    @Test
    fun `a slot stays as it is until a lost session is filed`() = runBlocking {
        bench.startGame(bench.startApp())
        bench.disk.writeText("second 2")
        val restarted = bench.startApp()
        openMenu(restarted)

        everyActionIsRefused(R.string.error_save_slots_session_not_filed, onDisk = "second 2")
        restarted.checkOrphanedSession()

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1", "second 2")), bench.versions())
    }

    @Test
    fun `slots can be changed again once the game is closed`() = runBlocking {
        val tracker = bench.startApp()
        openMenu(tracker)
        bench.startGame(tracker)
        bench.disk.writeText("second 2")
        tracker.endSession()

        coroutineScope { actions.getValue("create")() }

        assertEquals(emptyList(), errors)
        assertEquals("Third", bench.slots.getActiveChannel(GAME))
    }

    @Test
    fun `another game's slots can be changed while a game runs`() = runBlocking {
        val tracker = bench.startApp()
        openMenu(tracker)
        tracker.startSession(GAME + 1, SlotBench.PACKAGE)

        coroutineScope { actions.getValue("create")() }

        assertEquals(emptyList(), errors)
        assertEquals("Third", bench.slots.getActiveChannel(GAME))
    }
}
