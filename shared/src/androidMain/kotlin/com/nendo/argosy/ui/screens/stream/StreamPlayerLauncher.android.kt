package com.nendo.argosy.ui.screens.stream

import com.nendo.argosy.platform.PlatformBundle
import com.nendo.argosy.platform.PlatformContext

actual fun startStreamPlayer(context: PlatformContext, options: PlatformBundle?) = StreamPlayerActivity.start(context, options)
