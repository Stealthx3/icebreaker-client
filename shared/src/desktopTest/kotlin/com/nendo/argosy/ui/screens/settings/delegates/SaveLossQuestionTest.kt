package com.nendo.argosy.ui.screens.settings.delegates

import com.nendo.argosy.core.notification.NotificationManager
import com.nendo.argosy.core.notification.NotificationText
import com.nendo.argosy.data.local.entity.RomMAccountEntity
import com.nendo.argosy.data.remote.romm.AccountApi
import com.nendo.argosy.data.remote.romm.RomMApi
import com.nendo.argosy.data.remote.romm.RomMApiProvider
import com.nendo.argosy.data.remote.romm.RomMSave
import com.nendo.argosy.data.repository.RomMAccountRepository
import com.nendo.argosy.data.repository.SaveLossReader
import com.nendo.argosy.data.repository.SavesAtStake
import com.nendo.argosy.data.repository.ServerInventoryReader
import com.nendo.argosy.data.sync.Assembly
import com.nendo.argosy.data.sync.SlotBench
import com.nendo.argosy.data.sync.SlotBench.Companion.GAME
import com.nendo.argosy.data.sync.SlotServer
import com.nendo.argosy.res.ArgosyR as R
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.io.IOException
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import retrofit2.Response

class SaveLossQuestionTest {
    private val bench = SlotBench()
    private val server = SlotServer(bench)
    private val otherAccount = mockk<RomMApi>(relaxed = true) {
        coEvery { getStatesByRom(any()) } returns Response.success(emptyList())
    }
    private val accounts = mockk<RomMAccountRepository> {
        coEvery { accounts() } returns listOf(account(1, ME), account(2, SIBLING))
        coEvery { activeAccount() } returns account(1, ME)
    }
    private val apis = mockk<RomMApiProvider> {
        coEvery { forRommUser(SIBLING) } returns AccountApi(2, SIBLING, otherAccount, null, "http://romm.test")
    }
    private val notices = mockk<NotificationManager>(relaxed = true)
    private lateinit var saveLoss: SaveLossDelegate
    private var isOpen = true
    private var deleted = 0
    private var cancelled = 0

    private fun account(id: Long, user: Long) =
        RomMAccountEntity(id = id, rommUserId = user, username = "user$user", baseUrl = "http://romm.test", token = "t", lastLoginAt = Instant.EPOCH, createdAt = Instant.EPOCH)

    @BeforeTest
    fun setUp() = runBlocking {
        bench.open()
        bench.play("default 1")
        bench.newSlot("Second")
        repeat(3) { bench.play("second ${it + 1}") }
        val app = Assembly(server.client, bench.db, bench.db.stateCacheDao(), accounts, apis, notices)
        bench.parts.copyTo(app)
        app.build<ServerInventoryReader>()
        app.build<SaveLossReader>()
        saveLoss = app.build()
    }

    @AfterTest
    fun tearDown() = bench.close()

    private suspend fun during(action: (CoroutineScope) -> Unit) = coroutineScope { action(this) }

    private suspend fun ask(stake: SavesAtStake = SavesAtStake.All) =
        during { scope -> saveLoss.ask(scope, stake, isStillWanted = { isOpen }, cancel = { cancelled++ }) { deleted++ } }

    private suspend fun giveToSibling(content: String) {
        val row = bench.db.saveCacheDao().getAll().maxBy { it.id }
        bench.db.saveCacheDao().update(row.copy(ownerUserId = SIBLING))
        val onServer = RomMSave(
            id = row.rommSaveId ?: 0, romId = 100, userId = SIBLING, fileName = "Harbor.srm", updatedAt = "2026-12-01T00:00:00Z",
            contentHash = server.md5(content)
        )
        server.gone += onServer.id
        coEvery { otherAccount.getSavesByRom(any()) } returns Response.success(listOf(onServer))
    }

    @Test
    fun `nothing more is asked when RomM has every save`() = runBlocking {
        ask()

        assertNull(saveLoss.question.value)
        assertEquals(1, deleted)
    }

    @Test
    fun `saves that are only here are counted and named before anything is deleted`() = runBlocking {
        server.gone = setOf(101, 102)

        ask()

        val loss = assertNotNull(saveLoss.question.value).loss
        assertEquals(2, loss.count)
        assertEquals(listOf("Harbor"), loss.gameTitles)
        assertTrue(loss.serverAnswered)
        assertEquals(0, deleted)

        during(saveLoss::confirm)

        assertEquals(1, deleted)
        assertNull(saveLoss.question.value)
    }

    @Test
    fun `no to the question deletes nothing and closes the first one`() = runBlocking {
        server.gone = setOf(101)
        ask()

        saveLoss.dismiss()

        assertEquals(0, deleted)
        assertEquals(1, cancelled)
        assertNull(saveLoss.question.value)
    }

    @Test
    fun `every save is counted when RomM cannot be reached`() = runBlocking {
        server.answer = { throw IOException("no route to host") }

        ask()

        val loss = assertNotNull(saveLoss.question.value).loss
        assertEquals(4, loss.count)
        assertFalse(loss.serverAnswered)
    }

    @Test
    fun `it asks again when more would be lost than it said`() = runBlocking {
        server.gone = setOf(101)
        ask()
        server.gone = setOf(101, 102, 103)

        during(saveLoss::confirm)

        assertEquals(0, deleted)
        assertEquals(3, assertNotNull(saveLoss.question.value).loss.count)
        during(saveLoss::confirm)
        assertEquals(1, deleted)
    }

    @Test
    fun `a first question closed in the meantime deletes nothing`() = runBlocking {
        isOpen = false

        ask()

        assertEquals(0, deleted)
        assertNull(saveLoss.question.value)
    }

    @Test
    fun `another account's save is asked about under that account`() = runBlocking {
        giveToSibling("second 3")

        ask()
        assertEquals(1, deleted)

        giveToSibling("something else")
        ask()
        assertEquals(1, assertNotNull(saveLoss.question.value).loss.count)
    }

    @Test
    fun `removing an account counts that account's saves alone`() = runBlocking {
        giveToSibling("something else")
        server.gone += setOf(101, 102, 103)

        ask(SavesAtStake.OfAccount(2))

        assertEquals(1, assertNotNull(saveLoss.question.value).loss.count)
    }

    @Test
    fun `a platform counts its own games alone`() = runBlocking {
        server.gone = setOf(101)

        ask(SavesAtStake.OnPlatform(99))
        assertEquals(1, deleted)

        ask(SavesAtStake.OnPlatform(1))
        assertEquals(1, assertNotNull(saveLoss.question.value).loss.count)
        assertEquals(4, bench.db.saveCacheDao().getByGame(GAME).size)
    }

    @Test
    fun `another deletion asked for during a long check is turned down with a notice`() = runBlocking {
        server.answer = {
            Thread.sleep(2_000)
            Response.success(emptyList())
        }

        during { scope ->
            saveLoss.ask(scope, SavesAtStake.All, isStillWanted = { isOpen }, cancel = {}) { deleted++ }
            scope.launch {
                delay(1_400)
                saveLoss.ask(scope, SavesAtStake.OnPlatform(1), isStillWanted = { isOpen }, cancel = {}) { deleted++ }
            }
        }

        coVerify(exactly = 1) { notices.show(NotificationText.Res(R.string.ui_save_loss_still_checking)) }
        assertEquals(0, deleted)
    }

    private companion object {
        const val ME = 1L
        const val SIBLING = 2L
    }
}
