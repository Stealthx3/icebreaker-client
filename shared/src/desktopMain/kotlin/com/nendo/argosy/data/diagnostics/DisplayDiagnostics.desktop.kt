package com.nendo.argosy.data.diagnostics

import com.nendo.argosy.data.model.DisplaySnapshot
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
actual class DisplayDiagnostics @Inject constructor() {
    actual suspend fun read(): List<DisplaySnapshot> = emptyList()
}
