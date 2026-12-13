package com.nendo.argosy.ui.screens.stream

import com.nendo.argosy.platform.PlatformManifest as Manifest
import com.nendo.argosy.platform.SuppressLint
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
import com.nendo.argosy.platform.PlatformIntentType as Intent
import com.nendo.argosy.platform.action
import com.nendo.argosy.platform.data
import com.nendo.argosy.platform.flags
import com.nendo.argosy.platform.putExtra
import com.nendo.argosy.platform.component
import com.nendo.argosy.platform.`package`
import com.nendo.argosy.platform.getStringExtra
import com.nendo.argosy.platform.className
import com.nendo.argosy.platform.PlatformIntent
import com.nendo.argosy.platform.PlatformPackageManagerConstants as PackageManager
import com.nendo.argosy.platform.PlatformUri as Uri
import com.nendo.argosy.platform.authority
import com.nendo.argosy.platform.encodedPath
import com.nendo.argosy.platform.getQueryParameter
import com.nendo.argosy.platform.host
import com.nendo.argosy.platform.lastPathSegment
import com.nendo.argosy.platform.path
import com.nendo.argosy.platform.pathSegments
import com.nendo.argosy.platform.queryParameterNames
import com.nendo.argosy.platform.scheme
import com.nendo.argosy.platform.PlatformUris
import com.nendo.argosy.platform.PlatformBundle as Bundle
import com.nendo.argosy.platform.PlatformSystemClock as SystemClock
import com.nendo.argosy.platform.PlatformKeyEvent as KeyEvent
import com.nendo.argosy.platform.name
import com.nendo.argosy.platform.device
import com.nendo.argosy.platform.deviceId
import com.nendo.argosy.platform.downTime
import com.nendo.argosy.platform.eventTime
import com.nendo.argosy.platform.isFromSource
import com.nendo.argosy.platform.keyCode
import com.nendo.argosy.platform.metaState
import com.nendo.argosy.platform.repeatCount
import com.nendo.argosy.platform.scanCode
import com.nendo.argosy.platform.source
import com.nendo.argosy.core.input.AndroidKeyCodes
import com.nendo.argosy.platform.PlatformMotionEvent as MotionEvent
import com.nendo.argosy.platform.actionMasked
import com.nendo.argosy.platform.getAxisValue
import com.nendo.argosy.core.input.AndroidMotionAxes
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import com.nendo.argosy.platform.PlatformActivityResultContracts as ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.annotation.StringRes
import com.nendo.argosy.platform.PlatformContextCompat as ContextCompat
import com.nendo.argosy.platform.displayId
import androidx.lifecycle.lifecycleScope
import com.nendo.argosy.DualScreenManager
import com.nendo.argosy.DualScreenManagerHolder
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.data.preferences.UserPreferencesRepository
import com.nendo.argosy.data.streaming.StreamEndReason
import com.nendo.argosy.data.streaming.StreamPhase
import com.nendo.argosy.data.streaming.StreamSession
import com.nendo.argosy.data.streaming.StreamSessionManager
import com.nendo.argosy.core.input.ConnectedControllerTracker
import com.nendo.argosy.core.input.ControllerProfiles
import com.nendo.argosy.core.input.HomeKeys
import com.nendo.argosy.core.input.SoundType
import com.nendo.argosy.core.input.forDevice
import com.nendo.argosy.ui.input.ButtonGlyphSwaps
import com.nendo.argosy.ui.input.GamepadEvent
import com.nendo.argosy.ui.input.SoundFeedbackManager
import com.nendo.argosy.ui.input.LocalABIconsSwapped
import com.nendo.argosy.ui.input.LocalSwapStartSelect
import com.nendo.argosy.ui.input.LocalXYIconsSwapped
import com.nendo.argosy.ui.input.buttonGlyphSwaps
import com.nendo.argosy.ui.input.gamepadEventFor
import com.nendo.argosy.ui.theme.ALauncherTheme
import com.nendo.argosy.util.hideSystemBars
import com.nendo.argosy.util.installImmersiveMode
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.coroutines.resume

@AndroidEntryPoint
class StreamPlayerActivity : ComponentActivity() {

    private var languageTag: String = com.nendo.argosy.core.locale.LocaleHelper.SYSTEM_LANGUAGE_TAG

    override fun attachBaseContext(newBase: Context) {
        languageTag = com.nendo.argosy.data.preferences.SessionStateStore(newBase).getAppLanguage()
        super.attachBaseContext(com.nendo.argosy.core.locale.LocaleHelper.wrap(newBase, languageTag))
    }

    override fun applyOverrideConfiguration(overrideConfiguration: android.content.res.Configuration?) {
        super.applyOverrideConfiguration(
            com.nendo.argosy.core.locale.LocaleHelper.overrideConfiguration(overrideConfiguration, languageTag)
        )
    }

    @Inject
    lateinit var sessions: StreamSessionManager

    @Inject
    lateinit var userPreferencesRepository: UserPreferencesRepository

    @Inject
    lateinit var soundFeedbackManager: SoundFeedbackManager

    @Inject
    lateinit var quickPanelOverlay: com.nendo.argosy.ui.quickpanel.QuickPanelOverlay

    @Inject
    lateinit var connectedControllerTracker: ConnectedControllerTracker

    private lateinit var webView: WebView
    private lateinit var overlay: ComposeView
    private val uiState = MutableStateFlow(StreamPlayerUiState())
    private var loadedRoom: String? = null
    private val pad = StreamGamepadBridge()
    private var padInstalled = false
    private var framePacing = false
    private val frameTick = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!framePacing) return
            if (::webView.isInitialized) webView.invalidate()
            android.view.Choreographer.getInstance().postFrameCallback(this)
        }
    }
    private var roomOrigin: String? = null
    @Volatile
    private var controllerProfiles = ControllerProfiles()
    private var glyphSwaps by mutableStateOf(ButtonGlyphSwaps(ab = false, xy = false, startSelect = false))
    private var backHoldJob: Job? = null
    private var backHoldFired = false
    private var noticeJob: Job? = null
    private var revealJob: Job? = null
    private var ownsCompanion = false
    private var pendingPermission: PermissionRequest? = null

    private val forwardedKeyDispatcher: (KeyEvent) -> Boolean = { event -> handleKey(event) }
    private val forwardedMotionDispatcher: (MotionEvent) -> Boolean = { event -> dispatchGenericMotionEvent(event) }

    private val microphoneRequest =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val request = pendingPermission ?: return@registerForActivityResult
            pendingPermission = null
            answer(request, microphoneGranted = granted)
        }

    private val quickActions = object : DualScreenManager.SessionQuickActions {
        override fun quickSave() {
            runControl(StreamControlRow.SAVE_STATE)
        }

        override fun loadState(slotNumber: Int, savedAtMillis: Long) {
            runControl(StreamControlRow.LOAD_STATE)
        }

        override fun screenshot() = Unit

        override fun openCheats() = Unit

        override fun openGameSettings() {
            openControls()
        }

        override fun quit() {
            runControl(StreamControlRow.SAVE_AND_EXIT)
        }
    }

    private val dashboardActions = object : DualScreenManager.StreamDashboardActions {
        override fun nextDisc() {
            runControl(StreamControlRow.NEXT_DISC)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (sessions.session.value == null) {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        installImmersiveMode()
        webView = buildWebView()
        overlay = ComposeView(this).apply {
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            setContent {
                ALauncherTheme {
                    CompositionLocalProvider(
                        LocalABIconsSwapped provides glyphSwaps.ab,
                        LocalXYIconsSwapped provides glyphSwaps.xy,
                        LocalSwapStartSelect provides glyphSwaps.startSelect
                    ) {
                        val state by uiState.collectAsState()
                        StreamPlayerOverlay(
                            state = state,
                            onRow = ::runControl,
                            onCloseControls = ::closeControls,
                            onLeave = ::leaveFromOverlay
                        )
                    }
                }
            }
        }
        setContentView(
            FrameLayout(this).apply {
                addView(webView, FrameLayout.LayoutParams(MATCH, MATCH))
                addView(this@StreamPlayerActivity.overlay, FrameLayout.LayoutParams(MATCH, MATCH))
            }
        )
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (uiState.value.controlsOpen) dismissControls() else openControls()
            }
        })
        sessions.attachTask(taskId)
        observeSession()
        observeOverlay()
        readButtonSwaps()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(): WebView = WebView(this).apply {
        WebView.setWebContentsDebuggingEnabled(com.nendo.argosy.config.AppBuildConfig.DEBUG)
        setBackgroundColor(com.nendo.argosy.platform.PlatformColor.BLACK)
        isFocusable = true
        isFocusableInTouchMode = true
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                if (url == null || originOf(PlatformUris.parse(url)) != roomOrigin) return
                view.evaluateJavascript(StreamGamepadBridge.INSTALL_SCRIPT, null)
                view.evaluateJavascript(StreamPageScripts.HIDE_CHROME, null)
                padInstalled = true
                pushPad()
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                onPagePermission(request)
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                if (pendingPermission === request) pendingPermission = null
            }
        }
    }

    private fun onPagePermission(request: PermissionRequest) {
        if (request.origin?.let(::originOf) != roomOrigin) {
            request.deny()
            return
        }
        val wantsMicrophone = PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources
        val held = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (wantsMicrophone && !held) {
            pendingPermission?.deny()
            pendingPermission = request
            microphoneRequest.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        answer(request, microphoneGranted = held)
    }

    private fun answer(request: PermissionRequest, microphoneGranted: Boolean) {
        val grantable = request.resources.filter { resource ->
            resource == PermissionRequest.RESOURCE_AUDIO_CAPTURE && microphoneGranted
        }
        if (grantable.isEmpty()) request.deny() else request.grant(grantable.toTypedArray())
    }

    private fun observeSession() {
        lifecycleScope.launch {
            sessions.session.collect { session ->
                if (session == null) {
                    finish()
                    return@collect
                }
                applySession(session)
            }
        }
    }

    private fun applySession(session: StreamSession) {
        val room = session.roomUrl
        val newRoom = session.phase == StreamPhase.PLAYING && room != null && room != loadedRoom
        uiState.update {
            val revealed = it.pageRevealed && !newRoom
            val stage = StreamPlayerUiState.stageOf(session.phase, revealed)
            it.copy(
                title = session.target.title,
                containerLabel = session.target.containerLabel,
                stage = stage,
                preparing = session.extractionPhase != null,
                launchFailed = session.endReason == StreamEndReason.LAUNCH_FAILED,
                pageRevealed = revealed,
                rows = StreamPlayerUiState.rowsFor(session),
                controlsOpen = it.controlsOpen && stage == StreamPlayerStage.PLAYING
            )
        }
        if (newRoom && room != null) {
            loadedRoom = room
            roomOrigin = originOf(PlatformUris.parse(room))
            padInstalled = false
            webView.loadUrl(room)
            awaitFirstFrame()
        }
        if (session.phase == StreamPhase.ENDED && session.endReason in CLOSING_REASONS) {
            sessions.clearEnded()
            return
        }
        if (ownsCompanion) publishControls(session)
    }

    private fun awaitFirstFrame() {
        revealJob?.cancel()
        val loadStartedAt = SystemClock.elapsedRealtime()
        revealJob = lifecycleScope.launch {
            var videoSince: Long? = null
            while (true) {
                delay(StreamPageReveal.POLL_MS)
                val drawing = withTimeoutOrNull(StreamPageReveal.POLL_MS) { webView.evaluate(StreamPageScripts.PROBE) }
                val now = SystemClock.elapsedRealtime()
                if (videoSince == null && drawing == PROBE_DRAWING) videoSince = now
                if (StreamPageReveal.shouldReveal(loadStartedAt, videoSince, now)) break
            }
            webView.evaluateJavascript(StreamPageScripts.HIDE_CHROME, null)
            revealPage()
        }
    }

    private fun revealPage() {
        val phase = sessions.session.value?.phase ?: return
        uiState.update {
            it.copy(pageRevealed = true, stage = StreamPlayerUiState.stageOf(phase, pageRevealed = true))
        }
    }

    private suspend fun WebView.evaluate(script: String): String? = suspendCancellableCoroutine { continuation ->
        evaluateJavascript(script) { result -> continuation.resume(result) }
    }

    private fun observeOverlay() {
        lifecycleScope.launch {
            uiState.map { it.capturesInput }.distinctUntilChanged().collect { captures ->
                overlay.visibility = if (captures) View.VISIBLE else View.GONE
                if (!captures) webView.requestFocus()
            }
        }
    }

    private fun readButtonSwaps() {
        lifecycleScope.launch {
            userPreferencesRepository.preferences
                .combine(connectedControllerTracker.activePad) { prefs, activePad -> prefs to activePad }
                .collectLatest { (prefs, activePad) ->
                    controllerProfiles = prefs.controllerProfiles
                    glyphSwaps = prefs.buttonGlyphSwaps(activePad)
                }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        sessions.onPlayerShown()
        claimCompanion()
        if (!framePacing) {
            framePacing = true
            android.view.Choreographer.getInstance().postFrameCallback(frameTick)
        }
    }

    override fun onResume() {
        super.onResume()
        window.hideSystemBars()
        if (::webView.isInitialized) webView.onResume()
    }

    override fun onPause() {
        if (::webView.isInitialized) webView.onPause()
        super.onPause()
    }

    override fun onStop() {
        framePacing = false
        android.view.Choreographer.getInstance().removeFrameCallback(frameTick)
        backHoldJob?.cancel()
        backHoldJob = null
        if (!isChangingConfigurations && !isFinishing) sessions.onPlayerHidden()
        releaseCompanion()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.hideSystemBars()
    }

    override fun onDestroy() {
        quickPanelOverlay.hideNow()
        val dsm = DualScreenManagerHolder.instance
        if (dsm != null) {
            if (dsm.emulatorKeyDispatcher === forwardedKeyDispatcher) dsm.emulatorKeyDispatcher = null
            if (dsm.emulatorMotionDispatcher === forwardedMotionDispatcher) dsm.emulatorMotionDispatcher = null
        }
        pendingPermission?.deny()
        pendingPermission = null
        revealJob?.cancel()
        revealJob = null
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }

    private fun claimCompanion() {
        val dsm = DualScreenManagerHolder.instance ?: return
        dsm.emulatorKeyDispatcher = forwardedKeyDispatcher
        dsm.emulatorMotionDispatcher = forwardedMotionDispatcher
        val session = sessions.session.value?.takeIf { it.phase != StreamPhase.ENDED } ?: return
        if (ownsCompanion) return
        window.decorView.display?.displayId?.let(dsm::setEmulatorDisplay)
        if (session.isHost) {
            dsm.sessionQuickActions = quickActions
            dsm.streamDashboardActions = dashboardActions
        }
        dsm.onSessionChanged(session.target.gameId)
        ownsCompanion = true
        publishControls(session)
    }

    private fun releaseCompanion() {
        if (!ownsCompanion) return
        ownsCompanion = false
        val dsm = DualScreenManagerHolder.instance ?: return
        if (dsm.sessionQuickActions === quickActions) dsm.sessionQuickActions = null
        if (dsm.streamDashboardActions === dashboardActions) dsm.streamDashboardActions = null
        dsm.onSessionChanged(-1L)
    }

    private fun publishControls(session: StreamSession) {
        val dsm = DualScreenManagerHolder.instance ?: return
        if (dsm.sessionQuickActions !== quickActions) return
        dsm.updateSessionControls(StreamPlayerUiState.sessionControlsFor(session))
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val dsm = DualScreenManagerHolder.instance
        val claimed = dsm == null || dsm.claimInput(event)
        if (!claimed) return true
        connectedControllerTracker.noteInput(event)
        return handleKey(event)
    }

    @SuppressLint("RestrictedApi")
    private fun handleKey(event: KeyEvent): Boolean {
        if (HomeKeys.isHome(event) || event.keyCode in SYSTEM_KEYS) return super.dispatchKeyEvent(event)
        if (quickPanelOverlay.isOpen.value) return true
        if (event.keyCode == AndroidKeyCodes.KEYCODE_BACK && !uiState.value.capturesInput) return onBackKey(event)
        if (uiState.value.capturesInput) {
            if (event.action == AndroidKeyCodes.ACTION_DOWN && event.repeatCount == 0) {
                controllerProfiles.forDevice(event.deviceId).gamepadEventFor(event.keyCode)?.let(::routeOverlay)
            }
            return true
        }
        val pressed = event.action == AndroidKeyCodes.ACTION_DOWN
        if ((pressed || event.action == AndroidKeyCodes.ACTION_UP) && pad.onKey(event.keyCode, pressed)) {
            pushPad()
            return true
        }
        webView.dispatchKeyEvent(event)
        return true
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (quickPanelOverlay.isOpen.value) return true
        if (uiState.value.capturesInput) return false
        val fromPad = event.isFromSource(android.view.InputDevice.SOURCE_JOYSTICK) ||
            event.isFromSource(android.view.InputDevice.SOURCE_GAMEPAD)
        if (fromPad && event.action == AndroidMotionAxes.ACTION_MOVE) {
            pad.onMotion { axis -> event.getAxisValue(axis) }
            pushPad()
            return true
        }
        webView.dispatchGenericMotionEvent(event)
        return true
    }

    private fun pushPad() {
        if (padInstalled && ::webView.isInitialized) webView.evaluateJavascript(pad.script(), null)
    }

    private fun onBackKey(event: KeyEvent): Boolean {
        when (event.action) {
            AndroidKeyCodes.ACTION_DOWN -> if (event.repeatCount == 0) {
                backHoldJob?.cancel()
                backHoldFired = false
                backHoldJob = lifecycleScope.launch {
                    delay(BACK_HOLD_MS)
                    backHoldFired = true
                    onBackHeld()
                }
            }
            AndroidKeyCodes.ACTION_UP -> {
                val job = backHoldJob ?: return true
                job.cancel()
                backHoldJob = null
                if (!backHoldFired) openControls()
            }
        }
        return true
    }

    private fun onBackHeld() {
        if (uiState.value.capturesInput) return
        val displayId = (if (com.nendo.argosy.platform.PlatformBuild.VERSION.SDK_INT >= com.nendo.argosy.platform.PlatformBuild.VERSION_CODES.R) display else null)
            ?.displayId ?: com.nendo.argosy.platform.DEFAULT_DISPLAY
        if (!quickPanelOverlay.show(displayId, resultOwner = this)) openControls()
    }

    private fun routeOverlay(event: GamepadEvent) {
        val state = uiState.value
        if (state.stage != StreamPlayerStage.PLAYING) {
            if (event == GamepadEvent.Confirm || event == GamepadEvent.Back) leaveFromOverlay()
            return
        }
        when (event) {
            GamepadEvent.Up -> moveControlsFocus(-1)
            GamepadEvent.Down -> moveControlsFocus(1)
            GamepadEvent.Confirm -> state.focusedRow?.let { row ->
                soundFeedbackManager.play(SoundType.SELECT)
                runControl(row)
            }
            GamepadEvent.Back -> dismissControls()
            else -> Unit
        }
    }

    private fun moveControlsFocus(delta: Int) {
        if (uiState.value.rows.isEmpty()) return
        uiState.update { state ->
            state.copy(controlsFocusIndex = (state.controlsFocusIndex + delta).mod(state.rows.size))
        }
        soundFeedbackManager.play(SoundType.NAVIGATE)
    }

    private fun openControls() {
        if (uiState.value.stage != StreamPlayerStage.PLAYING) return
        uiState.update { it.copy(controlsOpen = true, controlsFocusIndex = 0, notice = null) }
        soundFeedbackManager.play(SoundType.OPEN_MODAL)
    }

    private fun closeControls() {
        uiState.update { it.copy(controlsOpen = false, notice = null) }
    }

    private fun dismissControls() {
        closeControls()
        soundFeedbackManager.play(SoundType.CLOSE_MODAL)
    }

    private fun runControl(row: StreamControlRow) {
        when (row) {
            StreamControlRow.RESUME -> closeControls()
            StreamControlRow.SAVE_AND_EXIT -> {
                closeControls()
                sessions.saveAndExit()
            }
            StreamControlRow.LEAVE -> {
                closeControls()
                sessions.leave()
            }
            StreamControlRow.SAVE_STATE -> control(R.string.stream_controls_notice_state_saved) { sessions.saveState() }
            StreamControlRow.LOAD_STATE -> control(R.string.stream_controls_notice_state_loaded) { sessions.loadState() }
            StreamControlRow.NEXT_DISC -> control(R.string.stream_controls_notice_disc_swapped) { sessions.nextDisc() }
        }
    }

    private fun control(@StringRes doneNotice: Int, block: suspend () -> Boolean) {
        noticeJob?.cancel()
        noticeJob = lifecycleScope.launch {
            val done = block()
            val notice = if (done) doneNotice else R.string.stream_controls_notice_failed
            uiState.update { it.copy(notice = notice) }
            delay(NOTICE_MS)
            uiState.update { it.copy(notice = null) }
        }
    }

    private fun leaveFromOverlay() {
        val session = sessions.session.value
        if (session == null || session.phase == StreamPhase.ENDED) {
            sessions.clearEnded()
            finish()
            return
        }
        sessions.leave()
    }

    private fun originOf(uri: Uri): String? {
        val scheme = uri.scheme ?: return null
        val authority = uri.authority ?: return null
        return "$scheme://$authority"
    }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val BACK_HOLD_MS = 500L
        private const val NOTICE_MS = 2_500L
        private const val PROBE_DRAWING = "true"
        private val SYSTEM_KEYS = setOf(
            AndroidKeyCodes.KEYCODE_VOLUME_UP,
            AndroidKeyCodes.KEYCODE_VOLUME_DOWN,
            AndroidKeyCodes.KEYCODE_VOLUME_MUTE,
            AndroidKeyCodes.KEYCODE_POWER,
            AndroidKeyCodes.KEYCODE_APP_SWITCH
        )
        private val CLOSING_REASONS = setOf(
            StreamEndReason.SAVED_AND_EXITED,
            StreamEndReason.GRACE_EXPIRED,
            StreamEndReason.LEFT
        )

        /**
         * Opens the stream window, or raises the one already open. [options] is the placement
         * the built-in emulator's launch resolves.
         */
        fun start(context: Context, options: Bundle?) {
            context.startActivity(
                Intent(context, StreamPlayerActivity::class.java).addFlags(
                    PlatformIntent.FLAG_ACTIVITY_NEW_TASK or PlatformIntent.FLAG_ACTIVITY_SINGLE_TOP
                ),
                options
            )
        }
    }
}
