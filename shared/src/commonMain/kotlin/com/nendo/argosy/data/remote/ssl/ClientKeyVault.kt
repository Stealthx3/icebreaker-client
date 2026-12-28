package com.nendo.argosy.data.remote.ssl

import java.security.PrivateKey
import java.security.cert.X509Certificate


class ClientIdentity(
    val privateKey: PrivateKey,
    val chain: Array<X509Certificate>
) {
    val keyAlgorithm: String get() = privateKey.algorithm
}

interface ClientKeyVault {
    fun put(alias: String, identity: ClientIdentity)
    fun get(alias: String): ClientIdentity?
    fun delete(alias: String)
}
