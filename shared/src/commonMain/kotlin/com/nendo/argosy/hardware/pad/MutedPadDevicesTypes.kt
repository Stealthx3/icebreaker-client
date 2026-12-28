package com.nendo.argosy.hardware.pad

/**
 * An input device as the kernel and Android both name it: the evdev id and name that sysfs shows
 * under /sys/class/input and that the platform's input device reports.
 */
data class PadDeviceIdentity(val vendorId: Int, val productId: Int, val name: String)
