package com.nendo.argosy.data.emulator

import com.nendo.argosy.data.platform.PlatformDefinitions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LaunchedCoreTest {

    private val systems = (PlatformDefinitions.getAll().map { it.slug } + EmulatorRegistry.getRetroArchCorePatterns().keys)
        .distinct()
        .filter { EmulatorRegistry.launchedCore(it, null) != null }

    private fun folder(core: String?) = core?.let(EmulatorRegistry::getRetroArchSaveDirName)

    private fun mismatches(savedFor: (String) -> String?) = systems.mapNotNull { system ->
        val launched = EmulatorRegistry.launchedCore(system, null)
        "$system: launches $launched, saves for ${savedFor(system)}".takeIf { folder(launched) != folder(savedFor(system)) }
    }

    @Test
    fun withNoCoreChosenSavesFollowTheDefaultCore() {
        assertTrue(systems.size > 30, "only ${systems.size} systems checked")
        assertEquals(emptyList(), mismatches { SavePathRegistry.getRetroArchCore(it) })
        assertEquals(emptyList(), mismatches { StatePathRegistry.getRetroArchCore(it) })
    }

    @Test
    fun theCoreRetroArchUsedLastDoesNotMatter() {
        systems.flatMap { system -> EmulatorRegistry.getSelectableCores(system, isBuiltIn = false).map { it.id } }.distinct().forEach { last ->
            assertEquals(emptyList(), mismatches { SavePathRegistry.getRetroArchCore(it, last) }, "last used: $last")
        }
    }

    @Test
    fun aChosenCoreIsTheOneLaunched() {
        systems.forEach { system ->
            EmulatorRegistry.getSelectableCores(system, isBuiltIn = false).forEach { core ->
                assertEquals(core.id, EmulatorRegistry.launchedCore(system, core.id), system)
            }
        }
    }
}
