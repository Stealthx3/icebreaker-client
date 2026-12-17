package com.nendo.argosy.data.repository

import com.nendo.argosy.data.remote.romm.RomMApi
import java.io.File
import java.io.IOException

/**
 * Asks the server for an uploaded save's file. RomM can hold a record, checksum included, whose
 * file is gone.
 */
internal object StoredSaveCheck {
    private const val COMPARE_LIMIT_BYTES = 8L * 1024 * 1024
    private val MISSING = listOf("not found on disk", "save with id")

    /**
     * False when the server lacks the file or holds other bytes. Files past 8 MB are compared up to
     * there. A server that does not serve save contents is taken at its word.
     */
    suspend fun isStored(api: RomMApi, saveId: Long, deviceId: String?, uploaded: File): Boolean {
        val response = if (deviceId != null) {
            api.downloadSaveContentWithDevice(saveId, deviceId, optimistic = false)
        } else {
            api.downloadSaveContent(saveId)
        }
        if (response.code() == 404) {
            val detail = response.errorBody()?.string().orEmpty().lowercase()
            return MISSING.none { it in detail }
        }
        if (!response.isSuccessful) throw IOException("Could not check save $saveId: HTTP ${response.code()}")
        val body = response.body() ?: throw IOException("Could not check save $saveId: empty answer")
        return body.byteStream().use { stored -> uploaded.inputStream().use { local -> sameBytes(stored.buffered(), local.buffered()) } }
    }

    private fun sameBytes(a: java.io.InputStream, b: java.io.InputStream): Boolean {
        var compared = 0L
        while (compared < COMPARE_LIMIT_BYTES) {
            val left = a.read()
            if (left != b.read()) return false
            if (left < 0) return true
            compared++
        }
        return true
    }
}
