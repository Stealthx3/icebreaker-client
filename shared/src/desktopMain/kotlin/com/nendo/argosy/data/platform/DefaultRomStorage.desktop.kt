package com.nendo.argosy.data.platform

import java.io.File

actual fun defaultRomStorageBase(): File? = File(System.getProperty("user.home"), "Games/IceBreaker")
