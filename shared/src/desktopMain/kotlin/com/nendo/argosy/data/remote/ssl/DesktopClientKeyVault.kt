package com.nendo.argosy.data.remote.ssl

import com.nendo.argosy.di.ApplicationContext
import com.nendo.argosy.platform.PlatformContext
import com.nendo.argosy.platform.filesDir
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Client certificates and their keys in one PKCS#12 file that only the user can read, beside the
 * app's other sign-in data.
 */
@Singleton
class DesktopClientKeyVault internal constructor(private val file: File) : ClientKeyVault {
    @Inject constructor(@ApplicationContext context: PlatformContext) : this(File(context.filesDir, FILE_NAME))

    @Synchronized
    override fun put(alias: String, identity: ClientIdentity) {
        val store = load()
        store.setKeyEntry(alias, identity.privateKey, PROTECTION, identity.chain)
        save(store)
    }

    @Synchronized
    override fun get(alias: String): ClientIdentity? {
        val store = load()
        val key = store.getKey(alias, PROTECTION) as? PrivateKey ?: return null
        val chain = store.getCertificateChain(alias)?.filterIsInstance<X509Certificate>().orEmpty()
        return if (chain.isEmpty()) null else ClientIdentity(key, chain.toTypedArray())
    }

    @Synchronized
    override fun delete(alias: String) {
        val store = load()
        if (!store.containsAlias(alias)) return
        store.deleteEntry(alias)
        save(store)
    }

    private fun load(): KeyStore = KeyStore.getInstance("PKCS12").apply {
        if (file.isFile) file.inputStream().use { load(it, PROTECTION) } else load(null, PROTECTION)
    }

    private fun save(store: KeyStore) {
        file.parentFile.mkdirs()
        val partial = File(file.parentFile, "${file.name}.part")
        Files.deleteIfExists(partial.toPath())
        Files.createFile(partial.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        partial.outputStream().use { store.store(it, PROTECTION) }
        Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private companion object {
        const val FILE_NAME = "client_certificates.p12"
        val PROTECTION = "icebreaker".toCharArray()
    }
}
