package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.CandlestickChart
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.configureAppCheck
import com.example.data.firebase.LkFxRepository
import com.example.data.firebase.signOutUser
import com.example.data.local.PreferencesStore
import com.example.ui.screens.AnalysisScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ChartScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.MoreTool
import com.example.ui.screens.MoreToolsHubScreen
import com.example.ui.screens.ScannerSignalsScreen
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.LKFXTheme
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.DataUiState
import com.example.ui.viewmodel.TradingViewModel
import com.example.ui.viewmodel.UserDataViewModel
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth

enum class TerminalTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
) {
    DASHBOARD("Home", Icons.Filled.Dashboard, Icons.Outlined.Dashboard, "nav_dashboard"),
    CHARTS("Charts", Icons.Filled.CandlestickChart, Icons.Outlined.CandlestickChart, "nav_charts"),
    ANALYSIS("Analysis", Icons.Filled.Analytics, Icons.Outlined.Analytics, "nav_analysis"),
    SIGNALS("Signals", Icons.Filled.Radar, Icons.Outlined.Radar, "nav_signals"),
    MORE("More", Icons.Filled.GridView, Icons.Outlined.GridView, "nav_more")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before UI or ViewModels.
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            LKFXTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = ObsidianBg) {
                    LkFxRootApp()
                }
            }
        }
    }
}

@Composable
private fun LkFxRootApp() {
    val context = LocalContext.current
    val firebaseReady = remember(context) {
        try {
            FirebaseApp.getApps(context).isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }

    if (!firebaseReady) {
        MissingFirebaseConfigScreen()
        return
    }

    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    if (currentUser == null) {
        AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
    } else {
        val user = currentUser!!
        key(user.uid) {
            AuthenticatedTerminal(
                uid = user.uid,
                userEmail = user.email,
                userDisplayName = user.displayName
            )
        }
    }
}

@Composable
private fun MissingFirebaseConfigScreen() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = ObsidianSurface,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.widthIn(max = 460.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = "Configuration required",
                    tint = AmberWarn,
                    modifier = Modifier.size(44.dp)
                )
                Text(
                    text = "Firebase Config Missing",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "This APK was built without app/google-services.json, so Google Sign-In, cloud journal sync, and Gemini AI cannot initialize yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Add app/google-services.json to your private GitHub repository (or set the GOOGLE_SERVICES_JSON_BASE64 Actions secret) and rebuild the APK in GitHub Actions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun AuthenticatedTerminal(
    uid: String,
    userEmail: String?,
    userDisplayName: String?
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }

    val tradingVm: TradingViewModel = viewModel(
        key = "trading_$uid",
        factory = viewModelFactory {
            initializer { TradingViewModel(PreferencesStore(context.applicationContext)) }
        }
    )
    val userVm: UserDataViewModel = viewModel(
        key = "user_$uid",
        factory = viewModelFactory {
            initializer { UserDataViewModel(LkFxRepository(context.applicationContext)) }
        }
    )

    val marketState by tradingVm.state.collectAsStateWithLifecycle()
    val prefs by tradingVm.preferences.collectAsStateWithLifecycle()
    val aiConfigs by tradingVm.aiConfigs.collectAsStateWithLifecycle()
    val tradesState by userVm.tradesState.collectAsStateWithLifecycle()
    val alertsState by userVm.alertsState.collectAsStateWithLifecycle()
    val drawingsState by userVm.drawingsState.collectAsStateWithLifecycle()
    val notificationsState by userVm.notificationsState.collectAsStateWithLifecycle()
    val performance by userVm.performanceSummary.collectAsStateWithLifecycle()
    val actionMessage by userVm.actionMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(actionMessage) {
        actionMessage?.let {
            snackbarHostState.showSnackbar(it)
            userVm.clearActionMessage()
        }
    }

    // Monitor live quotes against user's active price alerts
    LaunchedEffect(marketState.quotes) {
        if (marketState.quotes.isNotEmpty()) {
            userVm.evaluateAlerts(marketState.quotes)
        }
    }

    var currentTab by remember { mutableStateOf(TerminalTab.DASHBOARD) }
    var selectedMoreTool by remember { mutableStateOf<MoreTool?>(null) }

    if (currentTab != TerminalTab.DASHBOARD && selectedMoreTool == null) {
        BackHandler { currentTab = TerminalTab.DASHBOARD }
    }

    val activeAlertsCount = (alertsState as? DataUiState.Success)?.data?.count { it.status == "ACTIVE" } ?: 0
    val unreadNotifsCount = (notificationsState as? DataUiState.Success)?.data?.count { it.unread } ?: 0
    val savedDrawings = (drawingsState as? DataUiState.Success)?.data.orEmpty()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpanded = maxWidth >= 600.dp

        val mainContent: @Composable () -> Unit = {
            when (currentTab) {
                TerminalTab.DASHBOARD -> DashboardScreen(
                    state = marketState,
                    tzId = prefs.timezoneId,
                    performance = performance,
                    activeAlertsCount = activeAlertsCount,
                    unreadNotifsCount = unreadNotifsCount,
                    onSelectSymbol = { tradingVm.selectInstrument(it) },
                    onRefresh = {
                        tradingVm.refreshQuotes()
                        tradingVm.loadSelectedChart(force = true)
                    },
                    onOpenChart = { currentTab = TerminalTab.CHARTS },
                    onOpenAnalysis = { currentTab = TerminalTab.ANALYSIS },
                    onOpenAlerts = {
                        selectedMoreTool = MoreTool.ALERTS
                        currentTab = TerminalTab.MORE
                    },
                    onOpenJournal = {
                        selectedMoreTool = MoreTool.JOURNAL
                        currentTab = TerminalTab.MORE
                    }
                )
                TerminalTab.CHARTS -> ChartScreen(
                    state = marketState,
                    tzId = prefs.timezoneId,
                    overlays = prefs.overlays,
                    savedDrawings = savedDrawings,
                    onSelectSymbol = { tradingVm.selectInstrument(it) },
                    onSelectTimeframe = { tradingVm.selectTimeframe(it) },
                    onRefresh = { tradingVm.loadSelectedChart(force = true) },
                    onUpdateOverlays = { tradingVm.updateOverlays(it) },
                    onSaveDrawing = { userVm.saveDrawing(it) },
                    onDeleteDrawing = { userVm.deleteDrawing(it) }
                )
                TerminalTab.ANALYSIS -> AnalysisScreen(
                    state = marketState,
                    tzId = prefs.timezoneId,
                    onUpdateMtfConfig = { tradingVm.updateMtfConfig(it) },
                    onRunMtf = { tradingVm.runMtfAnalysis() },
                    onRunAi = { tradingVm.runAiAnalysis(it) },
                    onSendChat = { tradingVm.sendChatMessage(it) },
                    onArchiveAnalysis = { userVm.saveAnalysis(it) }
                )
                TerminalTab.SIGNALS -> ScannerSignalsScreen(
                    state = marketState,
                    onRunScan = { tradingVm.runMarketScanner() },
                    onInspectSymbol = {
                        tradingVm.selectInstrument(it)
                        currentTab = TerminalTab.CHARTS
                    },
                    onLogSignalToJournal = {
                        userVm.addTrade(it)
                        selectedMoreTool = MoreTool.JOURNAL
                        currentTab = TerminalTab.MORE
                    }
                )
                TerminalTab.MORE -> MoreToolsHubScreen(
                    selectedTool = selectedMoreTool,
                    onSelectTool = { selectedMoreTool = it },
                    marketState = marketState,
                    prefs = prefs,
                    aiConfigs = aiConfigs,
                    tradesState = tradesState,
                    alertsState = alertsState,
                    notificationsState = notificationsState,
                    performance = performance,
                    userEmail = userEmail,
                    userDisplayName = userDisplayName,
                    onAddTrade = { userVm.addTrade(it) },
                    onUpdateTrade = { id, map -> userVm.updateTrade(id, map) },
                    onDeleteTrade = { userVm.deleteTrade(it) },
                    onAddAlert = { userVm.addAlert(it) },
                    onToggleAlert = { userVm.toggleAlertStatus(it) },
                    onDeleteAlert = { userVm.deleteAlert(it) },
                    onMarkNotifRead = { userVm.markNotificationRead(it) },
                    onDeleteNotif = { userVm.deleteNotification(it) },
                    onRefreshNews = { tradingVm.fetchNews() },
                    onSaveTauric = { s, u, m, k, e -> tradingVm.saveTauricProvider(s, u, m, k, e) },
                    onTimezoneChange = { tradingVm.updateTimezone(it) },
                    onSmcConfigChange = { ext, intB, bm -> tradingVm.updateSmcConfig(ext, intB, bm) },
                    onNotificationsToggle = { tradingVm.updateNotificationsEnabled(it) },
                    onSignOut = {
                        signOutUser(credentialManager, scope)
                    }
                )
            }
        }

        if (isExpanded) {
            Scaffold(
                containerColor = ObsidianBg,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                contentWindowInsets = WindowInsets.safeDrawing
            ) { padding ->
                Row(modifier = Modifier.fillMaxSize().padding(padding)) {
                    NavigationRail(containerColor = ObsidianSurface) {
                        TerminalTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    if (tab != TerminalTab.MORE) selectedMoreTool = null
                                    currentTab = tab
                                },
                                icon = {
                                    Icon(
                                        if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                    Box(modifier = Modifier.weight(1f)) { mainContent() }
                }
            }
        } else {
            Scaffold(
                containerColor = ObsidianBg,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                contentWindowInsets = WindowInsets.safeDrawing,
                bottomBar = {
                    NavigationBar(containerColor = ObsidianSurface) {
                        TerminalTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    if (tab != TerminalTab.MORE) selectedMoreTool = null
                                    currentTab = tab
                                },
                                icon = {
                                    Icon(
                                        if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = EmeraldPrimary,
                                    selectedTextColor = EmeraldPrimary,
                                    indicatorColor = EmeraldContainer,
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextSecondary
                                ),
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }
            ) { padding ->
                Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                    mainContent()
                }
            }
        }
    }
}
