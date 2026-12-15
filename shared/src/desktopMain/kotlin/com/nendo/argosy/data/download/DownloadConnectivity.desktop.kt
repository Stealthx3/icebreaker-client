package com.nendo.argosy.data.download

import com.nendo.argosy.platform.PlatformContext

internal actual fun downloadConnectivity(context: PlatformContext): DownloadConnectivity = DownloadConnectivity.AlwaysAvailable
