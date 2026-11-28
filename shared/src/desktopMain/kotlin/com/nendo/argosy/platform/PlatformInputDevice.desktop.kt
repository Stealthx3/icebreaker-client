package com.nendo.argosy.platform

import java.util.concurrent.ConcurrentHashMap

actual class PlatformInputDevice(
    internal val deviceId: Int,
    internal val deviceName: String,
    internal val deviceVendorId: Int,
    internal val deviceProductId: Int,
    internal val deviceDescriptor: String,
    internal val deviceSources: Int = SOURCE_GAMEPAD or SOURCE_JOYSTICK,
    internal val deviceControllerNumber: Int = 0,
)

actual val PlatformInputDevice.id: Int get() = deviceId

actual val PlatformInputDevice.name: String get() = deviceName

actual val PlatformInputDevice.vendorId: Int get() = deviceVendorId

actual val PlatformInputDevice.productId: Int get() = deviceProductId

actual val PlatformInputDevice.descriptor: String get() = deviceDescriptor

actual val PlatformInputDevice.sources: Int get() = deviceSources

actual val PlatformInputDevice.controllerNumber: Int get() = deviceControllerNumber

actual val PlatformInputDevice.isVirtual: Boolean get() = false

actual val PlatformInputDevice.isExternal: Boolean get() = !BuiltInPads.isBuiltIn(deviceVendorId, deviceProductId)

/**
 * Handheld pads built into the device, by USB vendor and product id, as SDL lists them in
 * `src/joystick/controller_list.h`: the Steam Deck and the ROG Ally X.
 */
object BuiltInPads {
    private val IDS = setOf(0x28de to 0x1205, 0x0b05 to 0x1b4c)

    fun isBuiltIn(vendorId: Int, productId: Int): Boolean = (vendorId to productId) in IDS
}

actual val PlatformInputDevice.isEnabled: Boolean get() = true

actual object PlatformInputDevices {
    private val devices = ConcurrentHashMap<Int, PlatformInputDevice>()

    fun connected(device: PlatformInputDevice) {
        devices[device.deviceId] = device
    }

    fun disconnected(id: Int) {
        devices.remove(id)
    }

    actual fun getDevice(id: Int): PlatformInputDevice? = devices[id]
    actual fun getDeviceIds(): IntArray = devices.keys.sorted().toIntArray()
}

actual fun PlatformInputDevice.supportsSource(source: Int): Boolean = (sources and source) == source
