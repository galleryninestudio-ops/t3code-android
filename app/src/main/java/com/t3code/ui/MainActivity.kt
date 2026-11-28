package com.t3code.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.webkit.ValueCallback
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.t3code.cli.CliCatalogManager
import com.t3code.cli.HeadlessPtyMediator
import com.t3code.cli.SecretStore
import com.t3code.diagnostics.DoctorChecks
import com.t3code.diagnostics.DoctorResult
import com.t3code.diagnostics.LogStore
import com.t3code.rootfs.BootstrapSource
import com.t3code.rootfs.InstallerState
import com.t3code.rootfs.RootfsProvisioner
import com.t3code.supervisor.DaemonSupervisor
import com.t3code.supervisor.ServerStatus
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var logStore: LogStore
    private lateinit var secretStore: SecretStore
    private lateinit var provisioner: RootfsProvisioner
    private lateinit var supervisor: DaemonSupervisor
    private lateinit var cliManager: CliCatalogManager
    private lateinit var ptyMediator: HeadlessPtyMediator
    private lateinit var safBridge: WorkspaceSafBridge

    private var pendingFileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingExportProjectName: String? = null
    private var openTabOverride = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(T3Colors.Background.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(T3Colors.Screen.toArgb()),
        )
        logStore = LogStore(applicationContext)
        secretStore = SecretStore.create(applicationContext)
        provisioner = RootfsProvisioner(applicationContext, logStore)
        supervisor = DaemonSupervisor(applicationContext, logStore, secretStore)
        cliManager = CliCatalogManager(applicationContext, logStore)
        ptyMediator = HeadlessPtyMediator(
            context = applicationContext,
            logStore = logStore,
            onOAuthUrl = { url -> supervisor.openExternalUrl(url) },
            secretsProvider = { supervisor.activeSecretsForRedaction() },
        )
        safBridge = WorkspaceSafBridge(applicationContext, logStore)

        requestNotificationPermissionIfNeeded()
        handleIntent(intent)

        setContent {
            T3CodeTheme {
                val scope = rememberCoroutineScope()
                val installerState by provisioner.state.collectAsState()
                val serverStatus by supervisor.status.collectAsState()
                val streams by logStore.streams.collectAsState()
                val staleLocks by supervisor.staleGitLocks.collectAsState()
                val phantomKill by supervisor.phantomKillDetected.collectAsState()
                val pendingPrompt by ptyMediator.pendingPrompt.collectAsState()
                val pendingDeviceCode by ptyMediator.pendingDeviceCode.collectAsState()

                var selectedTab by remember { mutableStateOf("workspace") }
                var showSetupDiagnostics by remember { mutableStateOf(false) }
                var doctorResult by remember { mutableStateOf<DoctorResult?>(null) }
                var providers by remember { mutableStateOf(secretStore.listProviders()) }
                var installedToolchains by remember { mutableStateOf(cliManager.loadToolchainManifest()) }
                val catalog = remember { cliManager.loadCatalog() }

                LaunchedEffect(openTabOverride.value) {
                    openTabOverride.value?.let {
                        selectedTab = it
                        openTabOverride.value = null
                    }
                }

                LaunchedEffect(Unit) {
                    if (provisioner.isInstalled()) {
                        supervisor.start()
                    }
                }

                LaunchedEffect(installerState) {
                    if (installerState is InstallerState.Ready) {
                        supervisor.start()
                    }
                }

                val zipRestoreLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.GetContent()
                ) { uri ->
                    if (uri != null) {
                        scope.launch { provisioner.install(BootstrapSource.LocalZipUri(uri)) }
                    }
                }

                val webFileChooserLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.GetMultipleContents()
                ) { uris ->
                    pendingFileChooserCallback?.onReceiveValue(uris.toTypedArray())
                    pendingFileChooserCallback = null
                }

                val folderImportLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocumentTree()
                ) { uri ->
                    if (uri != null) {
                        val res = safBridge.importFolder(uri)
                        Toast.makeText(
                            this,
                            res.fold(
                                onSuccess = { "Imported to ${it.name}" },
                                onFailure = { "Import failed: ${it.message}" },
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }

                val workspaceExportLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/zip")
                ) { uri ->
                    val project = pendingExportProjectName
                    pendingExportProjectName = null
                    if (uri != null && project != null) {
                        safBridge.exportWorkspaceZip(project, uri)
                    }
                }

                if (!provisioner.isInstalled() && installerState !is InstallerState.Ready) {
                    if (showSetupDiagnostics) {
                        InstallerDiagnosticsSheet(
                            streams = streams,
                            doctorResult = doctorResult,
                            staleGitLocks = staleLocks,
                            phantomKillDetected = phantomKill,
                            pendingPrompt = pendingPrompt,
                            pendingDeviceCode = pendingDeviceCode,
                            onRunDoctor = {
                                val checks = DoctorChecks(applicationContext, logStore)
                                doctorResult = checks.verifyCoreRuntime()
                            },
                            onExportDiagnosticZip = {
                                val zip = DoctorChecks(applicationContext, logStore).exportDiagnosticZip(
                                    supervisor.activeSecretsForRedaction(),
                                    null,
                                )
                                val uri = FileProvider.getUriForFile(
                                    this@MainActivity,
                                    "$packageName.fileprovider",
                                    zip,
                                )
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/zip"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                startActivity(Intent.createChooser(share, "Share Diagnostic Bundle"))
                            },
                            onRepairRuntime = {
                                scope.launch { provisioner.install(BootstrapSource.MinimalTermuxBootstrap()) }
                            },
                            onConfirmCleanLocks = { supervisor.confirmDeleteStaleGitLocks() },
                            onDismissLocks = { supervisor.dismissStaleGitLocks() },
                            onSubmitPrompt = { input -> ptyMediator.submitStdin(input) },
                            onCopyDeviceCode = { code, url ->
                                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("device-code", code))
                                if (!url.isNullOrBlank()) supervisor.openExternalUrl(url)
                                ptyMediator.dismissDeviceCode()
                            },
                            onDismissDeviceCode = { ptyMediator.dismissDeviceCode() },
                            onBack = { showSetupDiagnostics = false },
                        )
                    } else {
                        OnboardingScreen(
                            installerState = installerState,
                            hasDiskSpace = provisioner.hasSufficientDiskSpace(),
                            onInstall = { src -> scope.launch { provisioner.install(src) } },
                            onPickZipBackup = { zipRestoreLauncher.launch("application/zip") },
                            onRequestBatteryExemption = { requestIgnoreBatteryOptimizations() },
                            onOpenDiagnostics = { showSetupDiagnostics = true },
                        )
                    }
                } else {
                    val navItemColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = T3Colors.Foreground,
                        selectedTextColor = T3Colors.Foreground,
                        indicatorColor = T3Colors.CardElevated,
                        unselectedIconColor = T3Colors.ForegroundSubtle,
                        unselectedTextColor = T3Colors.ForegroundSubtle,
                    )
                    Scaffold(
                        containerColor = T3Colors.Background,
                        contentColor = T3Colors.Foreground,
                        bottomBar = {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(T3Colors.Screen)
                                    .navigationBarsPadding(),
                            ) {
                                HorizontalDivider(thickness = 1.dp, color = T3Colors.BorderCard)
                                NavigationBar(
                                    containerColor = T3Colors.Screen,
                                    contentColor = T3Colors.Foreground,
                                    tonalElevation = 0.dp,
                                    modifier = Modifier.height(56.dp),
                                ) {
                                    NavigationBarItem(
                                        selected = selectedTab == "workspace",
                                        onClick = { selectedTab = "workspace" },
                                        icon = { Icon(Icons.Default.Code, contentDescription = null) },
                                        label = { Text("T3 Code", fontSize = 11.sp) },
                                        colors = navItemColors,
                                    )
                                    NavigationBarItem(
                                        selected = selectedTab == "agents",
                                        onClick = { selectedTab = "agents" },
                                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                        label = { Text("Agents", fontSize = 11.sp) },
                                        colors = navItemColors,
                                    )
                                    NavigationBarItem(
                                        selected = selectedTab == "diagnostics",
                                        onClick = { selectedTab = "diagnostics" },
                                        icon = { Icon(Icons.Default.Build, contentDescription = null) },
                                        label = { Text("System", fontSize = 11.sp) },
                                        colors = navItemColors,
                                    )
                                }
                            }
                        }
                    ) { innerPadding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .padding(innerPadding)
                                .imePadding(),
                        ) {
                            when (selectedTab) {
                                "workspace" -> {
                                    val running = serverStatus as? ServerStatus.Running
                                    T3WebViewScreen(
                                        serverUrl = running?.baseUrl.orEmpty(),
                                        serverPort = running?.serverPort ?: 0,
                                        logStore = logStore,
                                        onOpenExternalUrl = { url -> supervisor.openExternalUrl(url) },
                                        onFileChooser = { cb ->
                                            pendingFileChooserCallback = cb
                                            webFileChooserLauncher.launch("*/*")
                                        },
                                        onImportFolderRequest = { folderImportLauncher.launch(null) },
                                        onExportWorkspaceRequest = { proj ->
                                            pendingExportProjectName = proj
                                            workspaceExportLauncher.launch("$proj.zip")
                                        },
                                        serverStatus = serverStatus,
                                        recentLogs = streams["server"].orEmpty(),
                                        onRetryStart = { supervisor.start() },
                                        onOpenDiagnostics = { selectedTab = "diagnostics" },
                                    )
                                }
                                "agents" -> {
                                    AgentsProvidersScreen(
                                        catalog = catalog,
                                        installed = installedToolchains,
                                        providers = providers,
                                        onInstallAgent = { entry ->
                                            scope.launch {
                                                cliManager.installOrUpdate(entry, ptyMediator)
                                                installedToolchains = cliManager.loadToolchainManifest()
                                            }
                                        },
                                        onRollbackAgent = { id ->
                                            cliManager.rollback(id)
                                            installedToolchains = cliManager.loadToolchainManifest()
                                        },
                                        onLoginAgent = { entry ->
                                            scope.launch {
                                                val oauthRe = entry.oauthUrlRegex.takeIf { it.isNotBlank() }?.let(::Regex)
                                                val codeRe = entry.deviceCodeRegex.takeIf { it.isNotBlank() }?.let(::Regex)
                                                ptyMediator.runCommand("${entry.binaryName} login", oauthRe, codeRe)
                                            }
                                        },
                                        onSaveProvider = { profile ->
                                            secretStore.upsertProvider(profile)
                                            providers = secretStore.listProviders()
                                        },
                                        onDeleteProvider = { id ->
                                            secretStore.deleteProvider(id)
                                            providers = secretStore.listProviders()
                                        },
                                    )
                                }
                                "diagnostics" -> {
                                    InstallerDiagnosticsSheet(
                                        streams = streams,
                                        doctorResult = doctorResult,
                                        staleGitLocks = staleLocks,
                                        phantomKillDetected = phantomKill,
                                        pendingPrompt = pendingPrompt,
                                        pendingDeviceCode = pendingDeviceCode,
                                        onRunDoctor = {
                                            val checks = DoctorChecks(applicationContext, logStore)
                                            val core = checks.verifyCoreRuntime()
                                            val port = (serverStatus as? ServerStatus.Running)?.serverPort
                                            val items = if (port != null) {
                                                core.checks + checks.verifyServerHealth(port)
                                            } else {
                                                core.checks
                                            }
                                            doctorResult = DoctorResult(items)
                                        },
                                        onExportDiagnosticZip = {
                                            val port = (serverStatus as? ServerStatus.Running)?.serverPort
                                            val zip = DoctorChecks(applicationContext, logStore).exportDiagnosticZip(
                                                supervisor.activeSecretsForRedaction(),
                                                port,
                                            )
                                            val uri = FileProvider.getUriForFile(
                                                this@MainActivity,
                                                "$packageName.fileprovider",
                                                zip,
                                            )
                                            val share = Intent(Intent.ACTION_SEND).apply {
                                                type = "application/zip"
                                                putExtra(Intent.EXTRA_STREAM, uri)
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            startActivity(Intent.createChooser(share, "Share Diagnostic Bundle"))
                                        },
                                        onRepairRuntime = {
                                            scope.launch { provisioner.install(BootstrapSource.DefaultCoreRootfs()) }
                                        },
                                        onConfirmCleanLocks = { supervisor.confirmDeleteStaleGitLocks() },
                                        onDismissLocks = { supervisor.dismissStaleGitLocks() },
                                        onSubmitPrompt = { input -> ptyMediator.submitStdin(input) },
                                        onCopyDeviceCode = { code, url ->
                                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            cm?.setPrimaryClip(ClipData.newPlainText("device-code", code))
                                            if (!url.isNullOrBlank()) supervisor.openExternalUrl(url)
                                            ptyMediator.dismissDeviceCode()
                                        },
                                        onDismissDeviceCode = { ptyMediator.dismissDeviceCode() },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::supervisor.isInitialized) supervisor.isAppForeground = true
    }

    override fun onPause() {
        if (::supervisor.isInitialized) supervisor.isAppForeground = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent?.getStringExtra(EXTRA_OPEN_TAB)?.let { tab ->
            openTabOverride.value = tab
        }
        val data = intent?.data ?: return
        if (data.scheme == "t3code" && data.host == "oauth" && data.path == "/callback") {
            val code = data.getQueryParameter("code").orEmpty()
            ptyMediator.handleOAuthCallback(code)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }
    }

    private fun requestIgnoreBatteryOptimizations() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            runCatching { startActivity(intent) }
        }
    }

    companion object {
        const val EXTRA_OPEN_TAB = "open_tab"
    }
}
