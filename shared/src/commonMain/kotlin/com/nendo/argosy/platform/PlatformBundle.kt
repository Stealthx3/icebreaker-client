package com.nendo.argosy.platform

expect class PlatformBundle() {
    fun putString(key: String?, value: String?)

    fun getString(key: String?): String?

    fun putInt(key: String?, value: Int)

    fun getInt(key: String?): Int

    fun getLong(key: String?, defaultValue: Long): Long

    fun containsKey(key: String?): Boolean
}

expect fun PlatformContext.startActivity(intent: PlatformIntentType)

expect fun PlatformContext.startActivity(intent: PlatformIntentType, options: PlatformBundle?)
