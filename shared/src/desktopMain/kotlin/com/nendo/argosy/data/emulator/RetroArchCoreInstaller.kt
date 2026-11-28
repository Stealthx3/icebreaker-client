package com.nendo.argosy.data.emulator

import java.io.File
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.zip.ZipInputStream

/**
 * Installs a missing RetroArch core from the libretro buildbot, at the URL RetroArch's own core
 * updater uses on Linux, into a folder RetroArch reads.
 */
object RetroArchCoreInstaller {
    private val CORE_NAME = Regex("[a-z0-9_]+")
    private val ELF_MAGIC = byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())
    private const val TIMEOUT_SECONDS = 120L

    fun buildbotUrl(coreName: String, arch: String = System.getProperty("os.arch")): String? {
        if (!CORE_NAME.matches(coreName)) return null
        val folder = when (arch) {
            "amd64", "x86_64" -> "x86_64"
            "aarch64", "arm64" -> "aarch64"
            else -> return null
        }
        return "https://buildbot.libretro.com/nightly/linux/$folder/latest/${coreName}_libretro.so.zip"
    }

    fun install(coreName: String, targetDir: File): Result<File> = runCatching {
        val url = buildbotUrl(coreName) ?: error("no buildbot build for $coreName on ${System.getProperty("os.arch")}")
        val client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(30))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()
        val request = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(TIMEOUT_SECONDS)).GET().build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        if (response.statusCode() != 200) {
            response.body().close()
            error("buildbot answered ${response.statusCode()} for ${coreName}_libretro.so.zip")
        }
        response.body().use { extract(it, coreName, targetDir) }
    }

    fun extract(zip: InputStream, coreName: String, targetDir: File): File {
        require(CORE_NAME.matches(coreName)) { "invalid core name" }
        val fileName = "${coreName}_libretro.so"
        targetDir.mkdirs()
        val partial = File(targetDir, "$fileName.part")
        var found = false
        ZipInputStream(zip).use { stream ->
            var entry = stream.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name == fileName) {
                    check(!found) { "the archive holds $fileName twice" }
                    partial.outputStream().use { stream.copyTo(it) }
                    found = true
                }
                entry = stream.nextEntry
            }
        }
        check(found) { "the archive has no $fileName" }
        val head = partial.inputStream().use { it.readNBytes(ELF_MAGIC.size) }
        if (!head.contentEquals(ELF_MAGIC)) {
            partial.delete()
            error("$fileName in the archive is not a shared library")
        }
        val target = File(targetDir, fileName)
        Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        return target
    }
}
