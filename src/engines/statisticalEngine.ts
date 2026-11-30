import {
  CalibrationBucket,
  ConfidenceLevel,
  MarketAnalysis,
  MatchSnapshot,
  MatchTimePoint,
  ModelPerformanceSummary,
  MomentumAlert,
  PredictionLog,
  PredictionWindow,
  RadarPrediction,
  TeamHistoricalProfile,
  TeamSide,
  ValueBetOpportunity
} from '../types/radar';
import { analyzeNextCard, detectDisciplinaryAlerts } from './nextCardEngine';

export const MIN_VALUE_BET_EV = 0.03;
export const MIN_MARKET_ODDS = 1.5;
export const MIN_HIT_PROBABILITY = 0.65;
export const MAX_REASONABLE_MARKET_PROB = 0.9;

export const isAboveMinHitRate = (probability: number): boolean =>
  probability > MIN_HIT_PROBABILITY && Math.round(probability * 100) > 65;

const clamp = (v: number, lo: number, hi: number) => Math.max(lo, Math.min(hi, v));
const fmt = (v: number) => v.toFixed(2);
const poissonAtLeastOne = (lambdaPerMin: number, dt: number) =>
  1 - Math.exp(-Math.max(0, lambdaPerMin) * dt);

function factorial(n: number): number {
  let r = 1;
  for (let i = 2; i <= n; i++) r *= i;
  return r;
}

function poissonPmf(lambda: number, k: number): number {
  if (lambda <= 0) return k === 0 ? 1 : 0;
  return (Math.exp(-lambda) * Math.pow(lambda, k)) / factorial(k);
}

function poissonAtLeastK(lambda: number, kMin: number): number {
  if (kMin <= 0) return 1;
  let sumLess = 0;
  for (let k = 0; k < kMin; k++) sumLess += poissonPmf(lambda, k);
  return clamp(1 - sumLess, 0, 1);
}

function shareFromStats(homeVal: number, awayVal: number): number {
  const total = homeVal + awayVal;
  if (total <= 0) return 0.5;
  return clamp(homeVal / total, 0.15, 0.85);
}

function favoredSideFromShare(homeShare: number): TeamSide {
  if (homeShare >= 0.54) return 'HOME';
  if (homeShare <= 0.46) return 'AWAY';
  return 'NEUTRAL';
}

function confidenceFromSample(
  elapsedMin: number,
  hasDirectMetric: boolean,
  expectedEventsInWindow: number
): ConfidenceLevel {
  if (hasDirectMetric && elapsedMin >= 20 && expectedEventsInWindow >= 0.25) return 'Alta';
  if (hasDirectMetric || elapsedMin >= 10) return 'Media';
  return 'Baja';
}

function computeDelta(snapshots: MatchTimePoint[], windowMin: number) {
  if (snapshots.length < 2) return null;
  const sorted = [...snapshots].sort((a, b) => a.minute - b.minute);
  const latest = sorted[sorted.length - 1];
  const target = Math.max(0, latest.minute - windowMin);
  let base = sorted[0];
  for (const s of sorted) {
    if (s.minute <= target) base = s;
  }
  const span = latest.minute - base.minute;
  if (span < 2) return null;
  return {
    homeCorners: Math.max(0, latest.homeCorners - base.homeCorners),
    awayCorners: Math.max(0, latest.awayCorners - base.awayCorners),
    homeShots: Math.max(0, latest.homeShots - base.homeShots),
    awayShots: Math.max(0, latest.awayShots - base.awayShots),
    homeDangerousAttacks: Math.max(0, latest.homeDangerousAttacks - base.homeDangerousAttacks),
    awayDangerousAttacks: Math.max(0, latest.awayDangerousAttacks - base.awayDangerousAttacks),
    spanMinutes: span
  };
}

export function generateRadarPredictions(
  match: MatchSnapshot,
  window: PredictionWindow,
  recentSnapshots: MatchTimePoint[]
): RadarPrediction[] {
  if (match.status !== 'LIVE' && match.status !== 'HALFTIME') return [];

  const elapsedMin = Math.max(5, match.minute);
  const dt = window;
  const matchTitle = `${match.homeShortName} vs ${match.awayShortName}`;
  const compName = match.competition.name;

  const homeShots = match.statsHome.shotsTotal ?? null;
  const awayShots = match.statsAway.shotsTotal ?? null;
  const homeSot = match.statsHome.shotsOnTarget ?? null;
  const awaySot = match.statsAway.shotsOnTarget ?? null;
  const homeCorners = match.statsHome.cornersTotal ?? null;
  const awayCorners = match.statsAway.cornersTotal ?? null;
  const homeFouls = match.statsHome.fouls ?? null;
  const awayFouls = match.statsAway.fouls ?? null;
  const homeReds = match.statsHome.redCards ?? 0;
  const awayReds = match.statsAway.redCards ?? 0;
  const homeDangerous = match.statsHome.dangerousAttacks ?? null;
  const awayDangerous = match.statsAway.dangerousAttacks ?? null;
  const homePoss = match.statsHome.possessionPct ?? 50;
  const awayPoss = match.statsAway.possessionPct ?? 100 - homePoss;

  const homeGoals = match.homeScore ?? 0;
  const awayGoals = match.awayScore ?? 0;
  const goalDiff = Math.abs(homeGoals - awayGoals);
  const lateGameMultiplier = elapsedMin >= 72 && goalDiff <= 1 ? 1.24 : elapsedMin >= 58 ? 1.1 : 1.0;

  const delta10 = computeDelta(recentSnapshots, 10);
  const predictions: RadarPrediction[] = [];

  // 1. Próximo córner
  const cornerRateBase = 10.1 / 90.0;
  const observedCornerRate =
    homeCorners != null && awayCorners != null ? (homeCorners + awayCorners) / elapsedMin : null;
  const cornerWindowBoost =
    delta10 && delta10.homeCorners + delta10.awayCorners >= 3 ? 1.28 : 1.0;
  const lambdaCorner =
    (observedCornerRate != null
      ? 0.7 * observedCornerRate + 0.3 * cornerRateBase
      : cornerRateBase) *
    lateGameMultiplier *
    cornerWindowBoost;
  const probNextCorner = clamp(poissonAtLeastOne(lambdaCorner, dt), 0.06, 0.94);
  const homeCornerShare = shareFromStats(
    (homeCorners ?? 0) + homePoss / 25,
    (awayCorners ?? 0) + awayPoss / 25
  );

  predictions.push({
    matchId: match.id,
    matchTitle,
    competitionName: compName,
    minute: match.minute,
    eventType: 'NEXT_CORNER',
    probability: probNextCorner,
    favoredSide: favoredSideFromShare(homeCornerShare),
    window,
    confidence: confidenceFromSample(elapsedMin, observedCornerRate != null, lambdaCorner * dt),
    recentTrend: delta10
      ? `+${delta10.homeCorners + delta10.awayCorners} córners en últimos ${delta10.spanMinutes} min`
      : `Ritmo actual: ${fmt(lambdaCorner * 90)} córners/90'`,
    justifications: [
      observedCornerRate != null
        ? `Córners acumulados: ${homeCorners} Local / ${awayCorners} Visitante`
        : 'Sin córners en vivo del feed; tasa base ajustada por posesión',
      `Tasa proyectada λ=${fmt(lambdaCorner * 90)} córners/90 min`,
      lateGameMultiplier > 1.05
        ? `Factor tramo decisivo x${fmt(lateGameMultiplier)} por marcador (${homeGoals}-${awayGoals})`
        : `Posesión territorial: ${homePoss}% vs ${awayPoss}%`
    ],
    methodology: `Modelo Poisson no homogéneo (λ=${fmt(lambdaCorner)}/min)`
  });

  // 2. Próximo remate y remate a puerta
  if (homeShots != null && awayShots != null) {
    const shotRate = ((homeShots + awayShots) / elapsedMin) * lateGameMultiplier;
    const probShot = clamp(poissonAtLeastOne(shotRate, dt), 0.12, 0.96);
    const homeShotShare = shareFromStats(homeShots, awayShots);

    predictions.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      minute: match.minute,
      eventType: 'NEXT_SHOT',
      probability: probShot,
      favoredSide: favoredSideFromShare(homeShotShare),
      window,
      confidence: confidenceFromSample(elapsedMin, true, shotRate * dt),
      recentTrend: delta10
        ? `+${delta10.homeShots + delta10.awayShots} remates en últimos ${delta10.spanMinutes} min`
        : `Frecuencia actual: ${fmt(shotRate * 90)} remates/90'`,
      justifications: [
        `Remates totales: ${homeShots} Local vs ${awayShots} Visitante`,
        `Dominio de remates: ${Math.round(homeShotShare * 100)}% Local`,
        `Intensidad proyectada: ${fmt(shotRate * dt)} remates esperados en ${dt} min`
      ],
      methodology: `Poisson dinámico de remates (λ=${fmt(shotRate)}/min)`
    });

    if (homeSot != null && awaySot != null) {
      const lambdaSot = Math.max(0.03, (homeSot + awaySot) / elapsedMin) * lateGameMultiplier;
      const probSot = clamp(poissonAtLeastOne(lambdaSot, dt), 0.05, 0.88);
      const sotShare = shareFromStats(homeSot + 0.5, awaySot + 0.5);

      predictions.push({
        matchId: match.id,
        matchTitle,
        competitionName: compName,
        minute: match.minute,
        eventType: 'NEXT_SHOT_ON_TARGET',
        probability: probSot,
        favoredSide: favoredSideFromShare(sotShare),
        window,
        confidence: confidenceFromSample(elapsedMin, true, lambdaSot * dt),
        recentTrend: `Precisión: ${homeSot}/${homeShots} Local • ${awaySot}/${awayShots} Visit.`,
        justifications: [
          `Remates a puerta reales: ${homeSot} vs ${awaySot}`,
          `Tasa proyectada a puerta: ${fmt(lambdaSot * 90)} por 90 min`
        ],
        methodology: `Poisson de remates a puerta (λ=${fmt(lambdaSot)}/min)`
      });
    }
  }

  // 3. Modelo de goles
  const homeXg = match.statsHome.expectedGoals ?? null;
  const awayXg = match.statsAway.expectedGoals ?? null;
  const homeAttackSignal = homeXg ?? (homeSot ?? 1) * 0.28 + (homeShots ?? 3) * 0.06;
  const awayAttackSignal = awayXg ?? (awaySot ?? 1) * 0.28 + (awayShots ?? 3) * 0.06;
  const baseGoalRate = 2.68 / 90;
  const obsGoalSignal = (homeAttackSignal + awayAttackSignal) / Math.max(10, elapsedMin);
  const wGoal = elapsedMin / (elapsedMin + 30);
  const redMod = homeReds !== awayReds ? 1.18 : 1.0;
  const lambdaGoalTotal =
    (wGoal * obsGoalSignal + (1 - wGoal) * baseGoalRate) * lateGameMultiplier * redMod;
  const probNextGoal = clamp(poissonAtLeastOne(lambdaGoalTotal, dt), 0.03, 0.82);

  const homeGoalShare = shareFromStats(
    homeAttackSignal * (1 + awayReds * 0.22),
    awayAttackSignal * (1 + homeReds * 0.22)
  );
  const lambdaHomeGoal = lambdaGoalTotal * homeGoalShare;
  const lambdaAwayGoal = lambdaGoalTotal * (1 - homeGoalShare);

  const goalJustifications = [
    homeXg != null && awayXg != null
      ? `xG en vivo: ${fmt(homeXg)} Local vs ${fmt(awayXg)} Visitante`
      : `Señal ofensiva (sin xG provisto): ${homeSot ?? 0} vs ${awaySot ?? 0} remates a puerta`,
    `Marcador actual ${homeGoals} - ${awayGoals} al minuto ${match.minute}'`
  ];
  if (homeReds + awayReds > 0) {
    goalJustifications.push(`Expulsiones activas: ${homeReds} Local / ${awayReds} Visitante`);
  }

  predictions.push({
    matchId: match.id,
    matchTitle,
    competitionName: compName,
    minute: match.minute,
    eventType: 'NEXT_GOAL',
    probability: probNextGoal,
    favoredSide: favoredSideFromShare(homeGoalShare),
    window,
    confidence: confidenceFromSample(
      elapsedMin,
      homeXg != null || homeSot != null,
      lambdaGoalTotal * dt
    ),
    recentTrend: `Intensidad ofensiva conjunta: ${fmt(lambdaGoalTotal * 90)} goles/90'`,
    justifications: goalJustifications,
    methodology: 'Poisson dinámico ponderado por xG/remates a puerta y estado de marcador'
  });

  predictions.push({
    matchId: match.id,
    matchTitle,
    competitionName: compName,
    minute: match.minute,
    eventType: 'HOME_GOAL',
    probability: clamp(poissonAtLeastOne(lambdaHomeGoal, dt), 0.02, 0.72),
    favoredSide: 'HOME',
    window,
    confidence: confidenceFromSample(elapsedMin, homeSot != null, lambdaHomeGoal * dt),
    recentTrend: `Cuota ofensiva Local: ${Math.round(homeGoalShare * 100)}%`,
    justifications: goalJustifications,
    methodology: `Poisson específico equipo local (λ_H=${fmt(lambdaHomeGoal)}/min)`
  });

  predictions.push({
    matchId: match.id,
    matchTitle,
    competitionName: compName,
    minute: match.minute,
    eventType: 'AWAY_GOAL',
    probability: clamp(poissonAtLeastOne(lambdaAwayGoal, dt), 0.02, 0.72),
    favoredSide: 'AWAY',
    window,
    confidence: confidenceFromSample(elapsedMin, awaySot != null, lambdaAwayGoal * dt),
    recentTrend: `Cuota ofensiva Visitante: ${Math.round((1 - homeGoalShare) * 100)}%`,
    justifications: goalJustifications,
    methodology: `Poisson específico equipo visitante (λ_A=${fmt(lambdaAwayGoal)}/min)`
  });

  // 4. Modelo independiente de Próxima Tarjeta y Faltas
  const cardForecast = analyzeNextCard(match, window, recentSnapshots);
  if (cardForecast.hasSufficientData && cardForecast.anyCardProbability != null) {
    predictions.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      minute: match.minute,
      eventType: 'NEXT_CARD',
      probability: cardForecast.anyCardProbability,
      favoredSide: cardForecast.highestRiskSide,
      window,
      confidence: cardForecast.confidence,
      recentTrend: cardForecast.recentTrendLabel,
      justifications: cardForecast.indicators.slice(0, 4).map((i) => `${i.label}: ${i.value}`),
      methodology: cardForecast.methodology
    });
  }

  if (homeFouls != null && awayFouls != null) {
    const foulRate = (homeFouls + awayFouls) / elapsedMin;
    const probFoul = clamp(
      poissonAtLeastOne(foulRate * (goalDiff <= 1 && elapsedMin > 65 ? 1.15 : 1), dt),
      0.15,
      0.96
    );
    predictions.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      minute: match.minute,
      eventType: 'NEXT_FOUL',
      probability: probFoul,
      favoredSide: favoredSideFromShare(shareFromStats(homeFouls, awayFouls)),
      window,
      confidence: confidenceFromSample(elapsedMin, true, foulRate * dt),
      recentTrend: `Frecuencia: ${fmt(foulRate * 90)} faltas/90'`,
      justifications: [
        `Faltas Local: ${homeFouls} | Visitante: ${awayFouls}`,
        `Ritmo medio cada ${fmt(1 / Math.max(0.05, foulRate))} min`
      ],
      methodology: `Supervivencia exponencial de faltas (λ=${fmt(foulRate)}/min)`
    });
  }

  // 5. Ataque peligroso
  if (homeDangerous != null && awayDangerous != null) {
    const dangerRate = ((homeDangerous + awayDangerous) / elapsedMin) * lateGameMultiplier;
    const probDanger = clamp(poissonAtLeastOne(dangerRate, dt), 0.15, 0.96);
    predictions.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      minute: match.minute,
      eventType: 'DANGEROUS_ATTACK',
      probability: probDanger,
      favoredSide: favoredSideFromShare(shareFromStats(homeDangerous, awayDangerous)),
      window,
      confidence: 'Alta',
      recentTrend: `${homeDangerous} Local vs ${awayDangerous} Visitante ataques peligrosos`,
      justifications: [
        `Ataques peligrosos medidos: ${homeDangerous} - ${awayDangerous}`,
        `Posesión territorial: ${homePoss}% - ${awayPoss}%`
      ],
      methodology: 'Poisson de presión territorial directa'
    });
  }

  return predictions.sort((a, b) => b.probability - a.probability);
}

export function analyzeMarkets(
  match: MatchSnapshot,
  homeHistory?: TeamHistoricalProfile | null,
  awayHistory?: TeamHistoricalProfile | null
): MarketAnalysis[] {
  const matchTitle = `${match.homeShortName} vs ${match.awayShortName}`;
  const compName = match.competition.name;
  const isLive = match.status === 'LIVE' || match.status === 'HALFTIME';
  const elapsed = isLive ? clamp(match.minute, 1, 120) : 0;
  const remaining = Math.max(2, 90 - elapsed);
  const markets: MarketAnalysis[] = [];

  // Córners
  const hCor = match.statsHome.cornersTotal ?? null;
  const aCor = match.statsAway.cornersTotal ?? null;
  const priorTotalCorners = (homeHistory?.avgCorners ?? 5.2) + (awayHistory?.avgCorners ?? 4.6);
  const expectedRemCorners =
    isLive && hCor != null && aCor != null && elapsed >= 5
      ? (0.65 * ((hCor + aCor) / elapsed) + 0.35 * (priorTotalCorners / 90)) * remaining
      : priorTotalCorners * (remaining / 90);
  const currentCornersTotal = (hCor ?? 0) + (aCor ?? 0);
  const projTotalCorners = currentCornersTotal + expectedRemCorners;
  const cornersNote =
    hCor == null ? (isLive ? 'Estadística de córners en vivo no provista por la fuente.' : 'Basado en promedios previos; sin datos en vivo aún.') : null;

  for (const line of [8.5, 9.5, 10.5, 11.5]) {
    const needed = Math.max(0, Math.ceil(line) - currentCornersTotal);
    if (needed === 0) continue;
    const probOver = clamp(poissonAtLeastK(expectedRemCorners, needed), 0.03, 0.94);
    markets.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      category: 'CORNERS',
      marketName: 'Total de córners',
      selection: `Más de ${line}`,
      modelProbability: probOver,
      fairOdds: 1 / probOver,
      realDecimalOdds: line === 9.5 ? (match.odds?.cornersOver95 ?? null) : null,
      confidence: hCor != null && elapsed >= 20 ? 'Alta' : 'Media',
      methodology: `Poisson compuesto de córners (proyección=${fmt(projTotalCorners)})`,
      statisticalDrivers: [
        `Córners actuales: ${currentCornersTotal}`,
        `Proyección final del modelo: ${fmt(projTotalCorners)}`
      ],
      dataSufficiencyNote: cornersNote
    });
    if (line >= 10.5) {
      const probUnder = clamp(1 - probOver, 0.05, 0.94);
      markets.push({
        matchId: match.id,
        matchTitle,
        competitionName: compName,
        category: 'CORNERS',
        marketName: 'Total de córners',
        selection: `Menos de ${line}`,
        modelProbability: probUnder,
        fairOdds: 1 / probUnder,
        confidence: hCor != null && elapsed >= 20 ? 'Alta' : 'Media',
        methodology: `Poisson compuesto de córners (proyección=${fmt(projTotalCorners)})`,
        statisticalDrivers: [
          `Córners actuales: ${currentCornersTotal}`,
          `Proyección final del modelo: ${fmt(projTotalCorners)}`
        ],
        dataSufficiencyNote: cornersNote
      });
    }
  }

  // Remates
  const hShots = match.statsHome.shotsTotal ?? null;
  const aShots = match.statsAway.shotsTotal ?? null;
  const hSot = match.statsHome.shotsOnTarget ?? null;
  const aSot = match.statsAway.shotsOnTarget ?? null;
  const currentShots = (hShots ?? 0) + (aShots ?? 0);
  const expRemShots =
    isLive && hShots != null && aShots != null && elapsed >= 5
      ? ((hShots + aShots) / elapsed) * remaining
      : 23.5 * (remaining / 90);
  const shotsConf: ConfidenceLevel = hShots != null && elapsed >= 15 ? 'Alta' : 'Media';

  for (const line of [20.5, 23.5, 26.5]) {
    const needed = Math.max(0, Math.ceil(line) - currentShots);
    if (needed === 0) continue;
    const pOver = clamp(poissonAtLeastK(expRemShots, needed), 0.04, 0.94);
    markets.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      category: 'SHOTS',
      marketName: 'Total de remates',
      selection: `Más de ${line}`,
      modelProbability: pOver,
      fairOdds: 1 / pOver,
      confidence: shotsConf,
      methodology: 'Poisson dinámico de volumen ofensivo',
      statisticalDrivers: [
        `Remates actuales: ${currentShots}`,
        `Proyección total: ${fmt(currentShots + expRemShots)}`
      ],
      dataSufficiencyNote: hShots == null ? 'Remates en vivo no disponibles en este momento.' : null
    });
    if (line >= 23.5) {
      const pUnder = clamp(1 - pOver, 0.05, 0.94);
      markets.push({
        matchId: match.id,
        matchTitle,
        competitionName: compName,
        category: 'SHOTS',
        marketName: 'Total de remates',
        selection: `Menos de ${line}`,
        modelProbability: pUnder,
        fairOdds: 1 / pUnder,
        confidence: shotsConf,
        methodology: 'Poisson dinámico de volumen ofensivo',
        statisticalDrivers: [
          `Remates actuales: ${currentShots}`,
          `Proyección total: ${fmt(currentShots + expRemShots)}`
        ],
        dataSufficiencyNote: hShots == null ? 'Remates en vivo no disponibles en este momento.' : null
      });
    }
  }

  const currentSot = (hSot ?? 0) + (aSot ?? 0);
  const expRemSot =
    isLive && hSot != null && aSot != null && elapsed >= 5
      ? ((hSot + aSot) / elapsed) * remaining
      : 8.6 * (remaining / 90);
  for (const line of [7.5, 9.5]) {
    const needed = Math.max(0, Math.ceil(line) - currentSot);
    if (needed === 0) continue;
    const pOver = clamp(poissonAtLeastK(expRemSot, needed), 0.04, 0.94);
    markets.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      category: 'SHOTS',
      marketName: 'Remates a puerta',
      selection: `Más de ${line}`,
      modelProbability: pOver,
      fairOdds: 1 / pOver,
      confidence: hSot != null && elapsed >= 15 ? 'Alta' : 'Media',
      methodology: 'Poisson de remates entre los tres palos',
      statisticalDrivers: [
        `A puerta actuales: ${currentSot}`,
        `Proyección final: ${fmt(currentSot + expRemSot)}`
      ]
    });
    if (line === 9.5) {
      const pUnder = clamp(1 - pOver, 0.05, 0.94);
      markets.push({
        matchId: match.id,
        matchTitle,
        competitionName: compName,
        category: 'SHOTS',
        marketName: 'Remates a puerta',
        selection: `Menos de ${line}`,
        modelProbability: pUnder,
        fairOdds: 1 / pUnder,
        confidence: hSot != null && elapsed >= 15 ? 'Alta' : 'Media',
        methodology: 'Poisson de remates entre los tres palos',
        statisticalDrivers: [
          `A puerta actuales: ${currentSot}`,
          `Proyección final: ${fmt(currentSot + expRemSot)}`
        ]
      });
    }
  }

  // Goles
  const hg = match.homeScore ?? 0;
  const ag = match.awayScore ?? 0;
  const priorH = homeHistory?.avgGoalsFor ?? 1.48;
  const priorA = awayHistory?.avgGoalsFor ?? 1.18;
  const liveLambdaH =
    isLive && elapsed >= 10
      ? 0.55 * (((match.statsHome.expectedGoals ?? (hSot ?? 1) * 0.28) / elapsed) * remaining) +
        0.45 * (priorH * (remaining / 90))
      : priorH * (remaining / 90);
  const liveLambdaA =
    isLive && elapsed >= 10
      ? 0.55 * (((match.statsAway.expectedGoals ?? (aSot ?? 1) * 0.28) / elapsed) * remaining) +
        0.45 * (priorA * (remaining / 90))
      : priorA * (remaining / 90);

  const remGoalTotal = Math.max(0.05, liveLambdaH + liveLambdaA);
  const goalsConf: ConfidenceLevel =
    isLive && hSot != null && elapsed >= 15 ? 'Alta' : homeHistory != null ? 'Alta' : 'Media';

  for (const line of [1.5, 2.5, 3.5]) {
    const needed = Math.max(0, Math.ceil(line) - (hg + ag));
    if (needed === 0) continue;
    const pOver = clamp(poissonAtLeastK(remGoalTotal, needed), 0.04, 0.94);
    markets.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      category: 'GOALS',
      marketName: 'Más/Menos goles',
      selection: `Más de ${line}`,
      modelProbability: pOver,
      fairOdds: 1 / pOver,
      realDecimalOdds: line === 2.5 ? (match.odds?.over25 ?? null) : null,
      confidence: goalsConf,
      methodology: 'Bivariante Poisson por xG/remates + prioridad histórica',
      statisticalDrivers: [
        `Marcador actual: ${hg} - ${ag}`,
        `Goles esperados restantes: ${fmt(remGoalTotal)}`
      ]
    });
    if (line >= 2.5) {
      const pUnder = clamp(1 - pOver, 0.04, 0.94);
      markets.push({
        matchId: match.id,
        matchTitle,
        competitionName: compName,
        category: 'GOALS',
        marketName: 'Más/Menos goles',
        selection: `Menos de ${line}`,
        modelProbability: pUnder,
        fairOdds: 1 / pUnder,
        realDecimalOdds: line === 2.5 ? (match.odds?.under25 ?? null) : null,
        confidence: goalsConf,
        methodology: 'Bivariante Poisson por xG/remates + prioridad histórica',
        statisticalDrivers: [
          `Marcador actual: ${hg} - ${ag}`,
          `Goles esperados restantes: ${fmt(remGoalTotal)}`
        ]
      });
    }
  }

  if (!(hg > 0 && ag > 0)) {
    const pBtts =
      hg > 0
        ? clamp(1 - Math.exp(-liveLambdaA), 0.05, 0.94)
        : ag > 0
          ? clamp(1 - Math.exp(-liveLambdaH), 0.05, 0.94)
          : clamp((1 - Math.exp(-liveLambdaH)) * (1 - Math.exp(-liveLambdaA)), 0.05, 0.9);

    markets.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      category: 'GOALS',
      marketName: 'Ambos equipos marcan (BTTS)',
      selection: 'Sí',
      modelProbability: pBtts,
      fairOdds: 1 / pBtts,
      realDecimalOdds: match.odds?.bttsYes ?? null,
      confidence: goalsConf,
      methodology: 'Independencia condicional Poisson local/visitante',
      statisticalDrivers: [
        `λ restante Local: ${fmt(liveLambdaH)} | Visitante: ${fmt(liveLambdaA)}`
      ]
    });

    const pBttsNo = clamp(1 - pBtts, 0.05, 0.94);
    markets.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      category: 'GOALS',
      marketName: 'Ambos equipos marcan (BTTS)',
      selection: 'No',
      modelProbability: pBttsNo,
      fairOdds: 1 / pBttsNo,
      realDecimalOdds: match.odds?.bttsNo ?? null,
      confidence: goalsConf,
      methodology: 'Independencia condicional Poisson local/visitante',
      statisticalDrivers: [
        `λ restante Local: ${fmt(liveLambdaH)} | Visitante: ${fmt(liveLambdaA)}`
      ]
    });
  }

  // 1X2 & Doble Oportunidad
  let pHomeWin = 0;
  let pDraw = 0;
  let pAwayWin = 0;
  for (let i = 0; i <= 5; i++) {
    for (let j = 0; j <= 5; j++) {
      const joint = poissonPmf(liveLambdaH, i) * poissonPmf(liveLambdaA, j);
      const finalH = hg + i;
      const finalA = ag + j;
      if (finalH > finalA) pHomeWin += joint;
      else if (finalH === finalA) pDraw += joint;
      else pAwayWin += joint;
    }
  }
  const sum1x2 = Math.max(1e-6, pHomeWin + pDraw + pAwayWin);
  pHomeWin /= sum1x2;
  pDraw /= sum1x2;
  pAwayWin /= sum1x2;

  markets.push({
    matchId: match.id,
    matchTitle,
    competitionName: compName,
    category: 'OTHER',
    marketName: 'Resultado del partido (1X2)',
    selection: `${match.homeShortName} (1)`,
    modelProbability: pHomeWin,
    fairOdds: 1 / Math.max(0.02, pHomeWin),
    realDecimalOdds: match.odds?.homeWin ?? null,
    confidence: goalsConf,
    methodology: 'Matriz exacta de resultados Poisson 0..5',
    statisticalDrivers: [
      `1: ${Math.round(pHomeWin * 100)}% • X: ${Math.round(pDraw * 100)}% • 2: ${Math.round(pAwayWin * 100)}%`
    ]
  });

  markets.push({
    matchId: match.id,
    matchTitle,
    competitionName: compName,
    category: 'OTHER',
    marketName: 'Resultado del partido (1X2)',
    selection: `${match.awayShortName} (2)`,
    modelProbability: pAwayWin,
    fairOdds: 1 / Math.max(0.02, pAwayWin),
    realDecimalOdds: match.odds?.awayWin ?? null,
    confidence: goalsConf,
    methodology: 'Matriz exacta de resultados Poisson 0..5',
    statisticalDrivers: [
      `1: ${Math.round(pHomeWin * 100)}% • X: ${Math.round(pDraw * 100)}% • 2: ${Math.round(pAwayWin * 100)}%`
    ]
  });

  const p1X = clamp(pHomeWin + pDraw, 0.05, 0.94);
  markets.push({
    matchId: match.id,
    matchTitle,
    competitionName: compName,
    category: 'OTHER',
    marketName: 'Doble oportunidad',
    selection: `1X (${match.homeShortName} o Empate)`,
    modelProbability: p1X,
    fairOdds: 1 / p1X,
    confidence: goalsConf,
    methodology: 'Suma de matriz Poisson P(Local) + P(Empate)',
    statisticalDrivers: ['Cobertura ante empate o triunfo local']
  });

  const pX2 = clamp(pDraw + pAwayWin, 0.05, 0.94);
  markets.push({
    matchId: match.id,
    matchTitle,
    competitionName: compName,
    category: 'OTHER',
    marketName: 'Doble oportunidad',
    selection: `X2 (Empate o ${match.awayShortName})`,
    modelProbability: pX2,
    fairOdds: 1 / pX2,
    confidence: goalsConf,
    methodology: 'Suma de matriz Poisson P(Empate) + P(Visitante)',
    statisticalDrivers: ['Cobertura ante empate o triunfo visitante']
  });

  // Tarjetas
  const hy = match.statsHome.yellowCards ?? 0;
  const ay = match.statsAway.yellowCards ?? 0;
  const hr = match.statsHome.redCards ?? 0;
  const ar = match.statsAway.redCards ?? 0;
  const hasLiveCardData =
    match.statsHome.yellowCards != null && match.statsAway.yellowCards != null;
  const totalCardsNow = hy + ay + hr + ar;
  const foulsTotal = (match.statsHome.fouls ?? 0) + (match.statsAway.fouls ?? 0);
  const expRemCards =
    isLive && hasLiveCardData && elapsed >= 10
      ? ((totalCardsNow + foulsTotal * 0.07) / elapsed) * remaining
      : 4.1 * (remaining / 90);

  for (const line of [3.5, 4.5, 5.5]) {
    const neededCards = Math.max(0, Math.ceil(line) - totalCardsNow);
    if (neededCards === 0) continue;
    const pCardsOver = clamp(poissonAtLeastK(expRemCards, neededCards), 0.05, 0.94);
    markets.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      category: 'CARDS',
      marketName: 'Total de tarjetas',
      selection: `Más de ${line}`,
      modelProbability: pCardsOver,
      fairOdds: 1 / pCardsOver,
      confidence: hasLiveCardData && elapsed >= 20 ? 'Alta' : 'Media',
      methodology: 'Poisson disciplinario por tarjetas y ritmo de faltas',
      statisticalDrivers: [
        `Tarjetas actuales: ${totalCardsNow} (${hy + ay}A / ${hr + ar}R)`,
        `Proyección final: ${fmt(totalCardsNow + expRemCards)} tarjetas`
      ],
      dataSufficiencyNote: !hasLiveCardData ? 'Tarjetas en vivo no suministradas aún.' : null
    });
    if (line >= 4.5) {
      const pCardsUnder = clamp(1 - pCardsOver, 0.05, 0.94);
      markets.push({
        matchId: match.id,
        matchTitle,
        competitionName: compName,
        category: 'CARDS',
        marketName: 'Total de tarjetas',
        selection: `Menos de ${line}`,
        modelProbability: pCardsUnder,
        fairOdds: 1 / pCardsUnder,
        confidence: hasLiveCardData && elapsed >= 20 ? 'Alta' : 'Media',
        methodology: 'Poisson disciplinario por tarjetas y ritmo de faltas',
        statisticalDrivers: [
          `Tarjetas actuales: ${totalCardsNow} (${hy + ay}A / ${hr + ar}R)`,
          `Proyección final: ${fmt(totalCardsNow + expRemCards)} tarjetas`
        ],
        dataSufficiencyNote: !hasLiveCardData ? 'Tarjetas en vivo no suministradas aún.' : null
      });
    }
  }

  return markets.sort((a, b) => b.modelProbability - a.modelProbability);
}

export function detectValueBets(
  match: MatchSnapshot,
  markets: MarketAnalysis[]
): ValueBetOpportunity[] {
  const odds = match.odds;
  if (!odds) return [];
  const results: ValueBetOpportunity[] = [];
  const matchTitle = `${match.homeShortName} vs ${match.awayShortName}`;

  const evaluate = (
    marketName: string,
    selection: string,
    realOdds: number | null | undefined,
    modelProb: number,
    conf: ConfidenceLevel,
    methodology: string
  ) => {
    if (realOdds == null || realOdds < MIN_MARKET_ODDS) return;
    if (!isAboveMinHitRate(modelProb) || conf === 'Baja') return;
    const implied = 1 / realOdds;
    const ev = modelProb * realOdds - 1;
    const safetyMargin = conf === 'Alta' ? 0.03 : 0.05;
    const diff = modelProb - implied;
    const confirmed = ev >= MIN_VALUE_BET_EV && diff >= safetyMargin;
    results.push({
      matchId: match.id,
      matchTitle,
      competitionName: match.competition.name,
      marketName,
      selection,
      bookmaker: odds.bookmakerName,
      oddsUpdatedAtMs: odds.updatedAtEpochMs,
      realDecimalOdds: realOdds,
      impliedProbability: implied,
      modelProbability: modelProb,
      probabilityDifference: diff,
      expectedValue: ev,
      safetyMargin,
      confidence: conf,
      isConfirmedValueBet: confirmed,
      statusLabel: confirmed ? 'VALUE BET CONFIRMADO' : 'PICK > 65% SIN EV EXTRA',
      methodology
    });
  };

  const over25 = markets.find(
    (m) => m.marketName === 'Más/Menos goles' && m.selection === 'Más de 2.5'
  );
  const under25 = markets.find(
    (m) => m.marketName === 'Más/Menos goles' && m.selection === 'Menos de 2.5'
  );
  const home1 = markets.find(
    (m) => m.marketName === 'Resultado del partido (1X2)' && m.selection.endsWith('(1)')
  );
  const away2 = markets.find(
    (m) => m.marketName === 'Resultado del partido (1X2)' && m.selection.endsWith('(2)')
  );
  const corners95 = markets.find(
    (m) => m.marketName === 'Total de córners' && m.selection === 'Más de 9.5'
  );
  const bttsYes = markets.find(
    (m) => m.marketName.startsWith('Ambos equipos marcan') && m.selection === 'Sí'
  );
  const bttsNo = markets.find(
    (m) => m.marketName.startsWith('Ambos equipos marcan') && m.selection === 'No'
  );

  if (home1) {
    evaluate(
      'Resultado 1X2',
      `${match.homeShortName} (1)`,
      odds.homeWin,
      home1.modelProbability,
      home1.confidence,
      home1.methodology
    );
  }
  if (away2) {
    evaluate(
      'Resultado 1X2',
      `${match.awayShortName} (2)`,
      odds.awayWin,
      away2.modelProbability,
      away2.confidence,
      away2.methodology
    );
  }
  if (over25) {
    evaluate(
      'Más/Menos 2.5 Goles',
      'Más de 2.5',
      odds.over25,
      over25.modelProbability,
      over25.confidence,
      over25.methodology
    );
  }
  if (under25) {
    evaluate(
      'Más/Menos 2.5 Goles',
      'Menos de 2.5',
      odds.under25,
      under25.modelProbability,
      under25.confidence,
      under25.methodology
    );
  } else if (over25) {
    evaluate(
      'Más/Menos 2.5 Goles',
      'Menos de 2.5',
      odds.under25,
      1 - over25.modelProbability,
      over25.confidence,
      over25.methodology
    );
  }
  if (bttsYes) {
    evaluate(
      'Ambos Marcan',
      'Sí',
      odds.bttsYes,
      bttsYes.modelProbability,
      bttsYes.confidence,
      bttsYes.methodology
    );
  }
  if (bttsNo) {
    evaluate(
      'Ambos Marcan',
      'No',
      odds.bttsNo,
      bttsNo.modelProbability,
      bttsNo.confidence,
      bttsNo.methodology
    );
  }
  if (corners95) {
    evaluate(
      'Córners 9.5',
      'Más de 9.5',
      odds.cornersOver95,
      corners95.modelProbability,
      corners95.confidence,
      corners95.methodology
    );
  }

  return results.sort(
    (a, b) => b.modelProbability - a.modelProbability || b.expectedValue - a.expectedValue
  );
}

export function detectMomentumAlerts(
  match: MatchSnapshot,
  snapshots: MatchTimePoint[]
): MomentumAlert[] {
  if (match.status !== 'LIVE') return [];
  const matchTitle = `${match.homeShortName} vs ${match.awayShortName}`;
  const alerts: MomentumAlert[] = [];
  const delta10 = computeDelta(snapshots, 10);
  const delta15 = computeDelta(snapshots, 15);

  if (delta10) {
    const homeBurst = delta10.homeShots + Math.floor(delta10.homeDangerousAttacks / 3);
    const awayBurst = delta10.awayShots + Math.floor(delta10.awayDangerousAttacks / 3);

    if (homeBurst >= 4 && homeBurst >= awayBurst * 2) {
      alerts.push({
        id: `${match.id}_mom_h_10`,
        matchId: match.id,
        matchTitle,
        competitionName: match.competition.name,
        windowMinutes: 10,
        title: 'ALERTA DE PRESIÓN OFENSIVA',
        description: `${match.homeTeamName} aceleró su producción ofensiva en los últimos 10 minutos (+${delta10.homeShots} remates).`,
        favoredSide: 'HOME',
        severity: homeBurst >= 6 ? 'HIGH' : 'MODERATE',
        statisticalBasis: [
          `+${delta10.homeShots} remates locales en 10 min`,
          `+${delta10.homeCorners} córners locales en 10 min`
        ],
        detectedAtMs: Date.now()
      });
    } else if (awayBurst >= 4 && awayBurst >= homeBurst * 2) {
      alerts.push({
        id: `${match.id}_mom_a_10`,
        matchId: match.id,
        matchTitle,
        competitionName: match.competition.name,
        windowMinutes: 10,
        title: 'ALERTA DE PRESIÓN OFENSIVA',
        description: `${match.awayTeamName} aumentó sus remates y presión territorial durante los últimos 10 minutos (+${delta10.awayShots} remates).`,
        favoredSide: 'AWAY',
        severity: awayBurst >= 6 ? 'HIGH' : 'MODERATE',
        statisticalBasis: [
          `+${delta10.awayShots} remates visitantes en 10 min`,
          `+${delta10.awayCorners} córners visitantes en 10 min`
        ],
        detectedAtMs: Date.now()
      });
    }
  }

  if (delta15) {
    const totalCorners = delta15.homeCorners + delta15.awayCorners;
    if (totalCorners >= 4) {
      const side: TeamSide = delta15.homeCorners >= delta15.awayCorners ? 'HOME' : 'AWAY';
      alerts.push({
        id: `${match.id}_cor_15`,
        matchId: match.id,
        matchTitle,
        competitionName: match.competition.name,
        windowMinutes: 15,
        title: 'AUMENTO SIGNIFICATIVO DE CÓRNERS',
        description: `Se registraron ${totalCorners} córners en los últimos 15 minutos (${delta15.homeCorners} Local / ${delta15.awayCorners} Visitante).`,
        favoredSide: side,
        severity: 'HIGH',
        statisticalBasis: [`${totalCorners} córners en ventana de 15 min`, 'Presión por bandas sostenida'],
        detectedAtMs: Date.now()
      });
    }
  }

  const homePoss = match.statsHome.possessionPct;
  if (homePoss != null && match.minute >= 20 && (homePoss >= 65 || homePoss <= 35)) {
    const domSide: TeamSide = homePoss >= 65 ? 'HOME' : 'AWAY';
    const domTeam = homePoss >= 65 ? match.homeTeamName : match.awayTeamName;
    const domPct = Math.max(homePoss, 100 - homePoss);
    alerts.push({
      id: `${match.id}_dom_${Math.floor(match.minute / 10)}`,
      matchId: match.id,
      matchTitle,
      competitionName: match.competition.name,
      windowMinutes: 15,
      title: 'DOMINIO TERRITORIAL MARCADO',
      description: `${domTeam} mantiene el ${domPct}% de posesión efectiva al minuto ${match.minute}'.`,
      favoredSide: domSide,
      severity: 'INFO',
      statisticalBasis: [`Posesión ${domPct}% vs ${100 - domPct}%`, 'Control sostenido de campo'],
      detectedAtMs: Date.now()
    });
  }

  const cardForecast5m = analyzeNextCard(match, 5, snapshots);
  alerts.push(...detectDisciplinaryAlerts(match, snapshots, cardForecast5m));

  return alerts;
}

export function computeModelPerformance(logs: PredictionLog[]): ModelPerformanceSummary {
  const settled = logs.filter(
    (l) => (l.status === 'WON' || l.status === 'LOST') && l.outcome != null
  );
  const pendingCount = logs.filter((l) => l.status === 'PENDING').length;
  const wonCount = settled.filter((l) => l.status === 'WON').length;
  const lostCount = settled.filter((l) => l.status === 'LOST').length;

  const brierScore =
    settled.length > 0
      ? settled.reduce((acc, l) => {
          const y = l.outcome ?? 0;
          const p = clamp(l.modelProbability, 0, 1);
          return acc + Math.pow(p - y, 2);
        }, 0) / settled.length
      : null;

  const logLoss =
    settled.length > 0
      ? settled.reduce((acc, l) => {
          const y = l.outcome ?? 0;
          const p = clamp(l.modelProbability, 1e-6, 1 - 1e-6);
          return acc - (y * Math.log(p) + (1 - y) * Math.log(1 - p));
        }, 0) / settled.length
      : null;

  const hitRate = settled.length > 0 ? wonCount / settled.length : 0;
  const evLogs = logs.map((l) => l.expectedValue).filter((v): v is number => v != null);
  const averageExpectedValue =
    evLogs.length > 0 ? evLogs.reduce((a, b) => a + b, 0) / evLogs.length : null;

  const withOdds = settled.filter((l) => l.decimalOdds != null && l.decimalOdds > 1);
  const simulatedRoiPct =
    withOdds.length > 0
      ? (withOdds.reduce(
          (acc, l) => acc + (l.status === 'WON' ? l.decimalOdds! - 1 : -1),
          0
        ) /
          withOdds.length) *
        100
      : null;

  const ranges: Array<[number, number]> = [
    [0, 0.2],
    [0.2, 0.4],
    [0.4, 0.6],
    [0.6, 0.8],
    [0.8, 1.01]
  ];
  const calibrationBuckets: CalibrationBucket[] = ranges.map(([low, high]) => {
    const inBucket = settled.filter(
      (l) => l.modelProbability >= low && l.modelProbability < high
    );
    return {
      label: `${Math.round(low * 100)}-${Math.min(100, Math.round(high * 100))}%`,
      midpointProb: (low + Math.min(1, high)) / 2,
      actualHitRate:
        inBucket.length > 0
          ? inBucket.reduce((acc, l) => acc + (l.outcome ?? 0), 0) / inBucket.length
          : 0,
      sampleCount: inBucket.length
    };
  });

  return {
    totalLogged: logs.length,
    settledCount: settled.length,
    pendingCount,
    wonCount,
    lostCount,
    hitRate,
    brierScore,
    logLoss,
    averageExpectedValue,
    simulatedRoiPct,
    calibrationBuckets
  };
}
