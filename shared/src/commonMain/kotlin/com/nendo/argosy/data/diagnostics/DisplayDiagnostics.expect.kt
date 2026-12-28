package com.nendo.argosy.data.diagnostics

import com.nendo.argosy.data.model.DisplaySnapshot

expect class DisplayDiagnostics {
    suspend fun read(): List<DisplaySnapshot>
}
