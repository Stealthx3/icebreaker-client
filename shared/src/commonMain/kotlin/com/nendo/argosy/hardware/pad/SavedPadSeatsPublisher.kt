package com.nendo.argosy.hardware.pad

import com.nendo.argosy.platform.PlatformContext as Context
import com.nendo.argosy.platform.startActivity
import com.nendo.argosy.platform.getApplicationInfo
import com.nendo.argosy.platform.getApplicationLabel
import com.nendo.argosy.platform.applicationContext
import com.nendo.argosy.platform.packageName
import com.nendo.argosy.platform.getSystemService
import com.nendo.argosy.platform.getExternalFilesDir
import com.nendo.argosy.platform.externalCacheDir
import com.nendo.argosy.platform.dataDir
import com.nendo.argosy.platform.packageManager
import com.nendo.argosy.platform.getPackageInfo
import com.nendo.argosy.platform.getLaunchIntentForPackage
import com.nendo.argosy.platform.addFlags
import com.nendo.argosy.platform.versionName
import com.nendo.argosy.platform.assets
import com.nendo.argosy.platform.contentResolver
import com.nendo.argosy.platform.getSharedPreferences
import com.nendo.argosy.platform.list
import com.nendo.argosy.platform.open
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getQuantityString
import com.nendo.argosy.platform.getString
import com.nendo.argosy.platform.resources
import com.nendo.argosy.platform.PlatformInputDevice as InputDevice
import com.nendo.argosy.platform.controllerNumber
import com.nendo.argosy.platform.descriptor
import com.nendo.argosy.platform.id
import com.nendo.argosy.platform.isEnabled
import com.nendo.argosy.platform.isExternal
import com.nendo.argosy.platform.isVirtual
import com.nendo.argosy.platform.name
import com.nendo.argosy.platform.productId
import com.nendo.argosy.platform.sources
import com.nendo.argosy.platform.vendorId
import com.nendo.argosy.platform.PlatformInputDevices
import com.nendo.argosy.core.input.ConnectedControllerTracker
import com.nendo.argosy.core.input.controllerIdOf
import com.nendo.argosy.core.input.isPhysicalGamepad
import com.nendo.argosy.data.repository.InputConfigRepository
import com.nendo.argosy.di.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps [PadSeats.SAVED_FILE_NAME] matching the controller order settings for the pads connected
 * now, so the pad driver lights a pad's saved seat outside a game.
 */
@Singleton
class SavedPadSeatsPublisher @Inject constructor(
    @ApplicationContext private val context: Context,
    private val inputConfigRepository: InputConfigRepository,
    private val controllerTracker: ConnectedControllerTracker
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /**
     * Drops the in-game seats a game left behind when it died in front, so they stop outranking
     * the saved seats once Argosy is on screen again.
     */
    fun onLauncherResumed() {
        scope.launch { File(context.filesDir, PadSeats.FILE_NAME).delete() }
    }

    fun start() {
        if (job != null) return
        val file = File(context.filesDir, PadSeats.SAVED_FILE_NAME)
        job = scope.launch {
            combine(inputConfigRepository.observeControllerOrder(), controllerTracker.controllers) { order, _ ->
                val seatById = order.associate { it.controllerId to it.port + 1 }
                PlatformInputDevices.getDeviceIds().toList()
                    .mapNotNull { PlatformInputDevices.getDevice(it) }
                    .filter { it.isPhysicalGamepad() && it.controllerNumber > 0 }
                    .mapNotNull { pad -> seatById[controllerIdOf(pad)]?.let { pad.controllerNumber to it } }
                    .toMap()
            }.distinctUntilChanged().collect { seats ->
                runCatching { PadSeats.write(file, seats) }
            }
        }
    }
}
