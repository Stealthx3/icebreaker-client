package com.nendo.argosy.data.repository

private const val FILES_SHOWN = 3

/**
 * A game with saves in its folder that no version holds, and the names of those files.
 */
data class UncopiedSave(val title: String, val files: List<String>) {
    val fileNames: String get() = files.take(FILES_SHOWN).joinToString() + if (files.size > FILES_SHOWN) " …" else ""
    val label: String get() = if (files.isEmpty()) title else "$title ($fileNames)"
}
