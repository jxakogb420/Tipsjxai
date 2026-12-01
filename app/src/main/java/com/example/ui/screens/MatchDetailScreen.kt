package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.ai.AiInsightState
import com.example.domain.model.*
import com.example.ui.MatchDetailState
import com.example.ui.components.*
import com.example.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MatchDetailScreen(
    detailState: MatchDetailState,
    onBack: () -> Unit,
    onRefreshDetail: () -> Unit,
    onSetHalfFilter: (HalfFilter) -> Unit,
    onSetRadarWindow: (PredictionWindow) -> Unit,
    onRequestGeminiInsight: () -> Unit,
    onLogCardForecast: (NextCardForecast) -> Unit,
    onLogRadarPrediction: (RadarPrediction) -> Unit,
    onLogValueBet: (ValueBetOpportunity) -> Unit,
    modifier: Modifier = Modifier,
    onLogMarket: (MarketAnalysis) -> Unit = {}
) {
    val match = detailState.match

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = ObsidianBlack,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = match?.let { "${it.homeShortName} vs ${it.awayShortName}" } ?: "Ficha del Partido",
                        style = MaterialTheme.typography.titleLarge,
                        color = CrispWhite
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("detail_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = CrispWhite)
                    }
                },
                actions = {
                    IconButton(onClick = onRefreshDetail) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Actualizar ficha", tint = NeonPitchGreen)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = PitchSurface)
            )
        }
    ) { padding ->
        if (match == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = NeonPitchGreen)
            }
            return@Scaffold
        }

        val updatedText = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(match.lastUpdatedMs))

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Marcador y cronómetro
            item {
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = TacticalCard,
                    border = BorderStroke(1.dp, NeonPitchGreen.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "${match.competition.name} • ${match.roundOrMatchday}",
                            style = MaterialTheme.typography.labelMedium,
                            color = ElectricCyan
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.weight(1f)
                            ) {
                                TeamCrest(match.homeTeamName, match.homeLogoUrl, sizeDp = 44)
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(match.homeTeamName, style = MaterialTheme.typography.titleSmall, color = CrispWhite)
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = if (match.homeScore != null && match.awayScore != null) {
                                        "${match.homeScore} - ${match.awayScore}"
                                    } else "vs",
                                    style = MaterialTheme.typography.displaySmall,
                                    color = CrispWhite
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Surface(
                                    color = DeepEmeraldContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = "${match.status.label} • ${match.clockDisplay}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = NeonPitchGreen,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.weight(1f)
                            ) {
                                TeamCrest(match.awayTeamName, match.awayLogoUrl, sizeDp = 44)
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(match.awayTeamName, style = MaterialTheme.typography.titleSmall, color = CrispWhite)
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Fuente: ${match.dataSource.label} • Act: $updatedText",
                            style = MaterialTheme.typography.labelSmall,
                            color = SlateText
                        )
                        val contextBits = listOfNotNull(
                            match.venueName?.let { "Estadio: $it" },
                            if (!match.homeFormSummary.isNullOrBlank() && !match.awayFormSummary.isNullOrBlank()) {
                                "Récord: ${match.homeShortName} ${match.homeFormSummary} vs ${match.awayShortName} ${match.awayFormSummary}"
                            } else null,
                            match.headToHeadSummary,
                            match.absencesNote?.let { "Bajas: $it" }
                        )
                        if (contextBits.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = contextBits.joinToString(" • "),
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                        }
                    }
                }
            }

            // Selector 1T / 2T / Partido Completo
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HalfFilter.entries.forEach { hf ->
                        FilterChip(
                            selected = detailState.halfFilter == hf,
                            onClick = { onSetHalfFilter(hf) },
                            label = { Text(hf.label) }
                        )
                    }
                }
            }

            // Estadísticas en vivo comparativas + datos faltantes
            item {
                LiveStatsBreakdownCard(match = match, halfFilter = detailState.halfFilter)
            }

            // Asistente Táctico Gemini (Firebase AI Logic)
            item {
                GeminiMatchAssistantCard(
                    aiState = detailState.aiInsight,
                    onAnalyze = onRequestGeminiInsight
                )
            }

            // Gráficos de presión y evolución
            item {
                PressureTimelineChart(
                    points = match.timeline,
                    homeLabel = match.homeShortName,
                    awayLabel = match.awayShortName
                )
            }

            item {
                CumulativeEvolutionChart(
                    title = "Evolución de Córners",
                    points = match.timeline,
                    homeValueSelector = { it.homeCorners },
                    awayValueSelector = { it.awayCorners },
                    homeLabel = match.homeShortName,
                    awayLabel = match.awayShortName
                )
            }

            item {
                CumulativeEvolutionChart(
                    title = "Evolución de Remates",
                    points = match.timeline,
                    homeValueSelector = { it.homeShots },
                    awayValueSelector = { it.awayShots },
                    homeLabel = match.homeShortName,
                    awayLabel = match.awayShortName
                )
            }

            // Alertas del partido
            if (detailState.alerts.isNotEmpty()) {
                item {
                    Text("Alertas de Dinámica del Partido", style = MaterialTheme.typography.titleMedium, color = AmberAlert)
                }
                items(detailState.alerts, key = { it.id }) { alert ->
                    MomentumAlertCard(alert = alert, onClick = {})
                }
            }

            // Radar predictivo del partido
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Radar Predictivo del Partido", style = MaterialTheme.typography.titleMedium, color = CrispWhite)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PredictionWindow.entries.forEach { w ->
                        FilterChip(
                            selected = detailState.radarWindow == w,
                            onClick = { onSetRadarWindow(w) },
                            label = { Text(w.label) }
                        )
                    }
                }
            }

            val cardForecast = detailState.nextCardForecast
            if (cardForecast != null) {
                item {
                    NextCardPredictionCard(
                        forecast = cardForecast,
                        onLogForecast = { onLogCardForecast(cardForecast) }
                    )
                }
            }

            val otherRadarPredictions = detailState.radarPredictions.filter {
                cardForecast == null || it.eventType != RadarEventType.NEXT_CARD
            }

            if (otherRadarPredictions.isEmpty() && cardForecast == null) {
                item {
                    EmptyDataNotice(
                        title = "Radar en espera",
                        subtitle = "Las probabilidades minuto a minuto se activan cuando el partido está EN VIVO."
                    )
                }
            } else {
                items(otherRadarPredictions, key = { "${it.eventType}_${it.window}" }) { pred ->
                    RadarPredictionCard(
                        prediction = pred,
                        onLogPrediction = { onLogRadarPrediction(pred) }
                    )
                }
            }

            // Mercados Analizados (Top 4 ordenados de mayor a menor % de acierto)
            val topFourMarkets = detailState.markets
                .sortedByDescending { it.modelProbability }
                .take(4)
            item {
                Text(
                    text = "Mercados Analizados (Top 4 • Mayor % primero)",
                    style = MaterialTheme.typography.titleMedium,
                    color = CrispWhite
                )
            }
            if (topFourMarkets.isEmpty()) {
                item {
                    EmptyDataNotice(
                        title = "NO HAY PICKS CON VALOR MATEMÁTICO CONFIRMADO",
                        subtitle = "No hay mercados no correlacionados con evidencia estadística individual suficiente (> 65% de acierto y cuota ≥ 1.50) para este encuentro."
                    )
                }
            } else {
                items(topFourMarkets, key = { "top_${it.matchId}_${it.marketName}_${it.selection}" }) { market ->
                    MarketAnalysisCard(
                        market = market,
                        onLogMarket = { onLogMarket(market) },
                        onOpenMatch = {},
                        showOpenMatchButton = false
                    )
                }
            }

            // Value Bets del partido
            item {
                Text("Mercados con Valor Matemático", style = MaterialTheme.typography.titleMedium, color = CrispWhite)
            }
            if (match.odds == null) {
                item {
                    EmptyDataNotice(
                        title = "SIN CUOTAS DISPONIBLES",
                        subtitle = "No se han recibido cuotas decimales reales para este partido; se muestran únicamente estimaciones estadísticas sin inventar cuotas."
                    )
                }
            } else if (detailState.valueBets.isEmpty()) {
                item {
                    EmptyDataNotice(
                        title = "NO HAY PICKS CON VALOR MATEMÁTICO CONFIRMADO",
                        subtitle = "Las cuotas reales no ofrecen ventaja matemática positiva verificada sobre el modelo."
                    )
                }
            } else {
                items(detailState.valueBets, key = { "${it.marketName}_${it.selection}" }) { vb ->
                    ValueBetCard(opportunity = vb, onLogValueBet = { onLogValueBet(vb) })
                }
            }

            // Eventos recientes del partido
            if (match.events.isNotEmpty()) {
                item {
                    Text("Cronología de Eventos Reales", style = MaterialTheme.typography.titleMedium, color = CrispWhite)
                }
                items(match.events.take(15)) { ev ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = TacticalCard
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${ev.minute}'", style = MaterialTheme.typography.labelLarge, color = NeonPitchGreen)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "${ev.type.label} (${ev.side.label})${ev.playerName?.let { " - $it" } ?: ""}",
                                style = MaterialTheme.typography.bodySmall,
                                color = CrispWhite,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveStatsBreakdownCard(match: MatchSnapshot, halfFilter: HalfFilter) {
    val h = match.statsHome
    val a = match.statsAway

    Surface(
        shape = MaterialTheme.shapes.large,
        color = TacticalCard,
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Estadísticas (${halfFilter.label})", style = MaterialTheme.typography.titleMedium, color = CrispWhite)
                if (halfFilter != HalfFilter.FULL_MATCH && h.cornersFirstHalf == null) {
                    Text("Parcial por tiempo limitado", style = MaterialTheme.typography.labelSmall, color = AmberAlert)
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            StatComparisonBar("Posesión %", h.possessionPct, a.possessionPct)
            StatComparisonBar("Remates totales", h.shotsTotal, a.shotsTotal)
            StatComparisonBar("Remates a puerta", h.shotsOnTarget, a.shotsOnTarget)
            StatComparisonBar("Remates fuera", h.shotsOffTarget, a.shotsOffTarget)
            StatComparisonBar("Remates bloqueados", h.shotsBlocked, a.shotsBlocked)
            StatComparisonBar(
                "Córners",
                when (halfFilter) {
                    HalfFilter.FIRST_HALF -> h.cornersFirstHalf ?: h.cornersTotal
                    HalfFilter.SECOND_HALF -> h.cornersSecondHalf
                    HalfFilter.FULL_MATCH -> h.cornersTotal
                },
                when (halfFilter) {
                    HalfFilter.FIRST_HALF -> a.cornersFirstHalf ?: a.cornersTotal
                    HalfFilter.SECOND_HALF -> a.cornersSecondHalf
                    HalfFilter.FULL_MATCH -> a.cornersTotal
                }
            )
            StatComparisonBar("Tarjetas amarillas", h.yellowCards, a.yellowCards)
            StatComparisonBar("Tarjetas rojas", h.redCards, a.redCards)
            StatComparisonBar("Faltas", h.fouls, a.fouls)
            StatComparisonBar("Centros", h.crosses, a.crosses)

            if (match.missingMetrics.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    color = DeepAmberContainer.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "Datos no provistos por ${match.dataSource.label}: ${match.missingMetrics.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberAlert,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StatComparisonBar(label: String, homeVal: Int?, awayVal: Int?) {
    val total = ((homeVal ?: 0) + (awayVal ?: 0)).coerceAtLeast(1).toFloat()
    val homeFrac = if (homeVal != null && awayVal != null) (homeVal / total).coerceIn(0.05f, 0.95f) else 0.5f

    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(homeVal?.toString() ?: "N/D", style = MaterialTheme.typography.labelMedium, color = NeonPitchGreen)
            Text(label, style = MaterialTheme.typography.bodySmall, color = SlateText)
            Text(awayVal?.toString() ?: "N/D", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(ElevatedCard)
        ) {
            if (homeVal != null && awayVal != null) {
                Box(
                    modifier = Modifier
                        .weight(homeFrac)
                        .fillMaxHeight()
                        .background(NeonPitchGreen)
                )
                Box(
                    modifier = Modifier
                        .weight(1f - homeFrac)
                        .fillMaxHeight()
                        .background(ElectricCyan)
                )
            }
        }
    }
}

@Composable
private fun GeminiMatchAssistantCard(
    aiState: AiInsightState,
    onAnalyze: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = TacticalCard,
        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Asistente Táctico Gemini", style = MaterialTheme.typography.titleMedium, color = CrispWhite)
                }
                Button(
                    onClick = onAnalyze,
                    enabled = aiState !is AiInsightState.Loading,
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBlack),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier
                        .height(34.dp)
                        .testTag("gemini_analyze_button")
                ) {
                    Text("Interpretar", style = MaterialTheme.typography.labelMedium)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            when (aiState) {
                is AiInsightState.Idle -> {
                    Text(
                        text = "Solicita una lectura táctica basada únicamente en las métricas reales y modelos Poisson/Logísticos de este partido.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateText
                    )
                }
                is AiInsightState.Loading -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = ElectricCyan, strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Analizando modelos y telemetría...", style = MaterialTheme.typography.bodySmall, color = ElectricCyan)
                    }
                }
                is AiInsightState.Streaming -> {
                    Text(text = aiState.text, style = MaterialTheme.typography.bodyMedium, color = CrispWhite)
                }
                is AiInsightState.Success -> {
                    Text(text = aiState.text, style = MaterialTheme.typography.bodyMedium, color = CrispWhite)
                }
                is AiInsightState.Error -> {
                    Text(text = "Error Gemini: ${aiState.message}", style = MaterialTheme.typography.bodySmall, color = CrimsonAlert)
                }
            }
        }
    }
}
