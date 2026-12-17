package com.nendo.argosy.data.remote.romm

import okhttp3.Interceptor
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

/**
 * Sends a save or state upload once. RomM names an upload by the second, and a copy resent within
 * that second leaves its record without a file. The upload queue retries a failed one.
 */
internal object SendOnceInterceptor : Interceptor {
    private val UPLOAD_PATHS = Regex(".*/api/(saves|states)(/\\d+)?/?$")

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val body = request.body
        if (body == null || request.method !in setOf("POST", "PUT") || !UPLOAD_PATHS.matches(request.url.encodedPath)) {
            return chain.proceed(request)
        }
        return chain.proceed(request.newBuilder().method(request.method, SendOnce(body)).build())
    }

    private class SendOnce(private val body: RequestBody) : RequestBody() {
        override fun contentType() = body.contentType()
        override fun contentLength() = body.contentLength()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
    }
}
