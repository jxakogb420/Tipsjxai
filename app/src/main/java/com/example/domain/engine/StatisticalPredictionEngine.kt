package com.example.domain.engine

import com.example.data.firebase.PredictionLog
import com.example.data.firebase.PredictionStatus
import com.example.domain.model.*
import kotlin.math.*

/**
 * Motor estadístico modular para análisis probabilístico de fútbol en tiempo real.
 *
 * Separa explícitamente los modelos por mercado y acontecimiento:
 * - Goles, remates, córners y ataques peligrosos: Proceso de Poisson dinámico no homogéneo + riesgos en competencia.
 * - Tarjetas y faltas: Regresión logística de riesgo disciplinario dependiente de estado del marcador y ritmo.
 * - Value Bets: Comparación matemática estricta contra cuotas decimales reales (1 / cuota, EV = P * cuota - 1).
 * - Cambios de ritmo: Análisis diferencial sobre ventanas reales de 5, 10 y 15 minutos almacenadas en Room.
 */
object StatisticalPredictionEngine {

    const val MIN_MARKET_ODDS = 1.50
    const val MIN_HIT_PROBABILITY = 0.65
    const val MAX_REASONABLE_MARKET_PROB = 0.90

    fun isAboveMinHitRate(probability: Double): Boolean =
        probability > MIN_HIT_PROBABILITY && (probability * 100.0).roundToInt() > 65

    fun generateRadarPredictions(
        match: MatchSnapshot,
        window: PredictionWindow,
        recentSnapshots: List<MatchTimePoint>
    ): List<RadarPrediction> {
        if (match.status != MatchStatus.LIVE && match.status != MatchStatus.HALFTIME) {
            return emptyList()
        }

        val elapsedMin = match.minute.coerceIn(1, 120).toDouble()
        val dt = window.minutes.toDouble()
        val matchTitle = "${match.homeShortName} vs ${match.awayShortName}"
        val compName = match.competition.name

        val homeGoals = match.homeScore ?: 0
        val awayGoals = match.awayScore ?: 0
        val goalDiff = abs(homeGoals - awayGoals)

        val homePoss = match.statsHome.possessionPct ?: 50
        val awayPoss = match.statsAway.possessionPct ?: (100 - homePoss)

        val homeShots = match.statsHome.shotsTotal
        val awayShots = match.statsAway.shotsTotal
        val homeSot = match.statsHome.shotsOnTarget
        val awaySot = match.statsAway.shotsOnTarget
        val homeCorners = match.statsHome.cornersTotal
        val awayCorners = match.statsAway.cornersTotal
        val homeFouls = match.statsHome.fouls
        val awayFouls = match.statsAway.fouls
        val homeYellows = match.statsHome.yellowCards ?: 0
        val awayYellows = match.statsAway.yellowCards ?: 0
        val homeReds = match.statsHome.redCards ?: 0
        val awayReds = match.statsAway.redCards ?: 0
        val homeDangerous = match.statsHome.dangerousAttacks
        val awayDangerous = match.statsAway.dangerousAttacks

        // Estado del partido (urgencia en marcadores cerrados)
        val lateGameMultiplier = when {
            elapsedMin >= 75.0 && goalDiff <= 1 -> 1.28
            elapsedMin >= 60.0 && goalDiff == 0 -> 1.16
            else -> 1.0
        }
        val redCardTempoFactor = if (homeReds + awayReds > 0) 1.18 else 1.0

        // Ventanas recientes (si hay historial temporal en Room)
        val delta5 = computeDelta(recentSnapshots, windowMinutes = 5)
        val delta10 = computeDelta(recentSnapshots, windowMinutes = 10)
        val delta15 = computeDelta(recentSnapshots, windowMinutes = 15)

        val predictions = mutableListOf<RadarPrediction>()

        // 1. MODELO DE CÓRNERS (Poisson Dinámico + Presión por Bandas/Remates)
        if (homeCorners != null && awayCorners != null) {
            val totalCorners = (homeCorners + awayCorners).toDouble()
            val obsRate = totalCorners / elapsedMin
            val priorRate = 10.2 / 90.0 // Media base competiciones de primer nivel
            val weightObs = (elapsedMin / (elapsedMin + 25.0))
            val recentCornerBoost = if (delta15 != null && (delta15.homeCorners + delta15.awayCorners) >= 3) 1.24 else 1.0
            val lambdaCorner = ((weightObs * obsRate) + ((1.0 - weightObs) * priorRate)) * lateGameMultiplier * recentCornerBoost

            val probCorner = poissonAtLeastOne(lambdaCorner, dt).coerceIn(0.04, 0.94)
            val homeShare = shareFromStats(
                homeVal = homeCorners + (homeShots ?: 0) * 0.4 + homePoss * 0.08,
                awayVal = awayCorners + (awayShots ?: 0) * 0.4 + awayPoss * 0.08
            )
            val favored = favoredSideFromShare(homeShare)
            val conf = confidenceFromSample(elapsedMin, hasRichStats = delta10 != null, signalStrength = lambdaCorner * dt)

            val drivers = buildList {
                add("$homeCorners - $awayCorners córners acumulados al minuto ${match.minute}'")
                if (delta15 != null) {
                    add("${delta15.homeCorners + delta15.awayCorners} córners registrados en los últimos 15 min")
                }
                if (homeShots != null && awayShots != null) {
                    add("${homeShots + awayShots} remates totales generando rechaces")
                }
                add("Posesión: $homePoss% Local / $awayPoss% Visitante")
            }

            predictions += RadarPrediction(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                minute = match.minute,
                eventType = RadarEventType.NEXT_CORNER,
                probability = probCorner,
                favoredSide = favored,
                window = window,
                confidence = conf,
                recentTrend = delta10?.let { "+${it.homeCorners + it.awayCorners} córners en 10 min" } ?: "Tasa acumulada ${formatRate(obsRate * 90)}/90'",
                justifications = drivers,
                methodology = "Poisson dinámico (λ=${formatRate(lambdaCorner)}/min) + Riesgos en competencia"
            )
        }

        // 2. MODELO DE REMATES Y REMATES A PUERTA
        if (homeShots != null && awayShots != null) {
            val totalShots = (homeShots + awayShots).toDouble()
            val obsShotRate = totalShots / elapsedMin
            val priorShotRate = 24.5 / 90.0
            val w = elapsedMin / (elapsedMin + 20.0)
            val lambdaShot = ((w * obsShotRate) + ((1.0 - w) * priorShotRate)) * lateGameMultiplier * redCardTempoFactor
            val probShot = poissonAtLeastOne(lambdaShot, dt).coerceIn(0.08, 0.96)

            val homeShotShare = shareFromStats(
                homeVal = homeShots.toDouble() + (homePoss * 0.12),
                awayVal = awayShots.toDouble() + (awayPoss * 0.12)
            )
            predictions += RadarPrediction(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                minute = match.minute,
                eventType = RadarEventType.NEXT_SHOT,
                probability = probShot,
                favoredSide = favoredSideFromShare(homeShotShare),
                window = window,
                confidence = confidenceFromSample(elapsedMin, delta5 != null, lambdaShot * dt),
                recentTrend = delta10?.let { "+${it.homeShots + it.awayShots} remates en 10 min" } ?: "Ritmo ${formatRate(obsShotRate * 90)} remates/90'",
                justifications = buildList {
                    add("Remates totales: $homeShots Local vs $awayShots Visitante")
                    if (homeSot != null && awaySot != null) {
                        add("Precisión a puerta: $homeSot Local / $awaySot Visitante")
                    }
                    add("Multiplicador de marcador (dif=$goalDiff): x${formatRate(lateGameMultiplier)}")
                },
                methodology = "Poisson dinámico de remates (λ=${formatRate(lambdaShot)}/min)"
            )

            if (homeSot != null && awaySot != null) {
                val totalSot = (homeSot + awaySot).toDouble()
                val obsSotRate = totalSot / elapsedMin
                val priorSotRate = 8.4 / 90.0
                val lambdaSot = ((w * obsSotRate) + ((1.0 - w) * priorSotRate)) * lateGameMultiplier
                val probSot = poissonAtLeastOne(lambdaSot, dt).coerceIn(0.04, 0.90)
                val sotShare = shareFromStats(homeSot + 0.5, awaySot + 0.5)
                predictions += RadarPrediction(
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = compName,
                    minute = match.minute,
                    eventType = RadarEventType.NEXT_SHOT_ON_TARGET,
                    probability = probSot,
                    favoredSide = favoredSideFromShare(sotShare),
                    window = window,
                    confidence = confidenceFromSample(elapsedMin, delta10 != null, lambdaSot * dt),
                    recentTrend = "Conversión a puerta: ${((totalSot / totalShots.coerceAtLeast(1.0)) * 100).roundToInt()}%",
                    justifications = listOf(
                        "$homeSot remates a puerta Local vs $awaySot Visitante",
                        "Tasa proyectada a puerta: ${formatRate(lambdaSot * 90)} por 90 min"
                    ),
                    methodology = "Poisson de remates a puerta (λ=${formatRate(lambdaSot)}/min)"
                )
            }
        }

        // 3. MODELO DE GOLES (Próximo Gol, Gol Local, Gol Visitante)
        val totalGoals = (homeGoals + awayGoals).toDouble()
        val homeXg = match.statsHome.expectedGoals
        val awayXg = match.statsAway.expectedGoals
        val homeAttackSignal = homeXg ?: ((homeSot ?: 1) * 0.28 + (homeShots ?: 3) * 0.06)
        val awayAttackSignal = awayXg ?: ((awaySot ?: 1) * 0.28 + (awayShots ?: 3) * 0.06)

        val baseGoalRate = 2.68 / 90.0
        val observedSignalRate = (homeAttackSignal + awayAttackSignal) / elapsedMin.coerceAtLeast(10.0)
        val wGoal = elapsedMin / (elapsedMin + 30.0)
        val redGoalMod = when {
            homeReds > awayReds -> 1.18
            awayReds > homeReds -> 1.18
            else -> 1.0
        }
        val lambdaGoalTotal = ((wGoal * observedSignalRate) + ((1.0 - wGoal) * baseGoalRate)) * lateGameMultiplier * redGoalMod
        val probNextGoal = poissonAtLeastOne(lambdaGoalTotal, dt).coerceIn(0.03, 0.82)

        val homeGoalShare = shareFromStats(
            homeVal = homeAttackSignal * (1.0 + awayReds * 0.22),
            awayVal = awayAttackSignal * (1.0 + homeReds * 0.22)
        )
        val lambdaHomeGoal = lambdaGoalTotal * homeGoalShare
        val lambdaAwayGoal = lambdaGoalTotal * (1.0 - homeGoalShare)

        val goalJustifications = buildList {
            if (homeXg != null && awayXg != null) {
                add("xG en vivo: ${formatRate(homeXg)} Local vs ${formatRate(awayXg)} Visitante")
            } else {
                add("Señal ofensiva (sin xG provisto): ${homeSot ?: 0} vs ${awaySot ?: 0} remates a puerta")
            }
            add("Marcador actual $homeGoals - $awayGoals al minuto ${match.minute}'")
            if (homeReds + awayReds > 0) add("Expulsiones activas: $homeReds Local / $awayReds Visitante")
        }

        predictions += RadarPrediction(
            matchId = match.id,
            matchTitle = matchTitle,
            competitionName = compName,
            minute = match.minute,
            eventType = RadarEventType.NEXT_GOAL,
            probability = probNextGoal,
            favoredSide = favoredSideFromShare(homeGoalShare),
            window = window,
            confidence = confidenceFromSample(elapsedMin, homeXg != null || homeSot != null, lambdaGoalTotal * dt),
            recentTrend = "Intensidad ofensiva conjunta: ${formatRate(lambdaGoalTotal * 90)} goles/90'",
            justifications = goalJustifications,
            methodology = "Poisson dinámico ponderado por xG/remates a puerta y estado de marcador"
        )

        predictions += RadarPrediction(
            matchId = match.id,
            matchTitle = matchTitle,
            competitionName = compName,
            minute = match.minute,
            eventType = RadarEventType.HOME_GOAL,
            probability = poissonAtLeastOne(lambdaHomeGoal, dt).coerceIn(0.02, 0.72),
            favoredSide = TeamSide.HOME,
            window = window,
            confidence = confidenceFromSample(elapsedMin, homeSot != null, lambdaHomeGoal * dt),
            recentTrend = "Cuota ofensiva Local: ${(homeGoalShare * 100).roundToInt()}%",
            justifications = goalJustifications,
            methodology = "Poisson específico equipo local (λ_H=${formatRate(lambdaHomeGoal)}/min)"
        )

        predictions += RadarPrediction(
            matchId = match.id,
            matchTitle = matchTitle,
            competitionName = compName,
            minute = match.minute,
            eventType = RadarEventType.AWAY_GOAL,
            probability = poissonAtLeastOne(lambdaAwayGoal, dt).coerceIn(0.02, 0.72),
            favoredSide = TeamSide.AWAY,
            window = window,
            confidence = confidenceFromSample(elapsedMin, awaySot != null, lambdaAwayGoal * dt),
            recentTrend = "Cuota ofensiva Visitante: ${((1.0 - homeGoalShare) * 100).roundToInt()}%",
            justifications = goalJustifications,
            methodology = "Poisson específico equipo visitante (λ_A=${formatRate(lambdaAwayGoal)}/min)"
        )

        // 4. MODELO INDEPENDIENTE DE DISCIPLINA (Próxima Tarjeta y Próxima Falta)
        val cardForecast = NextCardPredictionEngine.analyzeNextCard(
            match = match,
            window = window,
            recentSnapshots = recentSnapshots
        )
        if (cardForecast.hasSufficientData && cardForecast.anyCardProbability != null) {
            predictions += RadarPrediction(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                minute = match.minute,
                eventType = RadarEventType.NEXT_CARD,
                probability = cardForecast.anyCardProbability,
                favoredSide = cardForecast.highestRiskSide,
                window = window,
                confidence = cardForecast.confidence,
                recentTrend = cardForecast.recentTrendLabel,
                justifications = buildList {
                    cardForecast.indicators.take(4).forEach { ind ->
                        add("${ind.label}: ${ind.value}")
                    }
                },
                methodology = cardForecast.methodology
            )
        }

        if (homeFouls != null && awayFouls != null) {
            val foulRate = (homeFouls + awayFouls).toDouble() / elapsedMin
            val probFoul = poissonAtLeastOne(foulRate * (if (goalDiff <= 1 && elapsedMin > 65) 1.15 else 1.0), dt)
                .coerceIn(0.15, 0.96)
            predictions += RadarPrediction(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                minute = match.minute,
                eventType = RadarEventType.NEXT_FOUL,
                probability = probFoul,
                favoredSide = favoredSideFromShare(shareFromStats(homeFouls.toDouble(), awayFouls.toDouble())),
                window = window,
                confidence = confidenceFromSample(elapsedMin, true, foulRate * dt),
                recentTrend = "Frecuencia: ${formatRate(foulRate * 90)} faltas/90'",
                justifications = listOf(
                    "Faltas Local: $homeFouls | Visitante: $awayFouls",
                    "Ritmo medio cada ${formatRate(1.0 / foulRate.coerceAtLeast(0.05))} min"
                ),
                methodology = "Supervivencia exponencial de faltas (λ=${formatRate(foulRate)}/min)"
            )
        }

        // 5. ATAQUE PELIGROSO (cuando haya datos directos o aproximación verificable por remates/posesión)
        val dangerHome = homeDangerous?.toDouble()
        val dangerAway = awayDangerous?.toDouble()
        if (dangerHome != null && dangerAway != null) {
            val dangerRate = ((dangerHome + dangerAway) / elapsedMin) * lateGameMultiplier
            val probDanger = poissonAtLeastOne(dangerRate, dt).coerceIn(0.15, 0.96)
            predictions += RadarPrediction(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                minute = match.minute,
                eventType = RadarEventType.DANGEROUS_ATTACK,
                probability = probDanger,
                favoredSide = favoredSideFromShare(shareFromStats(dangerHome, dangerAway)),
                window = window,
                confidence = ConfidenceLevel.ALTA,
                recentTrend = "${dangerHome.toInt()} Local vs ${dangerAway.toInt()} Visitante ataques peligrosos",
                justifications = listOf(
                    "Ataques peligrosos medidos: ${dangerHome.toInt()} - ${dangerAway.toInt()}",
                    "Posesión territorial: $homePoss% - $awayPoss%"
                ),
                methodology = "Poisson de presión territorial directa"
            )
        }

        // 6. NINGÚN ACONTECIMIENTO RELEVANTE (probabilidad complementaria conjunta de calma)
        val maxRelevantProb = predictions.maxOfOrNull { it.probability } ?: 0.25
        val quietProb = (1.0 - maxRelevantProb).coerceIn(0.04, 0.88)
        predictions += RadarPrediction(
            matchId = match.id,
            matchTitle = matchTitle,
            competitionName = compName,
            minute = match.minute,
            eventType = RadarEventType.NO_RELEVANT_EVENT,
            probability = quietProb,
            favoredSide = TeamSide.NEUTRAL,
            window = window,
            confidence = if (elapsedMin >= 20) ConfidenceLevel.MEDIA else ConfidenceLevel.BAJA,
            recentTrend = if (quietProb > 0.5) "Ritmo bajo / posesión de control" else "Alta actividad esperada",
            justifications = listOf(
                "Complemento probabilístico frente al evento dominante (${(maxRelevantProb * 100).roundToInt()}%)",
                "Ventana analizada: ${window.label}"
            ),
            methodology = "Complemento de supervivencia conjunta sin evento crítico"
        )

        return predictions.sortedByDescending {
            if (it.eventType == RadarEventType.NO_RELEVANT_EVENT) -1.0 else it.probability
        }
    }

    /**
     * Analizador modular de mercados por categoría (Córners, Remates, Goles, Tarjetas, Otros).
     */
    fun analyzeMarkets(
        match: MatchSnapshot,
        homeHistory: TeamHistoricalProfile? = null,
        awayHistory: TeamHistoricalProfile? = null
    ): List<MarketAnalysis> {
        val matchTitle = "${match.homeShortName} vs ${match.awayShortName}"
        val compName = match.competition.name
        val isLive = match.status == MatchStatus.LIVE || match.status == MatchStatus.HALFTIME
        val elapsed = if (isLive) match.minute.coerceIn(1, 120).toDouble() else 0.0
        val remaining = (90.0 - elapsed).coerceAtLeast(2.0)

        val markets = mutableListOf<MarketAnalysis>()

        // --- MERCADOS DE CÓRNERS ---
        val homeCornersNow = match.statsHome.cornersTotal
        val awayCornersNow = match.statsAway.cornersTotal
        val histCornersHome = homeHistory?.avgCorners ?: 5.2
        val histCornersAway = awayHistory?.avgCorners ?: 4.6
        val priorTotalCorners = histCornersHome + histCornersAway

        val expectedRemainingCorners = if (isLive && homeCornersNow != null && awayCornersNow != null && elapsed >= 5.0) {
            val obsRate = (homeCornersNow + awayCornersNow) / elapsed
            val blendedRate = 0.65 * obsRate + 0.35 * (priorTotalCorners / 90.0)
            blendedRate * remaining
        } else {
            priorTotalCorners * (remaining / 90.0)
        }
        val currentCornersTotal = (homeCornersNow ?: 0) + (awayCornersNow ?: 0)
        val projectedTotalCorners = currentCornersTotal + expectedRemainingCorners
        val cornersNote = if (homeCornersNow == null && !isLive) {
            "Basado en promedios previos; sin datos en vivo aún."
        } else if (homeCornersNow == null) {
            "Estadística de córners en vivo no provista por la fuente."
        } else null

        listOf(8.5, 9.5, 10.5, 11.5).forEach { line ->
            val needed = (ceil(line).toInt() - currentCornersTotal).coerceAtLeast(0)
            if (needed > 0) {
                val probOver = poissonAtLeastK(expectedRemainingCorners, needed).coerceIn(0.03, 0.94)
                markets += MarketAnalysis(
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = compName,
                    category = MarketCategory.CORNERS,
                    marketName = "Total de córners",
                    selection = "Más de $line",
                    modelProbability = probOver,
                    fairOdds = 1.0 / probOver,
                    realDecimalOdds = if (line == 9.5) match.odds?.cornersOver95 else null,
                    confidence = if (homeCornersNow != null && elapsed >= 20) ConfidenceLevel.ALTA else ConfidenceLevel.MEDIA,
                    methodology = "Poisson compuesto de córners (proyección=${formatRate(projectedTotalCorners)})",
                    statisticalDrivers = listOf(
                        "Córners actuales: $currentCornersTotal",
                        "Proyección final del modelo: ${formatRate(projectedTotalCorners)}"
                    ),
                    dataSufficiencyNote = cornersNote
                )
                if (line >= 10.5) {
                    val probUnder = (1.0 - probOver).coerceIn(0.05, 0.94)
                    markets += MarketAnalysis(
                        matchId = match.id,
                        matchTitle = matchTitle,
                        competitionName = compName,
                        category = MarketCategory.CORNERS,
                        marketName = "Total de córners",
                        selection = "Menos de $line",
                        modelProbability = probUnder,
                        fairOdds = 1.0 / probUnder,
                        confidence = if (homeCornersNow != null && elapsed >= 20) ConfidenceLevel.ALTA else ConfidenceLevel.MEDIA,
                        methodology = "Poisson compuesto de córners (proyección=${formatRate(projectedTotalCorners)})",
                        statisticalDrivers = listOf(
                            "Córners actuales: $currentCornersTotal",
                            "Proyección final del modelo: ${formatRate(projectedTotalCorners)}"
                        ),
                        dataSufficiencyNote = cornersNote
                    )
                }
            }
        }

        // Córners por equipo y por tiempo
        val cornersConfidence = if (homeCornersNow != null && awayCornersNow != null && elapsed >= 20) {
            ConfidenceLevel.ALTA
        } else {
            ConfidenceLevel.MEDIA
        }
        val homeProjCorners = (homeCornersNow ?: 0) + expectedRemainingCorners * 0.54
        val awayProjCorners = (awayCornersNow ?: 0) + expectedRemainingCorners * 0.46
        markets += MarketAnalysis(
            matchId = match.id,
            matchTitle = matchTitle,
            competitionName = compName,
            category = MarketCategory.CORNERS,
            marketName = "Córners por equipo (${match.homeShortName})",
            selection = "Más de 4.5",
            modelProbability = poissonAtLeastK((homeProjCorners - (homeCornersNow ?: 0)).coerceAtLeast(0.1), (5 - (homeCornersNow ?: 0)).coerceAtLeast(0)),
            fairOdds = 1.0 / poissonAtLeastK((homeProjCorners - (homeCornersNow ?: 0)).coerceAtLeast(0.1), (5 - (homeCornersNow ?: 0)).coerceAtLeast(0)).coerceAtLeast(0.05),
            confidence = cornersConfidence,
            methodology = "Poisson específico equipo local",
            statisticalDrivers = listOf("Córners Local actual: ${homeCornersNow ?: 0}", "Proyección: ${formatRate(homeProjCorners)}"),
            dataSufficiencyNote = cornersNote
        )

        if (elapsed <= 45.0) {
            val rem1H = (45.0 - elapsed).coerceAtLeast(1.0)
            val cur1H = (match.statsHome.cornersFirstHalf ?: homeCornersNow ?: 0) + (match.statsAway.cornersFirstHalf ?: awayCornersNow ?: 0)
            val expRem1H = (priorTotalCorners * 0.46 / 45.0) * rem1H
            val p1H = poissonAtLeastK(expRem1H, (5 - cur1H).coerceAtLeast(0)).coerceIn(0.04, 0.96)
            val conf1H = if ((match.statsHome.cornersFirstHalf != null && match.statsAway.cornersFirstHalf != null && elapsed >= 15) ||
                (homeCornersNow != null && awayCornersNow != null && elapsed >= 20)
            ) ConfidenceLevel.ALTA else ConfidenceLevel.MEDIA
            markets += MarketAnalysis(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                category = MarketCategory.CORNERS,
                marketName = "Córners 1er tiempo",
                selection = "Más de 4.5 (1T)",
                modelProbability = p1H,
                fairOdds = 1.0 / p1H,
                confidence = conf1H,
                methodology = "Poisson segmentado 1er tiempo",
                statisticalDrivers = listOf("Córners 1T actuales: $cur1H", "Minutos restantes 1T: ${rem1H.toInt()}"),
                dataSufficiencyNote = if (match.statsHome.cornersFirstHalf == null && isLive) "Desglose 1T estimado desde total en vivo." else null
            )
        } else {
            val cur2H = (match.statsHome.cornersSecondHalf ?: 0) + (match.statsAway.cornersSecondHalf ?: 0)
            val expRem2H = (priorTotalCorners * 0.54 / 45.0) * remaining
            val p2H = poissonAtLeastK(expRem2H, (5 - cur2H).coerceAtLeast(0)).coerceIn(0.04, 0.96)
            val conf2H = if (match.statsHome.cornersSecondHalf != null && match.statsAway.cornersSecondHalf != null && elapsed >= 55) {
                ConfidenceLevel.ALTA
            } else {
                ConfidenceLevel.MEDIA
            }
            markets += MarketAnalysis(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                category = MarketCategory.CORNERS,
                marketName = "Córners 2do tiempo",
                selection = "Más de 4.5 (2T)",
                modelProbability = p2H,
                fairOdds = 1.0 / p2H,
                confidence = conf2H,
                methodology = "Poisson segmentado 2do tiempo",
                statisticalDrivers = listOf("Minutos restantes 2T: ${remaining.toInt()}"),
                dataSufficiencyNote = if (match.statsHome.cornersSecondHalf == null) "Desglose exacto de córners 2T no provisto por la fuente." else null
            )
        }

        // --- MERCADOS DE REMATES ---
        val hShots = match.statsHome.shotsTotal ?: 0
        val aShots = match.statsAway.shotsTotal ?: 0
        val hSot = match.statsHome.shotsOnTarget ?: 0
        val aSot = match.statsAway.shotsOnTarget ?: 0
        val hasShots = match.statsHome.shotsTotal != null && match.statsAway.shotsTotal != null
        val priorShots = (homeHistory?.avgShots ?: 12.8) + (awayHistory?.avgShots ?: 11.2)
        val expRemShots = if (isLive && hasShots && elapsed >= 5.0) {
            ((hShots + aShots) / elapsed * 0.65 + (priorShots / 90.0) * 0.35) * remaining
        } else {
            priorShots * (remaining / 90.0)
        }
        val shotsConfidence = when {
            hasShots && elapsed >= 15 -> ConfidenceLevel.ALTA
            !isLive || hasShots -> ConfidenceLevel.MEDIA
            else -> ConfidenceLevel.BAJA
        }
        listOf(23.5, 26.5).forEach { line ->
            val needed = (ceil(line).toInt() - (hShots + aShots)).coerceAtLeast(0)
            val probShotsOver = if (needed == 0) 0.99 else poissonAtLeastK(expRemShots, needed).coerceIn(0.04, 0.96)
            markets += MarketAnalysis(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                category = MarketCategory.SHOTS,
                marketName = "Remates totales",
                selection = "Más de $line",
                modelProbability = probShotsOver,
                fairOdds = 1.0 / probShotsOver,
                confidence = shotsConfidence,
                methodology = "Poisson de volumen de remates",
                statisticalDrivers = listOf("Remates actuales: ${hShots + aShots}", "Proyección: ${formatRate(hShots + aShots + expRemShots)}"),
                dataSufficiencyNote = if (!hasShots && isLive) "Remates totales no provistos por la fuente actual." else null
            )
        }

        val hasSot = match.statsHome.shotsOnTarget != null && match.statsAway.shotsOnTarget != null
        val priorSot = (homeHistory?.avgShotsOnTarget ?: 4.5) + (awayHistory?.avgShotsOnTarget ?: 3.9)
        val expRemSot = if (isLive && hasSot && elapsed >= 5.0) {
            ((hSot + aSot) / elapsed * 0.65 + (priorSot / 90.0) * 0.35) * remaining
        } else {
            priorSot * (remaining / 90.0)
        }
        val sotConfidence = when {
            hasSot && elapsed >= 15 -> ConfidenceLevel.ALTA
            !isLive || hasSot -> ConfidenceLevel.MEDIA
            else -> ConfidenceLevel.BAJA
        }
        listOf(8.5, 10.5).forEach { line ->
            val needed = (ceil(line).toInt() - (hSot + aSot)).coerceAtLeast(0)
            val probSotOver = if (needed == 0) 0.99 else poissonAtLeastK(expRemSot, needed).coerceIn(0.04, 0.96)
            markets += MarketAnalysis(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                category = MarketCategory.SHOTS,
                marketName = "Remates a puerta",
                selection = "Más de $line",
                modelProbability = probSotOver,
                fairOdds = 1.0 / probSotOver,
                confidence = sotConfidence,
                methodology = "Poisson de remates a puerta",
                statisticalDrivers = listOf("A puerta actuales: ${hSot + aSot}", "Proyección: ${formatRate(hSot + aSot + expRemSot)}"),
                dataSufficiencyNote = "Remates de jugadores individuales: requiere feed avanzado (no provisto)."
            )
        }

        // --- MERCADOS DE GOLES ---
        val hGoals = match.homeScore ?: 0
        val aGoals = match.awayScore ?: 0
        val curGoals = hGoals + aGoals
        val priorHomeG = homeHistory?.avgGoalsFor ?: 1.48
        val priorAwayG = awayHistory?.avgGoalsFor ?: 1.18

        val liveXgHome = match.statsHome.expectedGoals ?: (hSot * 0.28)
        val liveXgAway = match.statsAway.expectedGoals ?: (aSot * 0.28)
        val expRemGoalsHome = if (isLive && elapsed >= 8.0) {
            (0.5 * (liveXgHome / elapsed) + 0.5 * (priorHomeG / 90.0)) * remaining
        } else {
            priorHomeG * (remaining / 90.0)
        }
        val expRemGoalsAway = if (isLive && elapsed >= 8.0) {
            (0.5 * (liveXgAway / elapsed) + 0.5 * (priorAwayG / 90.0)) * remaining
        } else {
            priorAwayG * (remaining / 90.0)
        }
        val expRemGoalsTotal = expRemGoalsHome + expRemGoalsAway

        val goalMarketConfidence = if ((isLive && elapsed >= 20 && (hasSot || match.statsHome.expectedGoals != null)) ||
            (homeHistory != null && awayHistory != null)
        ) {
            ConfidenceLevel.ALTA
        } else {
            ConfidenceLevel.MEDIA
        }

        listOf(1.5, 2.5, 3.5).forEach { line ->
            val needed = (ceil(line).toInt() - curGoals).coerceAtLeast(0)
            if (needed > 0) {
                val probOver = poissonAtLeastK(expRemGoalsTotal, needed).coerceIn(0.03, 0.94)
                markets += MarketAnalysis(
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = compName,
                    category = MarketCategory.GOALS,
                    marketName = "Más/Menos goles",
                    selection = "Más de $line",
                    modelProbability = probOver,
                    fairOdds = 1.0 / probOver,
                    realDecimalOdds = if (line == 2.5) match.odds?.over25 else null,
                    confidence = goalMarketConfidence,
                    methodology = "Poisson bivariado independiente de goles",
                    statisticalDrivers = listOf(
                        "Goles actuales: $curGoals ($hGoals - $aGoals)",
                        "λ restante estimado: ${formatRate(expRemGoalsTotal)}"
                    )
                )
                if (line >= 2.5) {
                    val probUnder = (1.0 - probOver).coerceIn(0.04, 0.94)
                    markets += MarketAnalysis(
                        matchId = match.id,
                        matchTitle = matchTitle,
                        competitionName = compName,
                        category = MarketCategory.GOALS,
                        marketName = "Más/Menos goles",
                        selection = "Menos de $line",
                        modelProbability = probUnder,
                        fairOdds = 1.0 / probUnder,
                        realDecimalOdds = if (line == 2.5) match.odds?.under25 else null,
                        confidence = goalMarketConfidence,
                        methodology = "Poisson bivariado independiente de goles",
                        statisticalDrivers = listOf(
                            "Goles actuales: $curGoals ($hGoals - $aGoals)",
                            "λ restante estimado: ${formatRate(expRemGoalsTotal)}"
                        )
                    )
                }
            }
        }

        // Ambos equipos marcan (BTTS)
        if (!(hGoals > 0 && aGoals > 0)) {
            val pHomeScoresMore = if (hGoals > 0) 1.0 else (1.0 - exp(-expRemGoalsHome))
            val pAwayScoresMore = if (aGoals > 0) 1.0 else (1.0 - exp(-expRemGoalsAway))
            val probBtts = (pHomeScoresMore * pAwayScoresMore).coerceIn(0.04, 0.94)
            markets += MarketAnalysis(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                category = MarketCategory.GOALS,
                marketName = "Ambos equipos marcan (BTTS)",
                selection = "Sí",
                modelProbability = probBtts,
                fairOdds = 1.0 / probBtts,
                realDecimalOdds = match.odds?.bttsYes,
                confidence = goalMarketConfidence,
                methodology = "Producto Poisson de supervivencia independiente",
                statisticalDrivers = listOf(
                    "${match.homeShortName} prob. anotar: ${(pHomeScoresMore * 100).roundToInt()}%",
                    "${match.awayShortName} prob. anotar: ${(pAwayScoresMore * 100).roundToInt()}%"
                )
            )
            val probBttsNo = (1.0 - probBtts).coerceIn(0.04, 0.94)
            markets += MarketAnalysis(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                category = MarketCategory.GOALS,
                marketName = "Ambos equipos marcan (BTTS)",
                selection = "No",
                modelProbability = probBttsNo,
                fairOdds = 1.0 / probBttsNo,
                realDecimalOdds = match.odds?.bttsNo,
                confidence = goalMarketConfidence,
                methodology = "Producto Poisson de supervivencia independiente",
                statisticalDrivers = listOf(
                    "${match.homeShortName} prob. anotar: ${(pHomeScoresMore * 100).roundToInt()}%",
                    "${match.awayShortName} prob. anotar: ${(pAwayScoresMore * 100).roundToInt()}%"
                )
            )
        }

        // --- MERCADOS DE DISCIPLINA (TARJETAS) ---
        val hasCardTelemetry = match.statsHome.yellowCards != null &&
            match.statsAway.yellowCards != null &&
            match.statsHome.fouls != null &&
            match.statsAway.fouls != null
        val hY = match.statsHome.yellowCards ?: 0
        val aY = match.statsAway.yellowCards ?: 0
        val hR = match.statsHome.redCards ?: 0
        val aR = match.statsAway.redCards ?: 0
        val curCards = hY + aY + hR + aR
        val priorCards = (homeHistory?.avgCards ?: 2.1) + (awayHistory?.avgCards ?: 2.2)
        val tightnessBonus = if (abs(hGoals - aGoals) <= 1) 1.15 else 0.90
        val expRemCards = if (isLive && elapsed >= 10.0) {
            ((curCards / elapsed) * 0.55 + (priorCards / 90.0) * 0.45) * remaining * tightnessBonus
        } else {
            priorCards * (remaining / 90.0)
        }
        val cardsConfidence = when {
            isLive && elapsed >= 20 && hasCardTelemetry -> ConfidenceLevel.ALTA
            !isLive || hasCardTelemetry || elapsed >= 20 -> ConfidenceLevel.MEDIA
            else -> ConfidenceLevel.BAJA
        }
        listOf(3.5, 4.5, 5.5).forEach { line ->
            val needed = (ceil(line).toInt() - curCards).coerceAtLeast(0)
            if (needed > 0) {
                val probCardsOver = poissonAtLeastK(expRemCards, needed).coerceIn(0.04, 0.94)
                markets += MarketAnalysis(
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = compName,
                    category = MarketCategory.CARDS,
                    marketName = "Total de tarjetas",
                    selection = "Más de $line",
                    modelProbability = probCardsOver,
                    fairOdds = 1.0 / probCardsOver,
                    confidence = cardsConfidence,
                    methodology = "Modelo disciplinario ajustado por tensión del marcador",
                    statisticalDrivers = listOf(
                        "Tarjetas actuales: $curCards",
                        "Factor tensión marcador: x${formatRate(tightnessBonus)}"
                    )
                )
                if (line >= 4.5) {
                    val probCardsUnder = (1.0 - probCardsOver).coerceIn(0.04, 0.94)
                    markets += MarketAnalysis(
                        matchId = match.id,
                        matchTitle = matchTitle,
                        competitionName = compName,
                        category = MarketCategory.CARDS,
                        marketName = "Total de tarjetas",
                        selection = "Menos de $line",
                        modelProbability = probCardsUnder,
                        fairOdds = 1.0 / probCardsUnder,
                        confidence = cardsConfidence,
                        methodology = "Modelo disciplinario ajustado por tensión del marcador",
                        statisticalDrivers = listOf(
                            "Tarjetas actuales: $curCards",
                            "Factor tensión marcador: x${formatRate(tightnessBonus)}"
                        )
                    )
                }
            }
        }

        // --- OTROS MERCADOS (1X2, Doble Oportunidad) ---
        val outcomeConfidence = if ((isLive && elapsed >= 25 && (hasSot || match.statsHome.expectedGoals != null)) ||
            (homeHistory != null && awayHistory != null)
        ) {
            ConfidenceLevel.ALTA
        } else {
            ConfidenceLevel.MEDIA
        }
        val (pHomeWin, pDraw, pAwayWin) = compute1x2Probabilities(
            currentHomeGoals = hGoals,
            currentAwayGoals = aGoals,
            lambdaRemHome = expRemGoalsHome,
            lambdaRemAway = expRemGoalsAway
        )
        markets += MarketAnalysis(
            matchId = match.id,
            matchTitle = matchTitle,
            competitionName = compName,
            category = MarketCategory.OTHER,
            marketName = "Resultado del partido (1X2)",
            selection = "${match.homeShortName} (1)",
            modelProbability = pHomeWin,
            fairOdds = 1.0 / pHomeWin.coerceAtLeast(0.02),
            realDecimalOdds = match.odds?.homeWin,
            confidence = outcomeConfidence,
            methodology = "Matriz de resultados Poisson (k=0..8)",
            statisticalDrivers = listOf("1: ${(pHomeWin * 100).roundToInt()}% | X: ${(pDraw * 100).roundToInt()}% | 2: ${(pAwayWin * 100).roundToInt()}%")
        )
        markets += MarketAnalysis(
            matchId = match.id,
            matchTitle = matchTitle,
            competitionName = compName,
            category = MarketCategory.OTHER,
            marketName = "Resultado del partido (1X2)",
            selection = "${match.awayShortName} (2)",
            modelProbability = pAwayWin,
            fairOdds = 1.0 / pAwayWin.coerceAtLeast(0.02),
            realDecimalOdds = match.odds?.awayWin,
            confidence = outcomeConfidence,
            methodology = "Matriz de resultados Poisson (k=0..8)",
            statisticalDrivers = listOf("1: ${(pHomeWin * 100).roundToInt()}% | X: ${(pDraw * 100).roundToInt()}% | 2: ${(pAwayWin * 100).roundToInt()}%")
        )
        markets += MarketAnalysis(
            matchId = match.id,
            matchTitle = matchTitle,
            competitionName = compName,
            category = MarketCategory.OTHER,
            marketName = "Doble oportunidad",
            selection = "1X (${match.homeShortName} o Empate)",
            modelProbability = (pHomeWin + pDraw).coerceIn(0.05, 0.94),
            fairOdds = 1.0 / (pHomeWin + pDraw).coerceAtLeast(0.05),
            confidence = outcomeConfidence,
            methodology = "Suma de matriz Poisson P(Local) + P(Empate)",
            statisticalDrivers = listOf("Cobertura ante empate o triunfo local")
        )
        markets += MarketAnalysis(
            matchId = match.id,
            matchTitle = matchTitle,
            competitionName = compName,
            category = MarketCategory.OTHER,
            marketName = "Doble oportunidad",
            selection = "X2 (Empate o ${match.awayShortName})",
            modelProbability = (pDraw + pAwayWin).coerceIn(0.05, 0.94),
            fairOdds = 1.0 / (pDraw + pAwayWin).coerceAtLeast(0.05),
            confidence = outcomeConfidence,
            methodology = "Suma de matriz Poisson P(Empate) + P(Visitante)",
            statisticalDrivers = listOf("Cobertura ante empate o triunfo visitante")
        )

        return markets.sortedByDescending { it.modelProbability }
    }

    /**
     * Detector estricto de Picks > 65% con valor contra cuotas reales >= 1.50:
     * Nunca inventa cuotas. Ordenado de mayor a menor % de acierto.
     */
    fun detectValueBets(match: MatchSnapshot, markets: List<MarketAnalysis>): List<ValueBetOpportunity> {
        val odds = match.odds ?: return emptyList()
        val matchTitle = "${match.homeShortName} vs ${match.awayShortName}"
        val compName = match.competition.name
        val results = mutableListOf<ValueBetOpportunity>()

        fun evaluate(marketName: String, selection: String, realOdds: Double?, modelProb: Double, conf: ConfidenceLevel, methodology: String) {
            if (realOdds == null || realOdds < MIN_MARKET_ODDS) return
            if (!isAboveMinHitRate(modelProb) || conf == ConfidenceLevel.BAJA) return
            val implied = 1.0 / realOdds
            val diff = modelProb - implied
            val ev = (modelProb * realOdds) - 1.0
            val uncertaintyPenalty = when (conf) {
                ConfidenceLevel.ALTA -> 0.03
                ConfidenceLevel.MEDIA -> 0.05
                ConfidenceLevel.BAJA -> 0.08
            }
            val safetyMargin = diff - uncertaintyPenalty
            val confirmed = ev > 0.03 && safetyMargin > 0.0 && conf != ConfidenceLevel.BAJA
            results += ValueBetOpportunity(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                marketName = marketName,
                selection = selection,
                bookmaker = odds.bookmakerName,
                oddsUpdatedAtMs = odds.updatedAtEpochMs,
                realDecimalOdds = realOdds,
                impliedProbability = implied,
                modelProbability = modelProb,
                probabilityDifference = diff,
                expectedValue = ev,
                safetyMargin = safetyMargin,
                confidence = conf,
                isConfirmedValueBet = confirmed,
                statusLabel = if (confirmed) "VALUE BET CONFIRMADO" else "PICK > 65% SIN EV EXTRA",
                methodology = methodology
            )
        }

        val over25 = markets.firstOrNull { it.marketName == "Más/Menos goles" && it.selection == "Más de 2.5" }
        val under25 = markets.firstOrNull { it.marketName == "Más/Menos goles" && it.selection == "Menos de 2.5" }
        val home1 = markets.firstOrNull { it.marketName == "Resultado del partido (1X2)" && it.selection.endsWith("(1)") }
        val away2 = markets.firstOrNull { it.marketName == "Resultado del partido (1X2)" && it.selection.endsWith("(2)") }
        val corners95 = markets.firstOrNull { it.marketName == "Total de córners" && it.selection == "Más de 9.5" }
        val bttsYes = markets.firstOrNull { it.marketName.startsWith("Ambos equipos marcan") && it.selection == "Sí" }
        val bttsNo = markets.firstOrNull { it.marketName.startsWith("Ambos equipos marcan") && it.selection == "No" }

        if (home1 != null) {
            evaluate("Resultado 1X2", "${match.homeShortName} (1)", odds.homeWin, home1.modelProbability, home1.confidence, home1.methodology)
        }
        if (away2 != null) {
            evaluate("Resultado 1X2", "${match.awayShortName} (2)", odds.awayWin, away2.modelProbability, away2.confidence, away2.methodology)
        }
        if (over25 != null) {
            evaluate("Más/Menos 2.5 Goles", "Más de 2.5", odds.over25, over25.modelProbability, over25.confidence, over25.methodology)
        }
        if (under25 != null) {
            evaluate("Más/Menos 2.5 Goles", "Menos de 2.5", odds.under25, under25.modelProbability, under25.confidence, under25.methodology)
        } else if (over25 != null) {
            evaluate("Más/Menos 2.5 Goles", "Menos de 2.5", odds.under25, 1.0 - over25.modelProbability, over25.confidence, over25.methodology)
        }
        if (bttsYes != null) {
            evaluate("Ambos Marcan", "Sí", odds.bttsYes, bttsYes.modelProbability, bttsYes.confidence, bttsYes.methodology)
        }
        if (bttsNo != null) {
            evaluate("Ambos Marcan", "No", odds.bttsNo, bttsNo.modelProbability, bttsNo.confidence, bttsNo.methodology)
        }
        if (corners95 != null) {
            evaluate("Córners 9.5", "Más de 9.5", odds.cornersOver95, corners95.modelProbability, corners95.confidence, corners95.methodology)
        }

        return results.sortedWith(
            compareByDescending<ValueBetOpportunity> { it.modelProbability }
                .thenByDescending { it.expectedValue }
        )
    }

    /**
     * Radar de cambios de ritmo basado exclusivamente en deltas reales de ventanas de 5, 10 y 15 minutos.
     * No genera alertas sin respaldo estadístico real.
     */
    fun detectMomentumAlerts(
        match: MatchSnapshot,
        snapshots: List<MatchTimePoint>
    ): List<MomentumAlert> {
        if (match.status != MatchStatus.LIVE || snapshots.size < 2) return emptyList()
        val matchTitle = "${match.homeShortName} vs ${match.awayShortName}"
        val alerts = mutableListOf<MomentumAlert>()
        val delta10 = computeDelta(snapshots, 10)
        val delta15 = computeDelta(snapshots, 15)

        if (delta10 != null) {
            val homeBurst = delta10.homeShots + delta10.homeDangerousAttacks / 3
            val awayBurst = delta10.awayShots + delta10.awayDangerousAttacks / 3

            if (homeBurst >= 4 && homeBurst >= awayBurst * 2) {
                alerts += MomentumAlert(
                    id = "${match.id}_mom_h_10",
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = match.competition.name,
                    windowMinutes = 10,
                    title = "ALERTA DE PRESIÓN OFENSIVA",
                    description = "${match.homeTeamName} aceleró su producción ofensiva en los últimos 10 minutos (+${delta10.homeShots} remates).",
                    favoredSide = TeamSide.HOME,
                    severity = if (homeBurst >= 6) AlertSeverity.HIGH else AlertSeverity.MODERATE,
                    statisticalBasis = listOf(
                        "+${delta10.homeShots} remates locales en 10 min",
                        "+${delta10.homeCorners} córners locales en 10 min"
                    ),
                    detectedAtMs = System.currentTimeMillis()
                )
            } else if (awayBurst >= 4 && awayBurst >= homeBurst * 2) {
                alerts += MomentumAlert(
                    id = "${match.id}_mom_a_10",
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = match.competition.name,
                    windowMinutes = 10,
                    title = "ALERTA DE PRESIÓN OFENSIVA",
                    description = "${match.awayTeamName} aumentó sus remates y presión territorial durante los últimos 10 minutos (+${delta10.awayShots} remates).",
                    favoredSide = TeamSide.AWAY,
                    severity = if (awayBurst >= 6) AlertSeverity.HIGH else AlertSeverity.MODERATE,
                    statisticalBasis = listOf(
                        "+${delta10.awayShots} remates visitantes en 10 min",
                        "+${delta10.awayCorners} córners visitantes en 10 min"
                    ),
                    detectedAtMs = System.currentTimeMillis()
                )
            }
        }

        if (delta15 != null) {
            val totalNewCorners = delta15.homeCorners + delta15.awayCorners
            if (totalNewCorners >= 4) {
                val side = if (delta15.homeCorners >= delta15.awayCorners) TeamSide.HOME else TeamSide.AWAY
                alerts += MomentumAlert(
                    id = "${match.id}_cor_15",
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = match.competition.name,
                    windowMinutes = 15,
                    title = "AUMENTO SIGNIFICATIVO DE CÓRNERS",
                    description = "Se registraron $totalNewCorners córners en los últimos 15 minutos (${delta15.homeCorners} Local / ${delta15.awayCorners} Visitante).",
                    favoredSide = side,
                    severity = AlertSeverity.HIGH,
                    statisticalBasis = listOf(
                        "$totalNewCorners córners en ventana de 15 min",
                        "Presión por bandas sostenida"
                    ),
                    detectedAtMs = System.currentTimeMillis()
                )
            }
        }

        val homePoss = match.statsHome.possessionPct
        if (homePoss != null && match.minute >= 20 && (homePoss >= 65 || homePoss <= 35)) {
            val domSide = if (homePoss >= 65) TeamSide.HOME else TeamSide.AWAY
            val domTeam = if (homePoss >= 65) match.homeTeamName else match.awayTeamName
            val domPct = max(homePoss, 100 - homePoss)
            alerts += MomentumAlert(
                id = "${match.id}_dom_${match.minute / 10}",
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = match.competition.name,
                windowMinutes = 15,
                title = "DOMINIO TERRITORIAL MARCADO",
                description = "$domTeam mantiene el $domPct% de posesión efectiva al minuto ${match.minute}'.",
                favoredSide = domSide,
                severity = AlertSeverity.INFO,
                statisticalBasis = listOf(
                    "Posesión $domPct% vs ${100 - domPct}%",
                    "Control sostenido de campo"
                ),
                detectedAtMs = System.currentTimeMillis()
            )
        }

        val cardForecast5m = NextCardPredictionEngine.analyzeNextCard(
            match = match,
            window = PredictionWindow.MIN_5,
            recentSnapshots = snapshots
        )
        alerts += NextCardPredictionEngine.detectDisciplinaryAlerts(
            match = match,
            snapshots = snapshots,
            forecast5m = cardForecast5m
        )

        return alerts
    }

    /**
     * Calcula métricas reales de calibración y validación a partir de predicciones registradas en Firestore.
     */
    fun computeModelPerformance(logs: List<PredictionLog>): ModelPerformanceSummary {
        val settled = logs.filter {
            val st = it.statusEnum()
            (st == PredictionStatus.WON || st == PredictionStatus.LOST) && it.outcome != null
        }
        val pendingCount = logs.count { it.statusEnum() == PredictionStatus.PENDING }
        val wonCount = settled.count { it.statusEnum() == PredictionStatus.WON }
        val lostCount = settled.count { it.statusEnum() == PredictionStatus.LOST }

        val brier = if (settled.isNotEmpty()) {
            settled.map { log ->
                val y = (log.outcome ?: 0L).toDouble()
                val p = log.modelProbability.coerceIn(0.0, 1.0)
                (p - y).pow(2.0)
            }.average()
        } else null

        val logLoss = if (settled.isNotEmpty()) {
            settled.map { log ->
                val y = (log.outcome ?: 0L).toDouble()
                val p = log.modelProbability.coerceIn(1e-6, 1.0 - 1e-6)
                -(y * ln(p) + (1.0 - y) * ln(1.0 - p))
            }.average()
        } else null

        val hitRate = if (settled.isNotEmpty()) wonCount.toDouble() / settled.size else 0.0
        val evLogs = logs.mapNotNull { it.expectedValue }
        val avgEv = if (evLogs.isNotEmpty()) evLogs.average() else null

        val settledWithOdds = settled.filter { it.decimalOdds != null && it.decimalOdds > 1.0 }
        val roi = if (settledWithOdds.isNotEmpty()) {
            val profit = settledWithOdds.sumOf { log ->
                if (log.statusEnum() == PredictionStatus.WON) (log.decimalOdds!! - 1.0) else -1.0
            }
            (profit / settledWithOdds.size.toDouble()) * 100.0
        } else null

        val bucketRanges = listOf(
            0.0 to 0.2,
            0.2 to 0.4,
            0.4 to 0.6,
            0.6 to 0.8,
            0.8 to 1.01
        )
        val buckets = bucketRanges.mapIndexed { idx, (low, high) ->
            val inBucket = settled.filter { it.modelProbability >= low && it.modelProbability < high }
            val label = "${(low * 100).toInt()}-${min(100, (high * 100).toInt())}%"
            val actual = if (inBucket.isNotEmpty()) {
                inBucket.map { (it.outcome ?: 0L).toDouble() }.average()
            } else 0.0
            CalibrationBucket(
                label = label,
                midpointProb = (low + min(1.0, high)) / 2.0,
                actualHitRate = actual,
                sampleCount = inBucket.size
            )
        }

        return ModelPerformanceSummary(
            totalLogged = logs.size,
            settledCount = settled.size,
            pendingCount = pendingCount,
            wonCount = wonCount,
            lostCount = lostCount,
            hitRate = hitRate,
            brierScore = brier,
            logLoss = logLoss,
            averageExpectedValue = avgEv,
            simulatedRoiPct = roi,
            calibrationBuckets = buckets
        )
    }

    // --- FUNCIONES MATEMÁTICAS AUXILIARES ---

    private fun poissonAtLeastOne(lambdaPerMin: Double, minutes: Double): Double {
        val mu = (lambdaPerMin * minutes).coerceAtLeast(0.0)
        return 1.0 - exp(-mu)
    }

    private fun poissonAtLeastK(mean: Double, k: Int): Double {
        if (k <= 0) return 1.0
        val mu = mean.coerceAtLeast(0.001)
        var cdf = 0.0
        var term = exp(-mu)
        for (i in 0 until k) {
            cdf += term
            term *= mu / (i + 1).toDouble()
        }
        return (1.0 - cdf).coerceIn(0.0, 1.0)
    }

    private fun compute1x2Probabilities(
        currentHomeGoals: Int,
        currentAwayGoals: Int,
        lambdaRemHome: Double,
        lambdaRemAway: Double
    ): Triple<Double, Double, Double> {
        val maxG = 7
        val pHome = DoubleArray(maxG + 1)
        val pAway = DoubleArray(maxG + 1)
        for (i in 0..maxG) {
            pHome[i] = poissonPmf(lambdaRemHome.coerceAtLeast(0.01), i)
            pAway[i] = poissonPmf(lambdaRemAway.coerceAtLeast(0.01), i)
        }
        var win = 0.0
        var draw = 0.0
        var loss = 0.0
        for (hg in 0..maxG) {
            for (ag in 0..maxG) {
                val p = pHome[hg] * pAway[ag]
                val finalH = currentHomeGoals + hg
                val finalA = currentAwayGoals + ag
                when {
                    finalH > finalA -> win += p
                    finalH == finalA -> draw += p
                    else -> loss += p
                }
            }
        }
        val total = (win + draw + loss).coerceAtLeast(1e-9)
        return Triple(win / total, draw / total, loss / total)
    }

    private fun poissonPmf(mu: Double, k: Int): Double {
        var logFactorial = 0.0
        for (i in 2..k) logFactorial += ln(i.toDouble())
        return exp(k * ln(mu) - mu - logFactorial)
    }

    private fun sigmoid(z: Double): Double = 1.0 / (1.0 + exp(-z))

    private fun shareFromStats(homeVal: Double, awayVal: Double): Double {
        val total = homeVal + awayVal
        return if (total <= 0.001) 0.5 else (homeVal / total).coerceIn(0.15, 0.85)
    }

    private fun favoredSideFromShare(homeShare: Double): TeamSide = when {
        homeShare >= 0.54 -> TeamSide.HOME
        homeShare <= 0.46 -> TeamSide.AWAY
        else -> TeamSide.NEUTRAL
    }

    private fun confidenceFromSample(
        elapsedMin: Double,
        hasRichStats: Boolean,
        signalStrength: Double
    ): ConfidenceLevel {
        val score = (if (elapsedMin >= 30.0) 2 else if (elapsedMin >= 15.0) 1 else 0) +
            (if (hasRichStats) 1 else 0) +
            (if (signalStrength >= 0.35) 1 else 0)
        return when {
            score >= 3 -> ConfidenceLevel.ALTA
            score >= 2 -> ConfidenceLevel.MEDIA
            else -> ConfidenceLevel.BAJA
        }
    }

    private data class SnapshotDelta(
        val homeCorners: Int,
        val awayCorners: Int,
        val homeShots: Int,
        val awayShots: Int,
        val homeDangerousAttacks: Int,
        val awayDangerousAttacks: Int
    )

    private fun computeDelta(snapshots: List<MatchTimePoint>, windowMinutes: Int): SnapshotDelta? {
        if (snapshots.size < 2) return null
        val sorted = snapshots.sortedBy { it.minute }
        val latest = sorted.last()
        val targetMinute = (latest.minute - windowMinutes).coerceAtLeast(0)
        val baseline = sorted.lastOrNull { it.minute <= targetMinute } ?: sorted.first()
        if (latest.minute - baseline.minute < 2) return null
        return SnapshotDelta(
            homeCorners = (latest.homeCorners - baseline.homeCorners).coerceAtLeast(0),
            awayCorners = (latest.awayCorners - baseline.awayCorners).coerceAtLeast(0),
            homeShots = (latest.homeShots - baseline.homeShots).coerceAtLeast(0),
            awayShots = (latest.awayShots - baseline.awayShots).coerceAtLeast(0),
            homeDangerousAttacks = (latest.homeDangerousAttacks - baseline.homeDangerousAttacks).coerceAtLeast(0),
            awayDangerousAttacks = (latest.awayDangerousAttacks - baseline.awayDangerousAttacks).coerceAtLeast(0)
        )
    }

    private fun formatRate(value: Double): String =
        ((value * 100.0).roundToInt() / 100.0).toString()
}
