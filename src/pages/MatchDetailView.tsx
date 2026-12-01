import React, { useMemo, useState } from 'react';
import { ArrowLeft, RefreshCw } from '../components/icons';
import {
  MarketAnalysis,
  MatchSnapshot,
  NextCardForecast,
  PredictionWindow,
  RadarPrediction,
  TeamHistoricalProfile,
  ValueBetOpportunity
} from '../types/radar';
import { analyzeNextCard } from '../engines/nextCardEngine';
import {
  analyzeMarkets,
  detectValueBets,
  generateRadarPredictions,
  isAboveMinHitRate,
  MIN_MARKET_ODDS,
  selectSmartMatchPicks
} from '../engines/statisticalEngine';
import { NextCardPredictionCard } from '../components/NextCardPredictionCard';
import {
  EmptyDataNotice,
  MarketAnalysisCard,
  RadarPredictionCard,
  ValueBetCard
} from '../components/MatchAndMarketCards';
import {
  CumulativeEvolutionChart,
  PressureTimelineChart
} from '../components/TacticalCharts';

const WINDOWS: PredictionWindow[] = [3, 5, 10, 15];

export const MatchDetailView: React.FC<{
  match: MatchSnapshot;
  homeHistory?: TeamHistoricalProfile | null;
  awayHistory?: TeamHistoricalProfile | null;
  onBack: () => void;
  onRefreshMatch: () => void;
  onLogCardForecast: (f: NextCardForecast) => void;
  onLogRadarPrediction: (p: RadarPrediction) => void;
  onLogMarket: (m: MarketAnalysis, odds?: number, ev?: number) => void;
  onLogValueBet: (v: ValueBetOpportunity) => void;
}> = ({
  match,
  homeHistory,
  awayHistory,
  onBack,
  onRefreshMatch,
  onLogCardForecast,
  onLogRadarPrediction,
  onLogMarket,
  onLogValueBet
}) => {
  const [windowMin, setWindowMin] = useState<PredictionWindow>(5);

  const nextCardForecast = useMemo(
    () => analyzeNextCard(match, windowMin, match.timeline, homeHistory, awayHistory),
    [match, windowMin, homeHistory, awayHistory]
  );

  const radarPredictions = useMemo(
    () =>
      generateRadarPredictions(match, windowMin, match.timeline).filter(
        (p) => p.eventType !== 'NEXT_CARD' && p.eventType !== 'NO_RELEVANT_EVENT'
      ),
    [match, windowMin]
  );

  const allMarkets = useMemo(
    () => analyzeMarkets(match, homeHistory, awayHistory),
    [match, homeHistory, awayHistory]
  );
  const eligibleMarkets = useMemo(
    () => selectSmartMatchPicks(allMarkets, 4),
    [allMarkets]
  );

  const valueBets = useMemo(
    () =>
      detectValueBets(
        match,
        allMarkets.filter((m) => m.confidence !== 'Baja' && m.hasIndividualEvidence !== false)
      )
        .filter(
          (v) =>
            v.confidence !== 'Baja' &&
            isAboveMinHitRate(v.modelProbability) &&
            v.realDecimalOdds >= MIN_MARKET_ODDS
        )
        .sort(
          (a, b) =>
            Number(b.isConfirmedValueBet) - Number(a.isConfirmedValueBet) ||
            b.expectedValue - a.expectedValue ||
            b.modelProbability - a.modelProbability
        ),
    [match, allMarkets]
  );

  const statRows: Array<{ label: string; h: string; a: string }> = [
    {
      label: 'Posesión',
      h: match.statsHome.possessionPct != null ? `${match.statsHome.possessionPct}%` : 'N/D',
      a: match.statsAway.possessionPct != null ? `${match.statsAway.possessionPct}%` : 'N/D'
    },
    {
      label: 'Remates totales',
      h: match.statsHome.shotsTotal != null ? String(match.statsHome.shotsTotal) : 'N/D',
      a: match.statsAway.shotsTotal != null ? String(match.statsAway.shotsTotal) : 'N/D'
    },
    {
      label: 'Remates a puerta',
      h: match.statsHome.shotsOnTarget != null ? String(match.statsHome.shotsOnTarget) : 'N/D',
      a: match.statsAway.shotsOnTarget != null ? String(match.statsAway.shotsOnTarget) : 'N/D'
    },
    {
      label: 'Córners',
      h: match.statsHome.cornersTotal != null ? String(match.statsHome.cornersTotal) : 'N/D',
      a: match.statsAway.cornersTotal != null ? String(match.statsAway.cornersTotal) : 'N/D'
    },
    {
      label: 'Faltas',
      h: match.statsHome.fouls != null ? String(match.statsHome.fouls) : 'N/D',
      a: match.statsAway.fouls != null ? String(match.statsAway.fouls) : 'N/D'
    },
    {
      label: 'Tarjetas amarillas',
      h: match.statsHome.yellowCards != null ? String(match.statsHome.yellowCards) : 'N/D',
      a: match.statsAway.yellowCards != null ? String(match.statsAway.yellowCards) : 'N/D'
    },
    {
      label: 'Tarjetas rojas',
      h: match.statsHome.redCards != null ? String(match.statsHome.redCards) : 'N/D',
      a: match.statsAway.redCards != null ? String(match.statsAway.redCards) : 'N/D'
    },
    {
      label: 'xG (Goles esperados)',
      h: match.statsHome.expectedGoals != null ? match.statsHome.expectedGoals.toFixed(2) : 'N/D',
      a: match.statsAway.expectedGoals != null ? match.statsAway.expectedGoals.toFixed(2) : 'N/D'
    }
  ];

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
        <button type="button" className="btn" onClick={onBack}>
          <ArrowLeft size={16} /> Volver
        </button>
        <button type="button" className="btn" onClick={onRefreshMatch}>
          <RefreshCw size={15} color="var(--neon-green)" /> Actualizar ficha
        </button>
      </div>

      {/* Header Scoreboard */}
      <div className="hero-banner">
        <div className="mono" style={{ fontSize: 11, color: 'var(--cyan)' }}>
          {match.competition.name} • {match.roundOrMatchday} • {match.dataSource}
        </div>
        <div
          style={{
            display: 'grid',
            gridTemplateColumns: '1fr auto 1fr',
            alignItems: 'center',
            gap: 14,
            marginTop: 14
          }}
        >
          <div>
            <div className="display" style={{ fontSize: 20, fontWeight: 700 }}>
              {match.homeTeamName}
            </div>
            <div className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>Local</div>
          </div>

          <div style={{ textAlign: 'center' }}>
            <div className="display" style={{ fontSize: 32, fontWeight: 700, color: 'var(--neon-green)' }}>
              {match.homeScore != null && match.awayScore != null
                ? `${match.homeScore} : ${match.awayScore}`
                : 'vs'}
            </div>
            <span className="pill" style={{ background: 'var(--deep-emerald)', color: 'var(--neon-green)' }}>
              {match.status} {match.clockDisplay}
            </span>
          </div>

          <div style={{ textAlign: 'right' }}>
            <div className="display" style={{ fontSize: 20, fontWeight: 700 }}>
              {match.awayTeamName}
            </div>
            <div className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>Visitante</div>
          </div>
        </div>
        {(match.venueName || match.homeFormSummary || match.headToHeadSummary || match.absencesNote) && (
          <div style={{ marginTop: 10, display: 'flex', flexDirection: 'column', gap: 4, fontSize: 11, color: 'var(--slate)' }}>
            {match.venueName && <div>Estadio: {match.venueName}</div>}
            {(match.homeFormSummary || match.awayFormSummary) && (
              <div>
                Forma liga: {match.homeShortName} ({match.homeFormSummary ?? 'N/D'}) • {match.awayShortName} ({match.awayFormSummary ?? 'N/D'})
              </div>
            )}
            {match.headToHeadSummary && <div>{match.headToHeadSummary}</div>}
            {match.absencesNote && <div style={{ color: 'var(--amber)' }}>Bajas: {match.absencesNote}</div>}
          </div>
        )}
        {match.missingMetrics.length > 0 && (
          <div style={{ marginTop: 10, fontSize: 11, color: 'var(--amber)' }}>
            Métricas no provistas por el feed actual: {match.missingMetrics.join(', ')}
          </div>
        )}
      </div>

      {/* Boxscore */}
      <div className="card">
        <div className="display" style={{ fontSize: 15, fontWeight: 600, marginBottom: 10 }}>
          Estadísticas en Tiempo Real
        </div>
        <div style={{ display: 'flex', flexDirection: 'column', gap: 7 }}>
          {statRows.map((row) => (
            <div
              key={row.label}
              style={{
                display: 'grid',
                gridTemplateColumns: '80px 1fr 80px',
                alignItems: 'center',
                padding: '6px 10px',
                borderRadius: 8,
                background: 'var(--pitch)'
              }}
            >
              <span className="mono" style={{ fontSize: 13, fontWeight: 700, color: 'var(--neon-green)' }}>
                {row.h}
              </span>
              <span style={{ fontSize: 12, color: 'var(--slate)', textAlign: 'center' }}>
                {row.label}
              </span>
              <span className="mono" style={{ fontSize: 13, fontWeight: 700, color: 'var(--cyan)', textAlign: 'right' }}>
                {row.a}
              </span>
            </div>
          ))}
        </div>
      </div>

      {/* Ventana de radar + Próxima Tarjeta */}
      <div className="chip-row">
        <span className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>Ventana:</span>
        {WINDOWS.map((w) => (
          <button
            key={w}
            type="button"
            className={`chip ${windowMin === w ? 'selected' : ''}`}
            onClick={() => setWindowMin(w)}
          >
            Próximos {w} min
          </button>
        ))}
      </div>

      <NextCardPredictionCard
        forecast={nextCardForecast}
        onLogForecast={() => onLogCardForecast(nextCardForecast)}
      />

      {radarPredictions.length > 0 && (
        <div className="cards-grid-2">
          {radarPredictions.map((p) => (
            <RadarPredictionCard
              key={`${p.matchId}_${p.eventType}_${p.window}`}
              prediction={p}
              onLogPrediction={() => onLogRadarPrediction(p)}
            />
          ))}
        </div>
      )}

      {/* Gráficos tácticos */}
      <PressureTimelineChart
        points={match.timeline}
        homeLabel={match.homeShortName}
        awayLabel={match.awayShortName}
      />
      <div className="cards-grid-2">
        <CumulativeEvolutionChart
          title="Evolución de Córners"
          points={match.timeline}
          homeSelector={(p) => p.homeCorners}
          awaySelector={(p) => p.awayCorners}
          homeLabel={match.homeShortName}
          awayLabel={match.awayShortName}
        />
        <CumulativeEvolutionChart
          title="Evolución de Remates"
          points={match.timeline}
          homeSelector={(p) => p.homeShots}
          awaySelector={(p) => p.awayShots}
          homeLabel={match.homeShortName}
          awayLabel={match.awayShortName}
        />
      </div>

      {/* Eventos */}
      {match.events.length > 0 && (
        <div className="card">
          <div className="display" style={{ fontSize: 15, fontWeight: 600, marginBottom: 8 }}>
            Eventos Cronológicos ({match.events.length})
          </div>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
            {match.events.slice(0, 15).map((ev, idx) => (
              <div
                key={`${ev.minute}_${ev.type}_${idx}`}
                style={{
                  display: 'flex',
                  justifyContent: 'space-between',
                  fontSize: 12,
                  padding: '6px 10px',
                  background: 'var(--pitch)',
                  borderRadius: 8
                }}
              >
                <span>
                  <strong className="mono" style={{ color: 'var(--neon-green)' }}>{ev.minute}&apos;</strong>{' '}
                  • {ev.type} {ev.playerName ? `— ${ev.playerName}` : ''}
                </span>
                <span className="mono" style={{ color: 'var(--slate)' }}>
                  {ev.side === 'HOME' ? match.homeShortName : ev.side === 'AWAY' ? match.awayShortName : ''}
                </span>
              </div>
            ))}
          </div>
        </div>
      )}

      {/* Value Bets & Mercados */}
      <div className="display" style={{ fontSize: 16, fontWeight: 700 }}>
        Valor Matemático del Partido
      </div>
      {match.odds == null ? (
        <EmptyDataNotice
          title="SIN CUOTAS REALES DISPONIBLES"
          subtitle="Sin cuotas decimales de casas para este partido. El modelo muestra únicamente predicciones estadísticas reales sin inventar cuotas."
        />
      ) : valueBets.filter((v) => v.isConfirmedValueBet).length === 0 ? (
        <EmptyDataNotice
          title="NO HAY PICKS CON VALOR MATEMÁTICO CONFIRMADO"
          subtitle="Las cuotas reales disponibles no ofrecen ventaja matemática suficiente frente a las probabilidades del modelo."
        />
      ) : (
        <div className="cards-grid-2">
          {valueBets.map((vb) => (
            <ValueBetCard
              key={`${vb.marketName}_${vb.selection}`}
              opportunity={vb}
              onLogValueBet={() => onLogValueBet(vb)}
            />
          ))}
        </div>
      )}

      <div className="display" style={{ fontSize: 16, fontWeight: 700 }}>
        Selección Inteligente de Mercados (Sin Redundancias • Máx. 4)
      </div>
      {eligibleMarkets.length === 0 ? (
        <EmptyDataNotice
          title="NO HAY PICKS CON VALOR MATEMÁTICO CONFIRMADO"
          subtitle="No hay mercados con evidencia estadística individual suficiente (> 65% sin líneas forzadas o datos insuficientes en este encuentro)."
        />
      ) : (
        <div className="cards-grid-2">
          {eligibleMarkets.map((m) => (
            <MarketAnalysisCard
              key={`${m.marketName}_${m.selection}`}
              market={m}
              onLogMarket={() => onLogMarket(m)}
              onOpenMatch={() => {}}
            />
          ))}
        </div>
      )}
    </div>
  );
};
