package com.nendo.argosy.data.sync

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SaveFolderGateTest {

    @Test
    fun syncWaitsUntilTheSavesWereLookedAt() = runBlocking {
        SaveFolderGate.close()
        val sync = async { SaveFolderGate.await() }
        yield()
        assertFalse(sync.isCompleted)

        SaveFolderGate.open()
        sync.await()
        assertTrue(sync.isCompleted)
    }
}
