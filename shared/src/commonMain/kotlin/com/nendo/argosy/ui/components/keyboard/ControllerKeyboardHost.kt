package com.nendo.argosy.ui.components.keyboard

import androidx.compose.ui.platform.LocalViewConfiguration
import com.nendo.argosy.di.sharedEntryPoint
import com.nendo.argosy.platform.PlatformContext as Context
import com.nendo.argosy.platform.startActivity
import com.nendo.argosy.platform.getApplicationInfo
import com.nendo.argosy.platform.getApplicationLabel
import com.nendo.argosy.platform.applicationContext
import com.nendo.argosy.platform.packageName
import com.nendo.argosy.platform.getSystemService
import com.nendo.argosy.platform.getExternalFilesDir
import com.nendo.argosy.platform.externalCacheDir
import com.nendo.argosy.platform.dataDir
import com.nendo.argosy.platform.packageManager
import com.nendo.argosy.platform.getPackageInfo
import com.nendo.argosy.platform.getLaunchIntentForPackage
import com.nendo.argosy.platform.addFlags
import com.nendo.argosy.platform.versionName
import com.nendo.argosy.platform.assets
import com.nendo.argosy.platform.contentResolver
import com.nendo.argosy.platform.getSharedPreferences
import com.nendo.argosy.platform.list
import com.nendo.argosy.platform.open
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getQuantityString
import com.nendo.argosy.platform.getString
import com.nendo.argosy.platform.resources
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.nendo.argosy.platform.LocalPlatformConfiguration as LocalConfiguration
import com.nendo.argosy.platform.get
import com.nendo.argosy.platform.locales
import com.nendo.argosy.platform.orientation
import com.nendo.argosy.platform.screenHeightDp
import com.nendo.argosy.platform.screenWidthDp
import com.nendo.argosy.platform.LocalPlatformContext as LocalContext
import com.nendo.argosy.ui.input.InputHandler
import com.nendo.argosy.ui.input.ModalInputEffect
import com.nendo.argosy.ui.input.ModalPresenceEffect
import kotlinx.coroutines.launch

interface ControllerKeyboardEntryPoint {
    fun keyboardLayouts(): KeyboardLayoutRepository
}

private object KeyboardLayoutMemory {
    var lastLayoutId: String? = null
}

/**
 * Draws and drives the open Argosy keyboard for this surface. Place it last in the surface's root
 * box so the sheet lies above every modal it serves. A surface outside the app's input dispatcher
 * passes [routeInput], which receives the keyboard's handler while it is open and null after.
 */
@Composable
fun ControllerKeyboardHost(routeInput: ((InputHandler?) -> Unit)? = null) {
    val active by ControllerKeyboard.active.collectAsState()
    val current = active ?: return
    DisposableEffect(Unit) {
        onDispose { ControllerKeyboard.reportDockedHeight(0) }
    }
    val request = current.request
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val repository = remember(context) {
        sharedEntryPoint(context)
            .keyboardLayouts()
    }
    val scope = rememberCoroutineScope()
    val clipboard = remember(context) { KeyboardClipboard(context) }
    val doubleTapTimeoutMs = LocalViewConfiguration.current.doubleTapTimeoutMillis
    var engine by remember(request) { mutableStateOf<KeyboardEngine?>(null) }
    var choices by remember(request) { mutableStateOf<List<KeyboardLayoutChoice>>(emptyList()) }

    LaunchedEffect(request) {
        val fallbackTag = configuration.locales[0]?.toLanguageTag() ?: "en"
        val enabled = keyboardLayoutChoices(
            enabledKeyboardLanguageTags(context),
            fallbackTag,
            systemKeyboardAvailable = request.onSystemKeyboard != null
        )
        choices = enabled
        val forced = request.fieldType.requiredLayoutId
        val argosyLayouts = enabled.filter { it.layoutId != SYSTEM_KEYBOARD_CHOICE_ID }
        val choice = forced?.let { id -> enabled.firstOrNull { it.layoutId == id } ?: KeyboardLayoutChoice(id, fallbackTag) }
            ?: argosyLayouts.firstOrNull { it.layoutId == KeyboardLayoutMemory.lastLayoutId }
            ?: argosyLayouts.first()
        val layout = repository.layout(choice.layoutId)
            ?: repository.layout(KeyboardLayout.QWERTY_LAYOUT_ID)
            ?: return@LaunchedEffect
        engine = KeyboardEngine(
            layout = layout,
            session = KeyboardSession(
                label = request.label,
                submitLabel = request.submitLabel,
                languageLabel = languageDisplayName(choice.languageTag),
                initialText = request.initialText,
                placeholder = request.placeholder,
                error = current.props.error,
                fieldType = request.fieldType,
                canSubmit = current.props.canSubmit,
                enabled = current.props.enabled,
                maxLength = request.maxLength
            ),
            doubleTapTimeoutMs = doubleTapTimeoutMs,
            onTextChange = request.onTextChange,
            readClipboard = { clipboard.firstText() }
        )
    }

    val keyboard = engine ?: return

    LaunchedEffect(keyboard, current.props) {
        keyboard.updateSession(current.props.error, current.props.canSubmit, current.props.enabled)
        keyboard.setFocusOutside(current.props.focusOutside)
        current.props.text?.let(keyboard::syncText)
    }

    val cycleLayout: () -> KeyboardFeedback = {
        val layoutId = keyboard.state.value.layoutId
        if (request.fieldType.requiredLayoutId != null || choices.size < 2) {
            KeyboardFeedback.BOUNDARY
        } else {
            val index = choices.indexOfFirst { it.layoutId == layoutId }
            val next = choices[(index + 1).mod(choices.size)]
            if (next.layoutId == SYSTEM_KEYBOARD_CHOICE_ID) {
                request.onSystemKeyboard?.invoke()
                ControllerKeyboard.close(request.owner)
            } else scope.launch {
                repository.layout(next.layoutId)?.let { layout ->
                    KeyboardLayoutMemory.lastLayoutId = next.layoutId
                    keyboard.switchLayout(layout, languageDisplayName(next.languageTag))
                }
            }
            KeyboardFeedback.LAYOUT_REQUESTED
        }
    }
    val onFeedback: (KeyboardFeedback) -> Unit = { feedback ->
        when (feedback) {
            KeyboardFeedback.SUBMITTED -> request.onSubmit()
            KeyboardFeedback.CLOSED -> ControllerKeyboard.dismissActive()
            KeyboardFeedback.LAYOUT_REQUESTED -> cycleLayout()
            else -> Unit
        }
    }
    DisposableEffect(keyboard, clipboard) {
        keyboard.setPasteAvailable(clipboard.holdsText())
        val watch = clipboard.watch { keyboard.setPasteAvailable(clipboard.holdsText()) }
        onDispose { watch.close() }
    }
    DisposableEffect(keyboard) {
        val typing = HardwareTyping(keyboard, onFeedback)
        ControllerKeyboard.attachTyping(typing)
        onDispose { ControllerKeyboard.detachTyping(typing) }
    }
    val handler = remember(keyboard) {
        ControllerKeyboardInputHandler(keyboard, onFeedback, cycleLayout, request.onTopEdge)
    }
    if (routeInput != null) {
        val currentRouteInput by rememberUpdatedState(routeInput)
        DisposableEffect(handler) {
            currentRouteInput(handler)
            onDispose { currentRouteInput(null) }
        }
    } else {
        ModalPresenceEffect()
        ModalInputEffect(active = true, handler = handler)
    }

    val state by keyboard.state.collectAsState()
    ControllerKeyboardSheet(
        state = state,
        placement = KeyboardPlacement.DOCKED,
        onKeyTap = { position -> onFeedback(keyboard.tapKey(position)) },
        onKeyLongPress = { position -> onFeedback(keyboard.longTapKey(position)) },
        onAccentTap = { index -> onFeedback(keyboard.tapAccent(index)) },
        onDismissTap = { ControllerKeyboard.dismissActive() },
        onCaretTap = { index -> keyboard.setCaret(index) },
        onPasteTap = { onFeedback(keyboard.pasteClipboard()) },
        modifier = Modifier.fillMaxSize(),
        accessory = request.accessory
    )
}
