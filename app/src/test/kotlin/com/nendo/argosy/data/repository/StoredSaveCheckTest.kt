package com.nendo.argosy.data.repository

import com.nendo.argosy.data.remote.romm.RomMApi
import io.mockk.coEvery
import io.mockk.mockk
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Response

class StoredSaveCheckTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val api: RomMApi = mockk()
    private lateinit var uploaded: File

    @Before
    fun setUp() {
        uploaded = folder.newFile("save.srm").apply { writeBytes(byteArrayOf(6, 7, 8)) }
    }

    private fun answers(response: Response<okhttp3.ResponseBody>) {
        coEvery { api.downloadSaveContentWithDevice(13L, "me", false) } returns response
    }

    private suspend fun stored() = StoredSaveCheck.isStored(api, 13L, "me", uploaded)

    @Test
    fun `the same bytes count as stored and others do not`() = runTest {
        answers(Response.success(byteArrayOf(6, 7, 8).toResponseBody()))
        assertTrue(stored())
        answers(Response.success(byteArrayOf(6, 7).toResponseBody()))
        assertFalse(stored())
        answers(Response.success(byteArrayOf(1, 7, 8).toResponseBody()))
        assertFalse(stored())
    }

    @Test
    fun `a record without its file is not stored`() = runTest {
        answers(Response.error(404, """{"detail":"Save file not found on disk"}""".toResponseBody()))
        assertFalse(stored())
    }

    @Test
    fun `a server without the content route is taken at its word`() = runTest {
        answers(Response.error(404, """{"detail":"Not Found"}""".toResponseBody()))
        assertTrue(stored())
    }

    @Test
    fun `an answer that proves nothing is an error, never a stored save`() = runTest {
        answers(Response.error(502, "".toResponseBody()))
        assertTrue(runCatching { stored() }.exceptionOrNull() is IOException)
    }
}
