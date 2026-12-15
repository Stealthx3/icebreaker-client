package com.nendo.argosy.libretro.slot

import android.app.Application
import android.os.Build
import java.io.File

actual fun slotActivityClasses(): List<Class<*>> = listOf(
    LibretroSlot1Activity::class.java,
    LibretroSlot2Activity::class.java,
    LibretroSlot3Activity::class.java,
    LibretroSlot4Activity::class.java,
    LibretroSlot5Activity::class.java
)

actual fun currentProcessName(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        Application.getProcessName()
    } else {
        runCatching { File("/proc/self/cmdline").readText().trimEnd(Char(0)) }.getOrDefault("")
    }
