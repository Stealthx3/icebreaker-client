package com.nendo.argosy.data.remote.ssl

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DesktopClientKeyVault @Inject constructor() : ClientKeyVault {
    private val identities = ConcurrentHashMap<String, ClientIdentity>()

    override fun put(alias: String, identity: ClientIdentity) {
        identities[alias] = identity
    }

    override fun get(alias: String): ClientIdentity? = identities[alias]

    override fun delete(alias: String) {
        identities.remove(alias)
    }
}
