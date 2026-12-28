package com.nendo.argosy.platform

import android.content.Intent
import android.net.Uri
import com.nendo.argosy.platform.PlatformContext

actual fun canOpenInBrowser(context: PlatformContext, url: String): Boolean =
    Intent(Intent.ACTION_VIEW, Uri.parse(url)).resolveActivity(context.packageManager) != null
