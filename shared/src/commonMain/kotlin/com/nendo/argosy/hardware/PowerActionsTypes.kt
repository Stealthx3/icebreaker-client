package com.nendo.argosy.hardware

/**
 * How the Power page reaches the device: a root shell, Argosy's accessibility service, or
 * neither. A root shell wins when both are present.
 */
enum class PowerRoute {
    ROOT,
    ACCESSIBILITY,
    NONE;

    companion object {
        fun select(rootAvailable: Boolean, accessibilityBound: Boolean): PowerRoute = when {
            rootAvailable -> ROOT
            accessibilityBound -> ACCESSIBILITY
            else -> NONE
        }

        fun sleepAvailable(route: PowerRoute, sdkInt: Int): Boolean = when (route) {
            ROOT -> true
            ACCESSIBILITY -> sdkInt >= 28
            NONE -> false
        }
    }
}
