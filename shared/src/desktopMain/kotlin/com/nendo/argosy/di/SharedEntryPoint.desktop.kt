package com.nendo.argosy.di

import com.nendo.argosy.platform.PlatformContext
import com.nendo.argosy.platform.applicationContext

actual fun sharedEntryPoint(context: PlatformContext): SharedEntryPoint = context.applicationContext.desktopComponent
