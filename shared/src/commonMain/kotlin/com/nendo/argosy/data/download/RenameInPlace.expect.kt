package com.nendo.argosy.data.download

import java.io.File

internal expect fun renameInPlace(source: File, target: File): Boolean
