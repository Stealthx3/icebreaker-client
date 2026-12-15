package com.nendo.argosy.data.launcher

import com.nendo.argosy.platform.PlatformIntentType as Intent
import com.nendo.argosy.platform.action
import com.nendo.argosy.platform.addFlags
import com.nendo.argosy.platform.data
import com.nendo.argosy.platform.flags
import com.nendo.argosy.platform.putExtra
import com.nendo.argosy.platform.component
import com.nendo.argosy.platform.`package`
import com.nendo.argosy.platform.getStringExtra
import com.nendo.argosy.platform.packageName
import com.nendo.argosy.platform.className
import com.nendo.argosy.platform.PlatformIntent

expect object GameNativeLauncher : SteamLauncher {
    fun createCustomGameLaunchIntent(appId: Int): Intent

    fun createSourcedLaunchIntent(appId: Int, gameSource: String): Intent

    override val registryId: String
}
