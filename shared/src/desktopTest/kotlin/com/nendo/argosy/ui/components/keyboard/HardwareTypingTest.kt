package com.nendo.argosy.ui.components.keyboard

import com.nendo.argosy.platform.DesktopPlatformContext
import com.squareup.moshi.Moshi
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking

class HardwareTypingTest {
    private val repository = KeyboardLayoutRepository(
        DesktopPlatformContext(),
        Moshi.Builder().build()
    )
    private val feedback = mutableListOf<KeyboardFeedback>()
    private var text = ""
    private var clipboard = "romm.example.com"

    private fun typing(fieldType: KeyboardFieldType = KeyboardFieldType.URI): HardwareTyping {
        val layout = runBlocking { repository.layout(KeyboardLayout.QWERTY_LAYOUT_ID)!! }
        val engine = KeyboardEngine(
            layout = layout,
            session = KeyboardSession(
                label = "field-label",
                submitLabel = "Go",
                languageLabel = "English",
                initialText = "",
                placeholder = null,
                error = null,
                fieldType = fieldType,
                canSubmit = true,
                enabled = true,
                maxLength = null
            ),
            doubleTapTimeoutMs = 300L,
            onTextChange = { text = it },
            readClipboard = { clipboard }
        )
        return HardwareTyping(engine) { feedback += it }
    }

    @Test
    fun everyKeyboardLayoutIsPackagedOnDesktop() = runBlocking {
        repository.availableIds().forEach { assertNotNull(repository.layout(it), it) }
    }

    @Test
    fun androidAssetsAllLiveInTheSharedModule() {
        assertFalse(File("../app/src/main/assets").exists())
    }

    @Test
    fun aPhysicalKeyboardEditsLikeATextField() {
        val typing = typing()
        "http://10.0.2.2:80:4é".forEach { typing.type(it.toString()) }
        typing.backspace()
        typing.moveCaret(-1)
        typing.backspace()
        typing.caretToStart()
        typing.deleteForward()
        typing.type("h")
        typing.caretToEnd()
        assertEquals("http://10.0.2.2:804", text)
    }

    @Test
    fun pasteSubmitAndCloseReachTheField() {
        val typing = typing()
        typing.paste()
        typing.submit()
        typing.close()
        assertEquals("romm.example.com", text)
        assertEquals(listOf(KeyboardFeedback.SUBMITTED, KeyboardFeedback.CLOSED), feedback.takeLast(2))
    }
}
