package com.nendo.argosy.data.emulator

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
import com.nendo.argosy.platform.PlatformPackageManagerConstants as PackageManager
import com.nendo.argosy.util.Logger
import com.nendo.argosy.util.RootShell
import com.nendo.argosy.di.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

enum class PeanutsBiosResult { READY, PICK_FIRMWARE, PICK_KEYS_AND_FIRMWARE, NOT_INSTALLED, FAILED }

/**
 * Puts the Switch prod.keys where Peanuts Native reads them, its private files/keys/prod.keys.
 * Only a root route reaches that folder. Peanuts takes its firmware fonts solely from a firmware
 * the user picks in its own settings, so a result short of [PeanutsBiosResult.READY] names what
 * is left for the user to pick there.
 */
@Singleton
class PeanutsBiosInstaller @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun install(prodKeysPath: String): PeanutsBiosResult {
        val uid = try {
            context.packageManager.getApplicationInfo(PeanutsNative.PACKAGE, 0).uid
        } catch (_: PackageManager.NameNotFoundException) {
            return PeanutsBiosResult.NOT_INSTALLED
        }
        if (!RootShell.isAvailable) return PeanutsBiosResult.PICK_KEYS_AND_FIRMWARE
        val result = RootShell.run(context, keysScript(prodKeysPath, uid))
        val outcome = outcomeOf(result?.exitCode, result?.output.orEmpty())
        Logger.info(TAG, "Peanuts keys | result=$outcome exit=${result?.exitCode}")
        return outcome
    }

    companion object {
        private const val TAG = "PeanutsBiosInstaller"
        internal const val FONTS_PRESENT = "PEANUTS_FONTS_PRESENT"
        private const val APP_DATA = "/data/user/0/${PeanutsNative.PACKAGE}/files"

        internal fun keysScript(prodKeysPath: String, uid: Int): String {
            val keysDir = "$APP_DATA/keys"
            val target = "$keysDir/prod.keys"
            return listOf(
                "set -e",
                "mkdir -p ${RootShell.quote(keysDir)}",
                "cp ${RootShell.quote(prodKeysPath)} ${RootShell.quote(target)}",
                "chown $uid:$uid ${RootShell.quote(APP_DATA)} ${RootShell.quote(keysDir)} ${RootShell.quote(target)}",
                "chmod 700 ${RootShell.quote(keysDir)}",
                "chmod 600 ${RootShell.quote(target)}",
                "restorecon ${RootShell.quote(APP_DATA)}",
                "restorecon -R ${RootShell.quote(keysDir)}",
                "if [ -f ${RootShell.quote("$APP_DATA/firmware/fonts/standard.ttf")} ]; then echo $FONTS_PRESENT; fi"
            ).joinToString("\n")
        }

        internal fun outcomeOf(exitCode: Int?, output: List<String>): PeanutsBiosResult = when {
            exitCode != 0 -> PeanutsBiosResult.FAILED
            output.any { it.trim() == FONTS_PRESENT } -> PeanutsBiosResult.READY
            else -> PeanutsBiosResult.PICK_FIRMWARE
        }
    }
}
