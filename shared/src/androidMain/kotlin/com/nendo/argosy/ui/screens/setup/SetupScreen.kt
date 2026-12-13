package com.nendo.argosy.ui.screens.setup

import android.app.role.RoleManager
import com.nendo.argosy.platform.PlatformActivityNotFoundException as ActivityNotFoundException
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
import com.nendo.argosy.platform.PlatformBuild as Build
import com.nendo.argosy.platform.PlatformSettings as Settings
import com.nendo.argosy.platform.rememberLauncherForActivityResult
import com.nendo.argosy.platform.PlatformActivityResultContracts as ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.nendo.argosy.platform.LocalPlatformContext as LocalContext
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getQuantityString
import com.nendo.argosy.platform.getString
import com.nendo.argosy.platform.resources
import com.nendo.argosy.res.stringResource
import com.nendo.argosy.di.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nendo.argosy.DualScreenManagerHolder
import com.nendo.argosy.ui.components.FooterBar
import com.nendo.argosy.ui.dualscreen.PresentOnCompanion
import com.nendo.argosy.ui.dualscreen.PresentationSlot
import com.nendo.argosy.ui.dualscreen.SlotOwner
import com.nendo.argosy.ui.dualscreen.selectSwapModeState
import com.nendo.argosy.ui.screens.setup.components.currentGlyphSwaps
import com.nendo.argosy.ui.components.InputButton
import com.nendo.argosy.ui.components.permissions.rememberPermissionGrantLauncher
import com.nendo.argosy.ui.filebrowser.FileBrowserMode
import com.nendo.argosy.ui.filebrowser.FileBrowserScreen
import com.nendo.argosy.ui.filebrowser.FileFilter
import com.nendo.argosy.ui.input.ModalInputEffect
import com.nendo.argosy.ui.screens.common.ClientCertPasswordModal
import com.nendo.argosy.ui.input.LocalInputDispatcher
import com.nendo.argosy.ui.navigation.Screen
import com.nendo.argosy.ui.screens.setup.components.SetupAction
import com.nendo.argosy.ui.screens.setup.components.SetupStepBody
import com.nendo.argosy.ui.screens.setup.components.SetupStepScaffold
import com.nendo.argosy.util.Logger
import com.nendo.argosy.ui.theme.generated.ComponentDefaults
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

private enum class SetupPicker { ROM_FOLDER, COVER_FOLDER, CERTIFICATE, CLIENT_CERTIFICATE }

@Composable
fun SetupScreen(
    onComplete: () -> Unit,
    viewModel: SetupViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    var picker by remember { mutableStateOf<SetupPicker?>(null) }
    val currentOnComplete by rememberUpdatedState(onComplete)

    val grant = rememberPermissionGrantLauncher(
        grantFor = viewModel::grantFor,
        onRootGrant = viewModel::grantOnRoot,
        onPrivilegedEnable = {},
        onResult = viewModel::refreshAccess
    )
    val homeRole = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        viewModel.onHomeRoleReturned()
    }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is SetupEffect.Grant -> grant(effect.permission)
                SetupEffect.PickRomFolder -> picker = SetupPicker.ROM_FOLDER
                SetupEffect.PickCoverFolder -> picker = SetupPicker.COVER_FOLDER
                SetupEffect.PickCertificate -> picker = SetupPicker.CERTIFICATE
                SetupEffect.PickClientCertificate -> picker = SetupPicker.CLIENT_CERTIFICATE
                is SetupEffect.OpenBrowser -> context.openInBrowser(effect.url)
                SetupEffect.RequestHomeRole -> homeRoleRequest(context)?.let { homeRole.launch(it) }
                SetupEffect.Finish -> currentOnComplete()
            }
        }
    }

    val inputDispatcher = LocalInputDispatcher.current
    val inputHandler = remember(viewModel) { viewModel.createInputHandler() }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, inputHandler) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                inputDispatcher.subscribeView(inputHandler, forRoute = Screen.FirstRun.route)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        inputDispatcher.subscribeView(inputHandler, forRoute = Screen.FirstRun.route)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }
    LaunchedEffect(state.loaded, state.page, state.focused) { viewModel.recordPosition() }
    LaunchedEffect(state.page, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(ComponentDefaults.Setup.permissionRecheckMs.toLong())
                viewModel.recheckPage()
            }
        }
    }
    val isTv = remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) }

    val goBack: (() -> Unit)? = if (state.page == SetupPage.WELCOME) null else ({ viewModel.back() })
    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (state.loaded) {
                SetupStepScaffold(
                    page = state.page,
                    direction = state.direction,
                    rail = railFor(state.page, state.plan),
                    pageTitle = leadFor(state).title,
                    onBack = goBack,
                    isTv = isTv,
                ) { page ->
                    SetupPageContent(state = state.copy(page = page), viewModel = viewModel)
                }
            }
        }
        val swapMode = selectSwapModeState()
        val testingButtons = state.page == SetupPage.BUTTON_CHECK && state.buttonCheck.testing
        if (state.page != SetupPage.PLATFORMS && !testingButtons && swapMode != null && setupSwapAllowed(state)) {
            FooterBar(
                hints = listOf(InputButton.SELECT to stringResource(setupSwapFooterLabel(swapMode))),
                onHintClick = { if (it == InputButton.SELECT) DualScreenManagerHolder.instance?.swapRoles() }
            )
        }
    }

    if (state.loaded) {
        val swaps = currentGlyphSwaps()
        PresentOnCompanion(
            owner = SlotOwner.of(SETUP_SLOT_OWNER, viewModel),
            slot = PresentationSlot.Setup(companionFor(state, swaps))
        )
    }

    SetupKeyboards(state = state, viewModel = viewModel)

    picker?.let { shown ->
        FileBrowserScreen(
            mode = when (shown) {
                SetupPicker.CERTIFICATE, SetupPicker.CLIENT_CERTIFICATE -> FileBrowserMode.FILE_SELECTION
                SetupPicker.ROM_FOLDER, SetupPicker.COVER_FOLDER -> FileBrowserMode.FOLDER_SELECTION
            },
            fileFilter = when (shown) {
                SetupPicker.CERTIFICATE -> FileFilter.CERTIFICATE
                SetupPicker.CLIENT_CERTIFICATE -> FileFilter.CLIENT_CERTIFICATE
                SetupPicker.ROM_FOLDER, SetupPicker.COVER_FOLDER -> null
            },
            initialPath = when (shown) {
                SetupPicker.ROM_FOLDER -> state.folders.customPath
                SetupPicker.COVER_FOLDER -> state.folders.publicCoverPath
                SetupPicker.CERTIFICATE, SetupPicker.CLIENT_CERTIFICATE -> null
            },
            onPathSelected = { path ->
                picker = null
                when (shown) {
                    SetupPicker.ROM_FOLDER -> viewModel.onRomFolderPicked(path)
                    SetupPicker.COVER_FOLDER -> viewModel.onCoverFolderPicked(path)
                    SetupPicker.CERTIFICATE -> viewModel.onCertificatePicked(path)
                    SetupPicker.CLIENT_CERTIFICATE -> viewModel.onClientCertificatePicked(path)
                }
            },
            onDismiss = { picker = null }
        )
    }

    state.signIn.clientCert.passwordEntry?.let { entry ->
        ClientCertPasswordModal(
            entry = entry,
            onDraftChange = viewModel::setClientCertPassword,
            onSubmit = viewModel::submitClientCertPassword,
            onDismiss = viewModel::closeClientCertPassword
        )
        ModalInputEffect(active = true, handler = viewModel.clientCertPasswordInput)
    }
}

@Composable
private fun SetupPageContent(state: SetupUiState, viewModel: SetupViewModel) {
    when (state.page) {
        SetupPage.WELCOME -> WelcomePage(state = state, onStart = { viewModel.tap(SetupTarget.Action(SetupActionId.PRIMARY)) })
        SetupPage.LIBRARY -> LibraryPage(state = state, viewModel = viewModel)
        SetupPage.METADATA_PROVIDERS -> MetadataProvidersPage(state = state, viewModel = viewModel)
        SetupPage.PERMISSIONS -> PermissionsPage(state = state, viewModel = viewModel)
        SetupPage.ACCESSIBILITY -> AccessibilityPage(state = state, viewModel = viewModel)
        SetupPage.FOLDERS -> FoldersPage(state = state, viewModel = viewModel)
        SetupPage.SAVE_SYNC -> SaveSyncPage(state = state, viewModel = viewModel)
        SetupPage.PLATFORMS -> PlatformsPage(state = state, viewModel = viewModel)
        SetupPage.DEFAULT_HOME -> DefaultHomePage(state = state, viewModel = viewModel)
        SetupPage.SCREENS -> ScreensPage(state = state, viewModel = viewModel)
        SetupPage.CONTROLLER -> ControllerPage(state = state, viewModel = viewModel)
        SetupPage.BUTTON_CHECK -> ButtonCheckPage(state = state, viewModel = viewModel)
        SetupPage.THEME -> ThemePage(state = state, viewModel = viewModel)
        SetupPage.HOME_LAYOUT -> HomeLayoutPage(state = state, viewModel = viewModel)
        SetupPage.LIBRARY_LOOK -> LibraryLookPage(state = state, viewModel = viewModel)
        SetupPage.DONE -> DonePage(state = state, viewModel = viewModel)
    }
}

@Composable
internal fun SetupPageBody(
    state: SetupUiState,
    viewModel: SetupViewModel,
    context: (@Composable () -> Unit)? = null,
    leadTrailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val contextOnCompanion = setupShownOnCompanion()
    val focus = focusedTarget(state)
    val specs = actionsFor(state)
    SetupStepBody(
        lead = leadFor(state),
        actions = specs.map {
            SetupAction(
                label = it.label,
                primary = it.primary,
                focused = focus == SetupTarget.Action(it.id),
                hiddenWhenDocked = it.hiddenWhenDocked,
                labelCount = it.labelCount,
                labelArg = it.labelArg,
            )
        },
        onAction = { index -> specs.getOrNull(index)?.let { viewModel.tap(SetupTarget.Action(it.id)) } },
        contextOnCompanion = contextOnCompanion,
        context = context,
        leadTrailing = leadTrailing,
        content = content,
    )
}

@Composable
internal fun setupShownOnCompanion(): Boolean =
    DualScreenManagerHolder.instance?.presentationShowsHints?.collectAsState()?.value == true

private fun homeRoleRequest(context: Context): Intent? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val roles = context.getSystemService(RoleManager::class.java)
        if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME)) {
            return roles.createRequestRoleIntent(RoleManager.ROLE_HOME)
        }
    }
    return Intent(Settings.ACTION_HOME_SETTINGS).takeIf { it.resolveActivity(context.packageManager) != null }
}

private fun Context.openInBrowser(url: String) {
    try {
        startActivity(Intent(PlatformIntent.ACTION_VIEW, PlatformUris.parse(url)).addFlags(PlatformIntent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Logger.warn(TAG, "Sign-in page did not open", e)
    }
}

private const val TAG = "SetupScreen"
private const val SETUP_SLOT_OWNER = "setup"
