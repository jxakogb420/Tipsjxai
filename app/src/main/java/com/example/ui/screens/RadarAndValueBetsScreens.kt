package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.remote.FeedDiagnostics
import com.example.domain.model.*
import com.example.ui.components.*
import com.example.ui.theme.*

@Composable
fun PredictiveRadarScreen(
    diagnostics: FeedDiagnostics,
    selectedWindow: PredictionWindow,
    selectedMarketFilter: RadarMarketFilter,
    cardForecasts: List<NextCardForecast>,
    predictions: List<RadarPrediction>,
    momentumAlerts: List<MomentumAlert>,
    onSelectWindow: (PredictionWindow) -> Unit,
    onSelectMarketFilter: (RadarMarketFilter) -> Unit,
    onRefresh: () -> Unit,
    onLogCardForecast: (NextCardForecast) -> Unit,
    onLogPrediction: (RadarPrediction) -> Unit,
    onOpenMatch: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val showCardsModule = selectedMarketFilter == RadarMarketFilter.ALL || selectedMarketFilter == RadarMarketFilter.CARDS
    val nonDuplicatePredictions = remember(predictions, showCardsModule) {
        if (showCardsModule) predictions.filter { it.eventType != RadarEventType.NEXT_CARD } else predictions
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ConnectionTelemetryBanner(diagnostics = diagnostics, onRefresh = onRefresh)
        }

        item {
            Text(
                text = "Ventana Predictiva en Vivo",
                style = MaterialTheme.typography.titleMedium,
                color = CrispWhite
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PredictionWindow.entries.forEach { w ->
                    FilterChip(
                        selected = selectedWindow == w,
                        onClick = { onSelectWindow(w) },
                        label = { Text(w.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = DeepEmeraldContainer,
                            selectedLabelColor = NeonPitchGreen
                        )
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Radares Independientes por Mercado",
                style = MaterialTheme.typography.labelLarge,
                color = SlateText
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RadarMarketFilter.entries.forEach { mf ->
                    FilterChip(
                        selected = selectedMarketFilter == mf,
                        onClick = { onSelectMarketFilter(mf) },
                        label = { Text(mf.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ElectricCyan.copy(alpha = 0.16f),
                            selectedLabelColor = ElectricCyan
                        ),
                        modifier = Modifier.testTag("radar_market_chip_${mf.name}")
                    )
                }
            }
        }

        if (momentumAlerts.isNotEmpty()) {
            item {
                Text(
                    text = "Alertas Activas en Vivo (${momentumAlerts.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = AmberAlert
                )
            }
            items(momentumAlerts, key = { it.id }) { alert ->
                MomentumAlertCard(alert = alert, onClick = { onOpenMatch(alert.matchId) })
            }
        }

        if (showCardsModule && cardForecasts.isNotEmpty()) {
            item {
                Text(
                    text = "Radar Disciplinario: Próxima Tarjeta (${cardForecasts.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = AmberAlert
                )
            }
            items(cardForecasts, key = { "card_${it.matchId}_${it.window}" }) { forecast ->
                NextCardPredictionCard(
                    forecast = forecast,
                    onLogForecast = { onLogCardForecast(forecast) },
                    onOpenMatch = { onOpenMatch(forecast.matchId) }
                )
            }
        }

        item {
            val sectionTitle = when (selectedMarketFilter) {
                RadarMarketFilter.CARDS -> "Eventos de Faltas y Disciplina (${nonDuplicatePredictions.size})"
                RadarMarketFilter.CORNERS -> "Radar de Próximo Córner (${nonDuplicatePredictions.size})"
                RadarMarketFilter.SHOTS -> "Radar de Remates y A Puerta (${nonDuplicatePredictions.size})"
                RadarMarketFilter.GOALS -> "Radar de Próximo Gol (${nonDuplicatePredictions.size})"
                RadarMarketFilter.ALL -> "Otros Acontecimientos Probables (${nonDuplicatePredictions.size})"
            }
            Text(
                text = sectionTitle,
                style = MaterialTheme.typography.titleMedium,
                color = CrispWhite
            )
        }

        if (nonDuplicatePredictions.isEmpty() && (!showCardsModule || cardForecasts.isEmpty())) {
            item {
                EmptyDataNotice(
                    title = "Sin eventos en vivo para proyectar",
                    subtitle = "El radar predictivo calcula probabilidades dinámicas cuando hay partidos en directo con métricas estadísticas reales.",
                    icon = Icons.Filled.Radar
                )
            }
        } else {
            items(nonDuplicatePredictions, key = { "${it.matchId}_${it.eventType}_${it.window}" }) { pred ->
                RadarPredictionCard(
                    prediction = pred,
                    onLogPrediction = { onLogPrediction(pred) }
                )
            }
        }
    }
}

@Composable
fun ValueBetsScreen(
    diagnostics: FeedDiagnostics,
    valueBets: List<ValueBetOpportunity>,
    onRefresh: () -> Unit,
    onLogValueBet: (ValueBetOpportunity) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedConfidence by remember { mutableStateOf<ConfidenceLevel?>(null) }

    val baseEligibleBets = remember(valueBets) {
        valueBets.filter {
            it.confidence != ConfidenceLevel.BAJA && it.realDecimalOdds >= 1.50
        }
    }
    val highCount = remember(baseEligibleBets) {
        baseEligibleBets.count { it.confidence == ConfidenceLevel.ALTA }
    }
    val mediumCount = remember(baseEligibleBets) {
        baseEligibleBets.count { it.confidence == ConfidenceLevel.MEDIA }
    }

    val filteredBets = remember(baseEligibleBets, selectedConfidence) {
        when (selectedConfidence) {
            ConfidenceLevel.ALTA -> baseEligibleBets.filter { it.confidence == ConfidenceLevel.ALTA }
            ConfidenceLevel.MEDIA -> baseEligibleBets.filter { it.confidence == ConfidenceLevel.MEDIA }
            else -> baseEligibleBets
        }
    }

    val confirmedHigh = filteredBets.filter { it.isConfirmedValueBet && it.confidence == ConfidenceLevel.ALTA }
    val confirmedMedia = filteredBets.filter { it.isConfirmedValueBet && it.confidence == ConfidenceLevel.MEDIA }
    val rejected = filteredBets.filter { !it.isConfirmedValueBet }
        .sortedWith(compareBy<ValueBetOpportunity> { if (it.confidence == ConfidenceLevel.ALTA) 0 else 1 }.thenByDescending { it.expectedValue })

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ConnectionTelemetryBanner(diagnostics = diagnostics, onRefresh = onRefresh)
        }

        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = TacticalCard,
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Info, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Metodología y Niveles de Confianza", style = MaterialTheme.typography.titleSmall, color = ElectricCyan)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Probabilidad implícita = 1 / Cuota decimal • EV = (Probabilidad IA × Cuota) - 1\nFiltro activo: cuotas ≥ 1.50 con ventaja matemática EV > +3.0%.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateText
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ConfidenceLegendBox(
                            title = "Confianza Alta",
                            detail = "Muestra completa • Margen 3%",
                            accent = NeonPitchGreen,
                            container = DeepEmeraldContainer,
                            icon = Icons.Filled.Verified,
                            modifier = Modifier.weight(1f)
                        )
                        ConfidenceLegendBox(
                            title = "Confianza Media",
                            detail = "Datos parciales • Margen 5%",
                            accent = ElectricCyan,
                            container = ElectricCyan.copy(alpha = 0.12f),
                            icon = Icons.Filled.Speed,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedConfidence == null,
                    onClick = { selectedConfidence = null },
                    label = { Text("Todas (${baseEligibleBets.size})") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ElevatedCard,
                        selectedLabelColor = CrispWhite
                    ),
                    modifier = Modifier.testTag("vb_filter_all")
                )
                FilterChip(
                    selected = selectedConfidence == ConfidenceLevel.ALTA,
                    onClick = {
                        selectedConfidence = if (selectedConfidence == ConfidenceLevel.ALTA) null else ConfidenceLevel.ALTA
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Verified,
                            contentDescription = null,
                            tint = NeonPitchGreen,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("Confianza Alta ($highCount)") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = DeepEmeraldContainer,
                        selectedLabelColor = NeonPitchGreen
                    ),
                    modifier = Modifier.testTag("vb_filter_high")
                )
                FilterChip(
                    selected = selectedConfidence == ConfidenceLevel.MEDIA,
                    onClick = {
                        selectedConfidence = if (selectedConfidence == ConfidenceLevel.MEDIA) null else ConfidenceLevel.MEDIA
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Speed,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("Confianza Media ($mediumCount)") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ElectricCyan.copy(alpha = 0.16f),
                        selectedLabelColor = ElectricCyan
                    ),
                    modifier = Modifier.testTag("vb_filter_medium")
                )
            }
        }

        if (!diagnostics.oddsApiConfigured) {
            item {
                EmptyDataNotice(
                    title = "SIN CUOTAS DISPONIBLES",
                    subtitle = "No hay proveedor de cuotas conectado. Para comparar probabilidades reales contra casas de apuestas sin inventar cuotas, configura ODDS_API_KEY en el panel Secrets de AI Studio.",
                    icon = Icons.Filled.AttachMoney
                )
            }
        } else if (filteredBets.isEmpty()) {
            item {
                EmptyDataNotice(
                    title = "SIN MERCADOS CON CUOTA ≥ 1.50",
                    subtitle = "No hay oportunidades de confianza Alta o Media con cuotas decimales reales ≥ 1.50 para este filtro en este momento.",
                    icon = Icons.Filled.AttachMoney
                )
            }
        } else {
            if (confirmedHigh.isEmpty() && confirmedMedia.isEmpty()) {
                item {
                    Text(
                        text = "SIN VALUE BET DETECTADO",
                        style = MaterialTheme.typography.titleMedium,
                        color = AmberAlert
                    )
                }
            } else {
                if (confirmedHigh.isNotEmpty()) {
                    item {
                        ConfidenceSectionHeader(
                            title = "Value Bets Confirmados — Confianza Alta (${confirmedHigh.size})",
                            accent = NeonPitchGreen,
                            icon = Icons.Filled.Verified
                        )
                    }
                    items(confirmedHigh, key = { "alta_${it.matchId}_${it.marketName}_${it.selection}" }) { vb ->
                        ValueBetCard(opportunity = vb, onLogValueBet = { onLogValueBet(vb) })
                    }
                }

                if (confirmedMedia.isNotEmpty()) {
                    item {
                        ConfidenceSectionHeader(
                            title = "Value Bets Confirmados — Confianza Media (${confirmedMedia.size})",
                            accent = ElectricCyan,
                            icon = Icons.Filled.Speed
                        )
                    }
                    items(confirmedMedia, key = { "media_${it.matchId}_${it.marketName}_${it.selection}" }) { vb ->
                        ValueBetCard(opportunity = vb, onLogValueBet = { onLogValueBet(vb) })
                    }
                }
            }

            if (rejected.isNotEmpty()) {
                item {
                    Text(
                        text = "Mercados ≥ 1.50 Evaluados Sin Ventaja EV (${rejected.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = SlateText
                    )
                }
                items(rejected.take(12), key = { "rej_${it.confidence.name}_${it.matchId}_${it.marketName}_${it.selection}" }) { vb ->
                    ValueBetCard(opportunity = vb, onLogValueBet = { onLogValueBet(vb) })
                }
            }
        }
    }
}

@Composable
private fun ConfidenceLegendBox(
    title: String,
    detail: String,
    accent: Color,
    container: Color,
    icon: ImageVector,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = container,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = CrispWhite.copy(alpha = 0.85f)
            )
        }
    }
}

@Composable
private fun ConfidenceSectionHeader(
    title: String,
    accent: Color,
    icon: ImageVector
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 4.dp)
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = accent
        )
    }
}
