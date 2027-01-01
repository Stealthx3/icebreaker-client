package com.nendo.argosy.data.emulator

import com.nendo.argosy.data.sync.SlotBench
import com.nendo.argosy.data.sync.SlotBench.Companion.GAME
import com.nendo.argosy.data.sync.SlotBench.Companion.PACKAGE
import com.nendo.argosy.data.sync.SlotBench.Sent
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking

class SessionSlotTest {
    private val bench = SlotBench()

    @BeforeTest
    fun setUp() = runBlocking {
        bench.open()
        bench.play("default 1")
        bench.sent.clear()
        bench.stateSlots.clear()
    }

    @AfterTest
    fun tearDown() = bench.close()

    private suspend fun secondSlotWithSave() = bench.slotWithVersion("Second", "second 1")

    @Test
    fun `a session on the default slot is kept and sent there`() = runBlocking {
        bench.play("default 2")

        assertEquals(mapOf("autosave" to listOf("default 1", "default 2")), bench.versions())
        assertEquals(listOf(Sent("autosave", "default 2")), bench.sent)
    }

    @Test
    fun `the first session on a new empty slot is kept and sent there`() = runBlocking {
        bench.newSlot("Second")

        bench.play("second 1")

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1")), bench.versions())
        assertEquals(listOf(Sent("Second", "second 1")), bench.sent)
        assertEquals("Second", bench.slots.getActiveChannel(GAME))
    }

    @Test
    fun `sessions on a second slot with a save stay in it`() = runBlocking {
        secondSlotWithSave()

        bench.play("second 2")
        bench.play("second 3")

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1", "second 2", "second 3")), bench.versions())
        assertEquals(listOf(Sent("Second", "second 2"), Sent("Second", "second 3")), bench.sent)
    }

    @Test
    fun `a slot changed during the game does not move the session`() = runBlocking {
        secondSlotWithSave()
        val tracker = bench.startApp()
        bench.startGame(tracker)

        bench.switchTo("autosave")
        bench.disk.writeText("second 2")
        tracker.endSession()

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1", "second 2")), bench.versions())
        assertEquals(listOf(Sent("Second", "second 2")), bench.sent)
        assertEquals(listOf<String?>("Second"), bench.stateSlots)
    }

    @Test
    fun `a slot changed from the default one during the game does not move the session`() = runBlocking {
        secondSlotWithSave()
        bench.switchTo("autosave")
        val tracker = bench.startApp()
        bench.startGame(tracker)

        bench.switchTo("Second")
        bench.disk.writeText("default 2")
        tracker.endSession()

        assertEquals(mapOf("autosave" to listOf("default 1", "default 2"), "Second" to listOf("second 1")), bench.versions())
        assertEquals(listOf(Sent("autosave", "default 2")), bench.sent)
        assertEquals(listOf<String?>("autosave"), bench.stateSlots)
    }

    @Test
    fun `another slot's save put on disk during the game is not kept as the session's`() = runBlocking {
        secondSlotWithSave()
        val tracker = bench.startApp()
        bench.startGame(tracker)

        bench.switchTo("autosave")
        tracker.endSession()

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1")), bench.versions())
        assertEquals(emptyList(), bench.sent)
        assertEquals("autosave", bench.slots.getActiveChannel(GAME))
    }

    @Test
    fun `a second slot's save put on disk during the game does not reach the default slot`() = runBlocking {
        secondSlotWithSave()
        bench.switchTo("autosave")
        val tracker = bench.startApp()
        bench.startGame(tracker)

        bench.switchTo("Second")
        tracker.endSession()

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1")), bench.versions())
        assertEquals(emptyList(), bench.sent)
        assertEquals("Second", bench.slots.getActiveChannel(GAME))
    }

    @Test
    fun `another slot's save is recognised when its version holds RomM's hash`() = runBlocking {
        secondSlotWithSave()
        val tracker = bench.startApp()
        bench.startGame(tracker)

        bench.switchTo("autosave")
        bench.placedVersionHasServerHash()
        tracker.endSession()

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1")), bench.versions())
        assertEquals(emptyList(), bench.sent)
    }

    @Test
    fun `a session the app lost in a crash goes to the slot it started on`() = runBlocking {
        secondSlotWithSave()
        bench.startGame(bench.startApp())
        bench.disk.writeText("second 2")
        bench.chooseSlot(GAME, "autosave")

        bench.startApp().checkOrphanedSession()

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1", "second 2")), bench.versions())
        assertEquals(listOf(Sent("Second", "second 2")), bench.sent)
        assertEquals(null, bench.preferences.getPersistedSession())
    }

    @Test
    fun `the running session names its slot everywhere`() = runBlocking {
        secondSlotWithSave()
        val tracker = bench.startApp()

        bench.startGame(tracker)

        assertEquals("Second", bench.preferences.getPersistedSession()?.channelName)
        assertEquals("Second", tracker.activeSession.value?.channelName)
        assertEquals("Second", bench.storedSlot())
    }

    private suspend fun recordedByOneZeroTwo() = bench.preferences.persistActiveSession(
        gameId = GAME, emulatorPackage = PACKAGE, startTime = Instant.now(), coreName = null, isHardcore = false
    )

    @Test
    fun `a session 1_0_2 recorded without a slot goes to the slot in play`() = runBlocking {
        secondSlotWithSave()
        recordedByOneZeroTwo()
        bench.disk.writeText("played on 1.0.2")

        bench.startApp().checkOrphanedSession()

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1", "played on 1.0.2")), bench.versions())
        assertEquals(listOf(Sent("Second", "played on 1.0.2")), bench.sent)
        assertEquals(listOf<String?>("Second"), bench.stateSlots)
        assertEquals("Second", bench.slots.getActiveChannel(GAME))
        assertEquals(null, bench.preferences.getPersistedSession())
    }

    @Test
    fun `a session 1_0_2 recorded on the default slot stays there`() = runBlocking {
        secondSlotWithSave()
        bench.switchTo("autosave")
        recordedByOneZeroTwo()
        bench.disk.writeText("played on 1.0.2")

        bench.startApp().checkOrphanedSession()

        assertEquals(mapOf("autosave" to listOf("default 1", "played on 1.0.2"), "Second" to listOf("second 1")), bench.versions())
        assertEquals(listOf(Sent("autosave", "played on 1.0.2")), bench.sent)
    }

    @Test
    fun `a session 1_0_2 recorded files nothing when the disk holds another slot's save`() = runBlocking {
        secondSlotWithSave()
        recordedByOneZeroTwo()
        bench.disk.writeText("default 1")

        bench.startApp().checkOrphanedSession()

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1")), bench.versions())
        assertEquals(emptyList(), bench.sent)
        assertEquals("Second", bench.slots.getActiveChannel(GAME))
    }

    @Test
    fun `a slot that cannot be read at the start is read again at the end`() = runBlocking {
        secondSlotWithSave()
        val tracker = bench.startApp()
        bench.failingSlotReads = 1

        bench.play("second 2", tracker)

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1", "second 2")), bench.versions())
        assertEquals(listOf(Sent("Second", "second 2")), bench.sent)
    }

    @Test
    fun `a slot that stays unreadable files nothing and keeps the session for the next start`() = runBlocking {
        secondSlotWithSave()
        val tracker = bench.startApp()
        bench.failingSlotReads = Int.MAX_VALUE
        bench.startGame(tracker)
        bench.disk.writeText("second 2")

        assertIs<SessionEndResult.Error>(tracker.endSession())
        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1")), bench.versions())
        assertNotNull(bench.preferences.getPersistedSession())

        bench.failingSlotReads = 0
        bench.startApp().checkOrphanedSession()

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1", "second 2")), bench.versions())
        assertEquals(listOf(Sent("Second", "second 2")), bench.sent)
    }
}
