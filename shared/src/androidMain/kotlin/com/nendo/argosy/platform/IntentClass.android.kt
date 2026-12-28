package com.nendo.argosy.platform

import com.nendo.argosy.platform.PlatformContext
import com.nendo.argosy.platform.PlatformIntentType

actual fun PlatformIntentType.targetActivity(context: PlatformContext, activity: Class<*>) {
    setClass(context, activity)
}
