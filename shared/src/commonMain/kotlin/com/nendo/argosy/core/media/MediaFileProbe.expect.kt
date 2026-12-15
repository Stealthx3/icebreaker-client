package com.nendo.argosy.core.media

expect object MediaFileProbe {
    fun check(path: String): MediaFileCheck

    fun isReadable(path: String): Boolean
}
