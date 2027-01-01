package com.nendo.argosy.data.sync.fixtures

import com.nendo.argosy.data.emulator.OpenSessionGuard
import io.mockk.coEvery
import io.mockk.mockk

fun noOpenSession(): OpenSessionGuard = mockk { coEvery { holdOn(any()) } returns null }
