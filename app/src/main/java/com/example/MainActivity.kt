package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.ai.GeminiTacticalAssistant
import com.example.data.firebase.PredictionAuditRepository
import com.example.data.firebase.authStateFlow
import com.example.data.firebase.configureAppCheck
import com.example.data.firebase.onGoogleSignInClicked
import com.example.data.firebase.signOutUser
import com.example.data.local.GUEST_USER_ID
import com.example.data.local.GuestSessionStore
import com.example.data.local.RadarDatabase
import com.example.data.remote.SportsDataRepository
import com.example.domain.model.MarketCategory
import com.example.ui.RadarMainViewModel
import com.example.ui.components.ProbabilitySurgeSnackbarHost
import com.example.ui.components.ProbabilitySurgeSnackbarVisuals
import com.example.ui.screens.*
import com.example.ui.theme.*
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

object RadarRoutes {
    const val DASHBOARD = "dashboard"
    const val LIVE = "live"
    const val RADAR = "radar"
    const val VALUE_BETS = "value_bets"
    const val CORNERS = "corners"
    const val SHOTS = "shots"
    const val GOALS = "goals"
    const val CARDS = "cards"
    const val HISTORY = "history"
    const val PERFORMANCE = "performance"
    const val MATCH_DETAIL = "match_detail/{matchId}"
    fun matchDetail(matchId: String) = "match_detail/$matchId"
}

private data class DrawerMenuItem(
    val route: String,
    val label: String,
    val icon: ImageVector
)

private val AllMenuItems = listOf(
    DrawerMenuItem(RadarRoutes.DASHBOARD, "1. Dashboard", Icons.Filled.Dashboard),
    DrawerMenuItem(RadarRoutes.LIVE, "2. Partidos en vivo", Icons.Filled.LiveTv),
    DrawerMenuItem(RadarRoutes.RADAR, "3. Radar predictivo", Icons.Filled.Radar),
    DrawerMenuItem(RadarRoutes.VALUE_BETS, "4. Value Bets", Icons.Filled.AttachMoney),
    DrawerMenuItem(RadarRoutes.CORNERS, "5. Análisis de córners", Icons.Filled.Flag),
    DrawerMenuItem(RadarRoutes.SHOTS, "6. Análisis de remates", Icons.Filled.SportsSoccer),
    DrawerMenuItem(RadarRoutes.GOALS, "7. Análisis de goles", Icons.Filled.TrendingUp),
    DrawerMenuItem(RadarRoutes.CARDS, "8. Análisis de tarjetas", Icons.Filled.Style),
    DrawerMenuItem(RadarRoutes.HISTORY, "9. Estadísticas históricas", Icons.Filled.History),
    DrawerMenuItem(RadarRoutes.PERFORMANCE, "10. Rendimiento del modelo", Icons.Filled.Analytics)
)

private val BottomNavItems = listOf(
    DrawerMenuItem(RadarRoutes.DASHBOARD, "Inicio", Icons.Filled.Dashboard),
    DrawerMenuItem(RadarRoutes.LIVE, "En vivo", Icons.Filled.LiveTv),
    DrawerMenuItem(RadarRoutes.RADAR, "Radar", Icons.Filled.Radar),
    DrawerMenuItem(RadarRoutes.VALUE_BETS, "Value", Icons.Filled.AttachMoney),
    DrawerMenuItem(RadarRoutes.PERFORMANCE, "Modelo", Icons.Filled.Analytics)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Obligatorio: App Check con Intent extra antes de UI, ViewModels u operaciones Firebase
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            FootballRadarTheme {
                AppContent()
            }
        }
    }
}

@Composable
fun AppContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val auth = remember { Firebase.auth }
    val guestSessionStore = remember(context) { GuestSessionStore(context) }

    val currentUser by auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val isGuestMode by guestSessionStore.isGuestModeFlow
        .collectAsStateWithLifecycle(initialValue = false)

    val user = currentUser
    LaunchedEffect(user?.uid) {
        if (user != null && isGuestMode) {
            guestSessionStore.setGuestMode(false)
        }
    }

    var guestUpgradeError by remember { mutableStateOf<String?>(null) }

    when {
        user != null -> {
            key(user.uid) {
                RadarAuthenticatedRoot(
                    currentUserId = user.uid,
                    userDisplayName = user.displayName ?: user.email ?: "Analista",
                    isGuestMode = false,
                    onConnectGoogle = {},
                    onSignOutOrExitGuest = {
                        signOutUser(credentialManager, scope) {
                            scope.launch { guestSessionStore.setGuestMode(false) }
                        }
                    },
                    externalErrorMessage = null,
                    onClearExternalError = {}
                )
            }
        }
        isGuestMode -> {
            key(GUEST_USER_ID) {
                RadarAuthenticatedRoot(
                    currentUserId = GUEST_USER_ID,
                    userDisplayName = "Modo Invitado (Local)",
                    isGuestMode = true,
                    onConnectGoogle = {
                        onGoogleSignInClicked(
                            context = context,
                            credentialManager = credentialManager,
                            onAuthSuccess = {
                                scope.launch { guestSessionStore.setGuestMode(false) }
                            },
                            onAuthError = { msg -> guestUpgradeError = msg },
                            scope = scope,
                            onAuthCancelled = {}
                        )
                    },
                    onSignOutOrExitGuest = {
                        scope.launch { guestSessionStore.setGuestMode(false) }
                    },
                    externalErrorMessage = guestUpgradeError,
                    onClearExternalError = { guestUpgradeError = null }
                )
            }
        }
        else -> {
            AuthScreen(
                onAuthSuccess = {
                    scope.launch { guestSessionStore.setGuestMode(false) }
                },
                onContinueAsGuest = {
                    scope.launch { guestSessionStore.setGuestMode(true) }
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadarAuthenticatedRoot(
    currentUserId: String,
    userDisplayName: String,
    isGuestMode: Boolean,
    onConnectGoogle: () -> Unit,
    onSignOutOrExitGuest: () -> Unit,
    externalErrorMessage: String?,
    onClearExternalError: () -> Unit
) {
    val scope = rememberCoroutineScope()

    val viewModel: RadarMainViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                val localDao = RadarDatabase.getInstance(app).radarDao()
                val auditRepo = PredictionAuditRepository(db = db, localDao = localDao)
                val sportsRepo = SportsDataRepository.create(app)
                val gemini = GeminiTacticalAssistant()
                RadarMainViewModel(sportsRepo, auditRepo, gemini, currentUserId)
            }
        }
    )

    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val allMatches by viewModel.allMatches.collectAsStateWithLifecycle()
    val filteredMatches by viewModel.filteredMatches.collectAsStateWithLifecycle()
    val filters by viewModel.filters.collectAsStateWithLifecycle()
    val selectedRadarWindow by viewModel.selectedRadarWindow.collectAsStateWithLifecycle()
    val selectedRadarMarketFilter by viewModel.selectedRadarMarketFilter.collectAsStateWithLifecycle()
    val pollingSec by viewModel.pollingIntervalSec.collectAsStateWithLifecycle()
    val liveCardForecasts by viewModel.liveCardForecasts.collectAsStateWithLifecycle()
    val radarPredictions by viewModel.liveRadarPredictions.collectAsStateWithLifecycle()
    val momentumAlerts by viewModel.momentumAlerts.collectAsStateWithLifecycle()
    val probabilitySurges by viewModel.probabilitySurges.collectAsStateWithLifecycle()
    val pendingSnackbarSurge by viewModel.pendingSnackbarSurge.collectAsStateWithLifecycle()
    val allMarkets by viewModel.allMarketAnalyses.collectAsStateWithLifecycle()
    val allValueBets by viewModel.allValueBets.collectAsStateWithLifecycle()
    val logsState by viewModel.predictionLogsState.collectAsStateWithLifecycle()
    val trackedState by viewModel.trackedMatchesState.collectAsStateWithLifecycle()
    val modelPerf by viewModel.modelPerformance.collectAsStateWithLifecycle()
    val detailState by viewModel.detailState.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()

    val selectedHistMatchId by viewModel.selectedHistoryMatchId.collectAsStateWithLifecycle()
    val histSampleSize by viewModel.historySampleSize.collectAsStateWithLifecycle()
    val histPair by viewModel.historyPair.collectAsStateWithLifecycle()
    val isLoadingHistory by viewModel.isLoadingHistory.collectAsStateWithLifecycle()

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: RadarRoutes.DASHBOARD
    val isDetailRoute = currentRoute.startsWith("match_detail")

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(actionMessage) {
        val msg = actionMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearActionMessage()
        }
    }

    LaunchedEffect(externalErrorMessage) {
        val msg = externalErrorMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            onClearExternalError()
        }
    }

    LaunchedEffect(pendingSnackbarSurge) {
        val surge = pendingSnackbarSurge
        if (surge != null) {
            viewModel.consumeSnackbarSurge()
            snackbarHostState.showSnackbar(ProbabilitySurgeSnackbarVisuals(surge))
        }
    }

    fun navigateTopLevel(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun openMatch(matchId: String) {
        viewModel.openMatchDetail(matchId)
        navController.navigate(RadarRoutes.matchDetail(matchId))
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = !isDetailRoute,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = PitchSurface,
                drawerContentColor = CrispWhite,
                modifier = Modifier.widthIn(max = 310.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(14.dp)
                ) {
                    Text("FOOTBALL RADAR AI", style = MaterialTheme.typography.titleLarge, color = NeonPitchGreen)
                    Text(
                        text = userDisplayName,
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = SubtleBorder)
                    Spacer(modifier = Modifier.height(8.dp))

                    AllMenuItems.forEach { item ->
                        NavigationDrawerItem(
                            label = { Text(item.label, style = MaterialTheme.typography.titleSmall) },
                            selected = currentRoute == item.route,
                            onClick = {
                                scope.launch { drawerState.close() }
                                navigateTopLevel(item.route)
                            },
                            icon = { Icon(item.icon, contentDescription = null) },
                            colors = NavigationDrawerItemDefaults.colors(
                                selectedContainerColor = DeepEmeraldContainer,
                                selectedIconColor = NeonPitchGreen,
                                selectedTextColor = NeonPitchGreen,
                                unselectedIconColor = SlateText,
                                unselectedTextColor = CrispWhite
                            ),
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = SubtleBorder)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Frecuencia de actualización API", style = MaterialTheme.typography.labelSmall, color = SlateText)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(15, 30, 60).forEach { sec ->
                            FilterChip(
                                selected = pollingSec == sec,
                                onClick = { viewModel.setPollingInterval(sec) },
                                label = { Text("${sec}s") }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    if (isGuestMode) {
                        Button(
                            onClick = {
                                scope.launch { drawerState.close() }
                                onConnectGoogle()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NeonPitchGreen,
                                contentColor = ObsidianBlack
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("drawer_connect_google_button")
                        ) {
                            Icon(Icons.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Conectar con Google")
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch { drawerState.close() }
                            onSignOutOrExitGuest()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sign_out_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = CrimsonAlert, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isGuestMode) "Salir del modo invitado" else "Cerrar sesión",
                            color = CrimsonAlert
                        )
                    }
                }
            }
        }
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = ObsidianBlack,
            snackbarHost = {
                ProbabilitySurgeSnackbarHost(
                    hostState = snackbarHostState,
                    onOpenMatch = ::openMatch
                )
            },
            topBar = {
                if (!isDetailRoute) {
                    TopAppBar(
                        title = {
                            val titleText = AllMenuItems.firstOrNull { it.route == currentRoute }?.label?.substringAfter(". ")
                                ?: "Football Radar AI"
                            Text(
                                text = titleText,
                                style = MaterialTheme.typography.titleLarge,
                                color = CrispWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        navigationIcon = {
                            IconButton(
                                onClick = { scope.launch { drawerState.open() } },
                                modifier = Modifier.testTag("open_drawer_button")
                            ) {
                                Icon(Icons.Filled.Menu, contentDescription = "Abrir menú de secciones", tint = CrispWhite)
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = { viewModel.refreshNow(force = true) },
                                modifier = Modifier.testTag("topbar_refresh_button")
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Sincronizar ahora", tint = NeonPitchGreen)
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = PitchSurface)
                    )
                }
            },
            bottomBar = {
                if (!isDetailRoute) {
                    NavigationBar(
                        containerColor = PitchSurface,
                        contentColor = CrispWhite,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        BottomNavItems.forEach { item ->
                            NavigationBarItem(
                                selected = currentRoute == item.route,
                                onClick = { navigateTopLevel(item.route) },
                                icon = { Icon(item.icon, contentDescription = item.label) },
                                label = { Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = NeonPitchGreen,
                                    selectedTextColor = NeonPitchGreen,
                                    indicatorColor = DeepEmeraldContainer,
                                    unselectedIconColor = SlateText,
                                    unselectedTextColor = SlateText
                                )
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ObsidianBlack)
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter
            ) {
                NavHost(
                    navController = navController,
                    startDestination = RadarRoutes.DASHBOARD,
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 860.dp)
                ) {
                    composable(RadarRoutes.DASHBOARD) {
                        DashboardScreen(
                            diagnostics = diagnostics,
                            allMatches = allMatches,
                            radarPredictions = radarPredictions,
                            momentumAlerts = momentumAlerts,
                            valueBets = allValueBets,
                            trackedMatchesState = trackedState,
                            modelPerformance = modelPerf,
                            onRefresh = { viewModel.refreshNow(force = true) },
                            onOpenMatch = ::openMatch,
                            onNavigateToRoute = ::navigateTopLevel,
                            onLogPrediction = viewModel::logRadarPrediction,
                            onTogglePin = viewModel::togglePinMatch,
                            allMarkets = allMarkets,
                            onLogMarket = { mk -> viewModel.logMarketPrediction(mk, mk.realDecimalOdds, mk.expectedValue) },
                            probabilitySurges = probabilitySurges,
                            onDismissSurgeAlert = viewModel::dismissProbabilitySurge
                        )
                    }
                    composable(RadarRoutes.LIVE) {
                        LiveMatchesScreen(
                            diagnostics = diagnostics,
                            matches = filteredMatches,
                            filters = filters,
                            trackedMatchesState = trackedState,
                            onUpdateFilters = viewModel::updateFilters,
                            onRefresh = { viewModel.refreshNow(force = true) },
                            onOpenMatch = ::openMatch,
                            onTogglePin = viewModel::togglePinMatch
                        )
                    }
                    composable(RadarRoutes.RADAR) {
                        PredictiveRadarScreen(
                            diagnostics = diagnostics,
                            selectedWindow = selectedRadarWindow,
                            selectedMarketFilter = selectedRadarMarketFilter,
                            cardForecasts = liveCardForecasts,
                            predictions = radarPredictions,
                            momentumAlerts = momentumAlerts,
                            onSelectWindow = viewModel::selectRadarWindow,
                            onSelectMarketFilter = viewModel::selectRadarMarketFilter,
                            onRefresh = { viewModel.refreshNow(force = true) },
                            onLogCardForecast = viewModel::logNextCardForecast,
                            onLogPrediction = viewModel::logRadarPrediction,
                            onOpenMatch = ::openMatch
                        )
                    }
                    composable(RadarRoutes.VALUE_BETS) {
                        ValueBetsScreen(
                            diagnostics = diagnostics,
                            valueBets = allValueBets,
                            onRefresh = { viewModel.refreshNow(force = true) },
                            onLogValueBet = { vb ->
                                val pseudoMarket = com.example.domain.model.MarketAnalysis(
                                    matchId = vb.matchId,
                                    matchTitle = vb.matchTitle,
                                    competitionName = vb.competitionName,
                                    category = MarketCategory.OTHER,
                                    marketName = vb.marketName,
                                    selection = vb.selection,
                                    modelProbability = vb.modelProbability,
                                    fairOdds = 1.0 / vb.modelProbability.coerceAtLeast(0.01),
                                    confidence = vb.confidence,
                                    methodology = vb.methodology,
                                    statisticalDrivers = emptyList()
                                )
                                viewModel.logMarketPrediction(pseudoMarket, vb.realDecimalOdds, vb.expectedValue)
                            }
                        )
                    }
                    composable(RadarRoutes.CORNERS) {
                        SpecializedMarketScreen(
                            category = MarketCategory.CORNERS,
                            title = "Análisis de Córners",
                            subtitle = "Total, por equipo, 1er/2do tiempo y líneas alternativas mediante Poisson dinámico.",
                            diagnostics = diagnostics,
                            allMarkets = allMarkets,
                            onRefresh = { viewModel.refreshNow(force = true) },
                            onLogMarket = { viewModel.logMarketPrediction(it) },
                            onOpenMatch = ::openMatch
                        )
                    }
                    composable(RadarRoutes.SHOTS) {
                        SpecializedMarketScreen(
                            category = MarketCategory.SHOTS,
                            title = "Análisis de Remates",
                            subtitle = "Remates totales, por equipo y remates a puerta ponderados por ritmo territorial.",
                            diagnostics = diagnostics,
                            allMarkets = allMarkets,
                            onRefresh = { viewModel.refreshNow(force = true) },
                            onLogMarket = { viewModel.logMarketPrediction(it) },
                            onOpenMatch = ::openMatch
                        )
                    }
                    composable(RadarRoutes.GOALS) {
                        SpecializedMarketScreen(
                            category = MarketCategory.GOALS,
                            title = "Análisis de Goles",
                            subtitle = "Más/Menos goles, Ambos Equipos Marcan (BTTS) y matriz de probabilidades Poisson.",
                            diagnostics = diagnostics,
                            allMarkets = allMarkets,
                            onRefresh = { viewModel.refreshNow(force = true) },
                            onLogMarket = { viewModel.logMarketPrediction(it) },
                            onOpenMatch = ::openMatch
                        )
                    }
                    composable(RadarRoutes.CARDS) {
                        SpecializedMarketScreen(
                            category = MarketCategory.CARDS,
                            title = "Análisis de Tarjetas y Disciplina",
                            subtitle = "Supervivencia de riesgos en competencia y regresión logística por faltas en vivo, árbitro y minuto.",
                            diagnostics = diagnostics,
                            allMarkets = allMarkets,
                            cardForecasts = liveCardForecasts,
                            onLogCardForecast = viewModel::logNextCardForecast,
                            onRefresh = { viewModel.refreshNow(force = true) },
                            onLogMarket = { viewModel.logMarketPrediction(it) },
                            onOpenMatch = ::openMatch
                        )
                    }
                    composable(RadarRoutes.HISTORY) {
                        HistoricalStatsScreen(
                            matches = allMatches,
                            selectedMatchId = selectedHistMatchId,
                            sampleSize = histSampleSize,
                            historyPair = histPair,
                            isLoading = isLoadingHistory,
                            onLoadHistory = viewModel::loadHistoricalComparison
                        )
                    }
                    composable(RadarRoutes.PERFORMANCE) {
                        ModelPerformanceScreen(
                            performance = modelPerf,
                            logsState = logsState,
                            onSettlePrediction = viewModel::settlePrediction,
                            onDeletePrediction = viewModel::deletePrediction,
                            isGuestMode = isGuestMode,
                            onConnectGoogle = onConnectGoogle
                        )
                    }
                    composable(
                        route = RadarRoutes.MATCH_DETAIL,
                        arguments = listOf(navArgument("matchId") { type = NavType.StringType })
                    ) { backStackEntry ->
                        val matchId = backStackEntry.arguments?.getString("matchId").orEmpty()
                        MatchDetailScreen(
                            detailState = detailState,
                            onBack = { navController.popBackStack() },
                            onRefreshDetail = { viewModel.openMatchDetail(matchId) },
                            onSetHalfFilter = viewModel::setDetailHalfFilter,
                            onSetRadarWindow = viewModel::setDetailRadarWindow,
                            onRequestGeminiInsight = viewModel::requestGeminiInsight,
                            onLogCardForecast = viewModel::logNextCardForecast,
                            onLogRadarPrediction = viewModel::logRadarPrediction,
                            onLogMarket = { viewModel.logMarketPrediction(it) },
                            onLogValueBet = { vb ->
                                val pseudoMarket = com.example.domain.model.MarketAnalysis(
                                    matchId = vb.matchId,
                                    matchTitle = vb.matchTitle,
                                    competitionName = vb.competitionName,
                                    category = MarketCategory.OTHER,
                                    marketName = vb.marketName,
                                    selection = vb.selection,
                                    modelProbability = vb.modelProbability,
                                    fairOdds = 1.0 / vb.modelProbability.coerceAtLeast(0.01),
                                    confidence = vb.confidence,
                                    methodology = vb.methodology,
                                    statisticalDrivers = emptyList()
                                )
                                viewModel.logMarketPrediction(pseudoMarket, vb.realDecimalOdds, vb.expectedValue)
                            }
                        )
                    }
                }
            }
        }
    }
}
