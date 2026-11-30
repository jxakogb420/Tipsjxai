package com.example

import com.example.data.firebase.PredictionLog
import com.example.data.firebase.PredictionStatus
import com.example.domain.engine.StatisticalPredictionEngine
import com.example.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class StatisticalEngineTest {

    @Test
    fun `value bet calculator computes implied prob and EV accurately`() {
        val comp = CompetitionCatalog.byId("eng_1")!!
        val match = MatchSnapshot(
            id = "espn_eng_1_999",
            competition = comp,
            season = "2026/27",
            roundOrMatchday = "J14",
            isKnockout = false,
            status = MatchStatus.LIVE,
            minute = 65,
            clockDisplay = "65'",
            homeTeamId = "1",
            homeTeamName = "Arsenal",
            homeShortName = "ARS",
            homeLogoUrl = null,
            awayTeamId = "2",
            awayTeamName = "Chelsea",
            awayShortName = "CHE",
            awayLogoUrl = null,
            homeScore = 1,
            awayScore = 1,
            halfTimeHomeScore = 1,
            halfTimeAwayScore = 0,
            startTimeIso = "",
            startTimeEpochMs = 0L,
            statsHome = TeamStats(possessionPct = 64, shotsTotal = 14, shotsOnTarget = 7, cornersTotal = 7),
            statsAway = TeamStats(possessionPct = 36, shotsTotal = 6, shotsOnTarget = 2, cornersTotal = 2),
            events = emptyList(),
            timeline = emptyList(),
            odds = BookmakerOdds(
                bookmakerName = "TestBook",
                sourceName = "The Odds API v4",
                updatedAtEpochMs = System.currentTimeMillis(),
                homeWin = 2.80,
                draw = 3.10,
                awayWin = 2.75,
                over25 = 1.65,
                under25 = 2.25
            ),
            lastUpdatedMs = System.currentTimeMillis(),
            dataSource = DataProviderSource.ESPN_LIVE,
            missingMetrics = emptyList()
        )

        val markets = StatisticalPredictionEngine.analyzeMarkets(match)
        val vbs = StatisticalPredictionEngine.detectValueBets(match, markets)
        assertTrue(vbs.isNotEmpty())
        val first = vbs.first()
        val expectedImplied = 1.0 / first.realDecimalOdds
        assertEquals(expectedImplied, first.impliedProbability, 1e-6)
        val expectedEv = (first.modelProbability * first.realDecimalOdds) - 1.0
        assertEquals(expectedEv, first.expectedValue, 1e-6)
    }

    @Test
    fun `missing odds returns empty value bets list without fabricating odds`() {
        val comp = CompetitionCatalog.byId("chi_1")!!
        val match = MatchSnapshot(
            id = "espn_chi_1_123",
            competition = comp,
            season = "2026",
            roundOrMatchday = "J20",
            isKnockout = false,
            status = MatchStatus.LIVE,
            minute = 50,
            clockDisplay = "50'",
            homeTeamId = "10",
            homeTeamName = "Colo-Colo",
            homeShortName = "CC",
            homeLogoUrl = null,
            awayTeamId = "11",
            awayTeamName = "U. de Chile",
            awayShortName = "UCH",
            awayLogoUrl = null,
            homeScore = 0,
            awayScore = 0,
            halfTimeHomeScore = 0,
            halfTimeAwayScore = 0,
            startTimeIso = "",
            startTimeEpochMs = 0L,
            statsHome = TeamStats(possessionPct = 55, shotsTotal = 8, shotsOnTarget = 3, cornersTotal = 5),
            statsAway = TeamStats(possessionPct = 45, shotsTotal = 5, shotsOnTarget = 1, cornersTotal = 2),
            events = emptyList(),
            timeline = emptyList(),
            odds = null,
            lastUpdatedMs = System.currentTimeMillis(),
            dataSource = DataProviderSource.ESPN_LIVE,
            missingMetrics = emptyList()
        )

        val markets = StatisticalPredictionEngine.analyzeMarkets(match)
        val vbs = StatisticalPredictionEngine.detectValueBets(match, markets)
        assertTrue(vbs.isEmpty())
    }

    @Test
    fun `brier score and log loss compute accurately from settled logs`() {
        val logs = listOf(
            PredictionLog(
                id = "1",
                modelProbability = 0.8,
                status = PredictionStatus.WON.name,
                outcome = 1L
            ),
            PredictionLog(
                id = "2",
                modelProbability = 0.2,
                status = PredictionStatus.LOST.name,
                outcome = 0L
            )
        )
        val perf = StatisticalPredictionEngine.computeModelPerformance(logs)
        assertEquals(2, perf.settledCount)
        assertEquals(0.04, perf.brierScore ?: -1.0, 1e-4)
        assertNotNull(perf.logLoss)
        assertEquals(0.5, perf.hitRate, 1e-4)
    }

    @Test
    fun `early live match without shots or cards telemetry excludes BAJA while keeping MEDIA markets`() {
        val comp = CompetitionCatalog.byId("esp_1")!!
        val earlyMatch = MatchSnapshot(
            id = "espn_esp_1_555",
            competition = comp,
            season = "2026/27",
            roundOrMatchday = "J10",
            isKnockout = false,
            status = MatchStatus.LIVE,
            minute = 5,
            clockDisplay = "5'",
            homeTeamId = "100",
            homeTeamName = "Real Madrid",
            homeShortName = "RMA",
            homeLogoUrl = null,
            awayTeamId = "101",
            awayTeamName = "Sevilla",
            awayShortName = "SEV",
            awayLogoUrl = null,
            homeScore = 0,
            awayScore = 0,
            halfTimeHomeScore = null,
            halfTimeAwayScore = null,
            startTimeIso = "",
            startTimeEpochMs = 0L,
            statsHome = TeamStats(),
            statsAway = TeamStats(),
            events = emptyList(),
            timeline = emptyList(),
            odds = BookmakerOdds(
                bookmakerName = "TestBook",
                sourceName = "The Odds API v4",
                updatedAtEpochMs = System.currentTimeMillis(),
                homeWin = 1.95,
                draw = 3.50,
                awayWin = 4.10,
                over25 = 1.90,
                under25 = 1.95
            ),
            lastUpdatedMs = System.currentTimeMillis(),
            dataSource = DataProviderSource.ESPN_LIVE,
            missingMetrics = listOf("Corners", "Shots")
        )

        val analyzed = StatisticalPredictionEngine.analyzeMarkets(earlyMatch)
        val filteredMarkets = analyzed.filter {
            it.confidence != ConfidenceLevel.BAJA &&
                it.fairOdds >= StatisticalPredictionEngine.MIN_MARKET_ODDS
        }
        assertTrue(filteredMarkets.none { it.confidence == ConfidenceLevel.BAJA })
        assertTrue(filteredMarkets.any { it.confidence == ConfidenceLevel.MEDIA && it.fairOdds >= 1.50 })
        val vbs = StatisticalPredictionEngine.detectValueBets(earlyMatch, filteredMarkets)
        assertTrue(vbs.all { it.confidence != ConfidenceLevel.BAJA && it.realDecimalOdds >= 1.50 })
    }

    @Test
    fun `minimum odds threshold accepts 1_58 with media or alta confidence and excludes below 1_50`() {
        val comp = CompetitionCatalog.byId("eng_1")!!
        val match = MatchSnapshot(
            id = "espn_eng_1_777",
            competition = comp,
            season = "2026/27",
            roundOrMatchday = "J22",
            isKnockout = false,
            status = MatchStatus.LIVE,
            minute = 65,
            clockDisplay = "65'",
            homeTeamId = "1",
            homeTeamName = "Arsenal",
            homeShortName = "ARS",
            homeLogoUrl = null,
            awayTeamId = "2",
            awayTeamName = "Chelsea",
            awayShortName = "CHE",
            awayLogoUrl = null,
            homeScore = 1,
            awayScore = 1,
            halfTimeHomeScore = 1,
            halfTimeAwayScore = 0,
            startTimeIso = "",
            startTimeEpochMs = 0L,
            statsHome = TeamStats(possessionPct = 64, shotsTotal = 14, shotsOnTarget = 7, cornersTotal = 7),
            statsAway = TeamStats(possessionPct = 36, shotsTotal = 6, shotsOnTarget = 2, cornersTotal = 2),
            events = emptyList(),
            timeline = emptyList(),
            odds = BookmakerOdds(
                bookmakerName = "TestBook",
                sourceName = "The Odds API v4",
                updatedAtEpochMs = System.currentTimeMillis(),
                homeWin = 1.35, // < 1.50 -> debe excluirse
                draw = 3.60,
                awayWin = 5.20,
                over25 = 1.58, // >= 1.50 y < 2.00 -> debe aceptarse
                under25 = 2.35
            ),
            lastUpdatedMs = System.currentTimeMillis(),
            dataSource = DataProviderSource.ESPN_LIVE,
            missingMetrics = emptyList()
        )

        val eligibleMarkets = StatisticalPredictionEngine.analyzeMarkets(match)
            .filter { it.confidence != ConfidenceLevel.BAJA }
        val vbs = StatisticalPredictionEngine.detectValueBets(match, eligibleMarkets)

        assertTrue(vbs.none { it.realDecimalOdds < 1.50 })
        assertTrue(vbs.any { it.selection == "Más de 2.5" && it.realDecimalOdds == 1.58 })
    }
}
