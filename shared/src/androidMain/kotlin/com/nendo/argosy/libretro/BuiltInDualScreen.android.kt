package com.nendo.argosy.libretro

actual fun coreDrawsBothScreens(coreId: String?): Boolean = DualScreenOutput.forCore(coreId) != null
