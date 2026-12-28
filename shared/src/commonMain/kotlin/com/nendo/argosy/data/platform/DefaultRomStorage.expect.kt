package com.nendo.argosy.data.platform

import java.io.File

/**
 * The library folder in use before the user picks one, or null where a pick is required first.
 */
expect fun defaultRomStorageBase(): File?
