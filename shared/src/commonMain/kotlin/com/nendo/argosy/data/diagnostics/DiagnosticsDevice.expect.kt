package com.nendo.argosy.data.diagnostics

internal expect fun diagnosticsBuildFields(): List<Pair<String, Any?>>

internal expect fun diagnosticsDeviceFields(): List<Pair<String, Any?>>

internal expect fun startSystemLogDump(): java.lang.Process?
