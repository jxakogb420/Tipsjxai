import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  BarChart3,
  CheckCircle2,
  Flag,
  History,
  KeyRound,
  LayoutDashboard,
  Menu,
  Radar,
  RefreshCw,
  Search,
  Speed,
  SportsSoccer,
  Style,
  Trash2,
  TrendingUp,
  Tv,
  Wallet
} from './components/icons';
import { ALL_COMPETITIONS, COUNTRIES } from './data/competitions';
import {
  analyzeNextCard,
  evaluatePendingRadarOutcomes
} from './engines/nextCardEngine';
import { evaluateProbabilitySurges } from './engines/probabilitySurgeDetector';
import {
  analyzeMarkets,
  computeModelPerformance,
  detectMomentumAlerts,
  detectValueBets,
  generateRadarPredictions,
  isAboveMinHitRate,
  MAX_REASONABLE_MARKET_PROB,
  MIN_MARKET_ODDS,
  selectSmartMatchPicks
} from './engines/statisticalEngine';
import {
  appendPredictionLog,
  loadPinnedMatchIds,
  loadPredictionLogs,
  removePredictionLog,
  togglePinnedMatchId,
  updatePredictionStatus
} from './services/predictionAuditStore';
import {
  enrichEspnMatchSummary,
  fetchLiveCompetitions,
  fetchTeamHistoriesForMatches,
  fetchTeamHistory,
  loadProviderKeys,
  saveProviderKeys
} from './services/sportsDataService';
import {
  AppRoute,
  DateWindowFilter,
  FeedDiagnostics,
  MarketAnalysis,
  MarketCategory,
  MatchFilters,
  MatchSnapshot,
  NextCardForecast,
  PredictionLog,
  PredictionStatus,
  PredictionWindow,
  ProbabilitySurgeEvent,
  RadarMarketFilter,
  RadarPrediction,
  TeamHistoricalProfile,
  ValueBetOpportunity
} from './types/radar';
import {
  ConnectionTelemetryBanner,
  EmptyDataNotice,
  MarketAnalysisCard,
  MatchSummaryCard,
  MomentumAlertCard,
  RadarPredictionCard,
  ValueBetCard
} from './components/MatchAndMarketCards';
import { NextCardPredictionCard } from './components/NextCardPredictionCard';
import {
  PriorityAlertBannerDeck,
  ProbabilitySurgeSnackbarStack,
  ToastNotificationItem
} from './components/ProbabilityAlertComponents';
import { CalibrationCurveChart } from './components/TacticalCharts';
import { MatchDetailView } from './pages/MatchDetailView';

const NAV_ITEMS: Array<{ route: AppRoute; label: string; shortLabel: string; icon: React.ReactNode }> = [
  { route: 'dashboard', label: '1. Dashboard', shortLabel: 'Inicio', icon: <LayoutDashboard size={17} /> },
  { route: 'live', label: '2. Partidos en vivo', shortLabel: 'En vivo', icon: <Tv size={17} /> },
  { route: 'radar', label: '3. Radar predictivo', shortLabel: 'Radar', icon: <Radar size={17} /> },
  { route: 'value_bets', label: '4. Value Bets', shortLabel: 'Value', icon: <Wallet size={17} /> },
  { route: 'corners', label: '5. Análisis de córners', shortLabel: 'Córners', icon: <Flag size={17} /> },
  { route: 'shots', label: '6. Análisis de remates', shortLabel: 'Remates', icon: <SportsSoccer size={17} /> },
  { route: 'goals', label: '7. Análisis de goles', shortLabel: 'Goles', icon: <TrendingUp size={17} /> },
  { route: 'cards', label: '8. Análisis de tarjetas', shortLabel: 'Tarjetas', icon: <Style size={17} /> },
  { route: 'history', label: '9. Estadísticas históricas', shortLabel: 'Historial', icon: <History size={17} /> },
  { route: 'performance', label: '10. Rendimiento del modelo', shortLabel: 'Modelo', icon: <BarChart3 size={17} /> }
];

const WINDOWS: PredictionWindow[] = [3, 5, 10, 15];

const MARKET_FILTERS: Array<{ id: RadarMarketFilter; label: string }> = [
  { id: 'ALL', label: 'Todos' },
  { id: 'CARDS', label: 'Tarjetas' },
  { id: 'CORNERS', label: 'Córners' },
  { id: 'SHOTS', label: 'Remates' },
  { id: 'GOALS', label: 'Goles' }
];

export default function App() {
  const [route, setRoute] = useState<AppRoute>('dashboard');
  const [selectedMatchId, setSelectedMatchId] = useState<string | null>(null);
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [showKeyModal, setShowKeyModal] = useState(false);

  const [matches, setMatches] = useState<MatchSnapshot[]>([]);
  const [isSyncing, setIsSyncing] = useState(false);
  const [diagnostics, setDiagnostics] = useState<FeedDiagnostics>({
    connectionStatus: 'ACTUALIZANDO',
    primarySource: 'ESPN Live Feed',
    oddsSource: 'Comprobando proveedores...',
    lastUpdatedMs: 0,
    statusDetail: 'Conectando con competiciones en tiempo real...',
    apiFootballConfigured: false,
    sportmonksConfigured: false,
    oddsApiConfigured: false
  });

  const [pollingSec, setPollingSec] = useState<number>(30);
  const [filters, setFilters] = useState<MatchFilters>({
    selectedCountry: 'Todos',
    selectedCompetitionId: null,
    teamQuery: '',
    dateWindow: 'TODAY',
    liveOnly: false,
    knockoutOnly: false,
    postponedOnly: false
  });

  const [radarWindow, setRadarWindow] = useState<PredictionWindow>(5);
  const [radarMarketFilter, setRadarMarketFilter] = useState<RadarMarketFilter>('ALL');
  const [radarOnlyHighHit, setRadarOnlyHighHit] = useState<boolean>(true);
  const [vbHitTierFilter, setVbHitTierFilter] = useState<'ALL' | 'TOP_75' | 'SOLID_66'>('ALL');

  const [logs, setLogs] = useState<PredictionLog[]>(() => loadPredictionLogs());
  const [pinnedIds, setPinnedIds] = useState<string[]>(() => loadPinnedMatchIds());
  const [toasts, setToasts] = useState<ToastNotificationItem[]>([]);

  // Probability surge detection state
  const baselineProbsRef = useRef<Record<string, number>>({});
  const notifiedSurgeIdsRef = useRef<Set<string>>(new Set());
  const [dismissedSurgeIds, setDismissedSurgeIds] = useState<Set<string>>(new Set());
  const [probabilitySurges, setProbabilitySurges] = useState<ProbabilitySurgeEvent[]>([]);

  // Historical comparison state & per-match history cache for individual modeling
  const [historiesByMatchId, setHistoriesByMatchId] = useState<
    Record<string, { home: TeamHistoricalProfile | null; away: TeamHistoricalProfile | null }>
  >({});
  const [histMatchId, setHistMatchId] = useState<string | null>(null);
  const [histSampleSize, setHistSampleSize] = useState<number>(10);
  const [histLoading, setHistLoading] = useState(false);
  const [histPair, setHistPair] = useState<[TeamHistoricalProfile | null, TeamHistoricalProfile | null]>([
    null,
    null
  ]);

  const pushToast = useCallback((item: ToastNotificationItem) => {
    setToasts((prev) => [item, ...prev].slice(0, 3));
    window.setTimeout(() => {
      setToasts((prev) => prev.filter((t) => t.id !== item.id));
    }, 6500);
  }, []);

  const refreshFeed = useCallback(async () => {
    setIsSyncing(true);
    const targetComps = filters.selectedCompetitionId
      ? ALL_COMPETITIONS.filter((c) => c.id === filters.selectedCompetitionId)
      : filters.selectedCountry !== 'Todos'
        ? ALL_COMPETITIONS.filter((c) => c.country === filters.selectedCountry)
        : ALL_COMPETITIONS;

    const result = await fetchLiveCompetitions(targetComps, filters.dateWindow);
    setMatches(result.matches);
    setDiagnostics(result.diagnostics);
    setIsSyncing(false);

    // Preload real per-team historical profiles asynchronously for top active matches
    if (result.matches.length > 0) {
      fetchTeamHistoriesForMatches(result.matches, 30).then((loaded) => {
        setHistoriesByMatchId((prev) => ({ ...prev, ...loaded }));
      });
    }
  }, [filters.selectedCompetitionId, filters.selectedCountry, filters.dateWindow]);

  useEffect(() => {
    refreshFeed();
  }, [refreshFeed]);

  useEffect(() => {
    const timer = window.setInterval(() => {
      refreshFeed();
    }, pollingSec * 1000);
    return () => window.clearInterval(timer);
  }, [pollingSec, refreshFeed]);

  // Derived analytics
  const filteredMatches = useMemo(() => {
    const q = filters.teamQuery.trim().toLowerCase();
    return matches.filter((m) => {
      if (filters.selectedCountry !== 'Todos' && m.competition.country !== filters.selectedCountry)
        return false;
      if (filters.selectedCompetitionId && m.competition.id !== filters.selectedCompetitionId)
        return false;
      if (
        q &&
        !m.homeTeamName.toLowerCase().includes(q) &&
        !m.awayTeamName.toLowerCase().includes(q)
      ) {
        return false;
      }
      if (filters.liveOnly && m.status !== 'LIVE' && m.status !== 'HALFTIME') return false;
      if (filters.knockoutOnly && !m.isKnockout) return false;
      if (filters.postponedOnly && m.status !== 'POSTPONED') return false;
      return true;
    });
  }, [matches, filters]);

  const liveMatches = useMemo(
    () => matches.filter((m) => m.status === 'LIVE' || m.status === 'HALFTIME'),
    [matches]
  );

  const liveCardForecasts = useMemo(
    () =>
      liveMatches
        .map((m) => analyzeNextCard(m, radarWindow, m.timeline))
        .sort(
          (a, b) =>
            Number(b.hasSufficientData) - Number(a.hasSufficientData) ||
            (b.anyCardProbability ?? -1) - (a.anyCardProbability ?? -1)
        ),
    [liveMatches, radarWindow]
  );

  const liveRadarPredictions = useMemo(
    () =>
      liveMatches
        .flatMap((m) =>
          generateRadarPredictions(m, radarWindow, m.timeline).filter((p) => {
            if (p.eventType === 'NO_RELEVANT_EVENT') return false;
            if (radarMarketFilter === 'ALL') return true;
            if (radarMarketFilter === 'CARDS')
              return p.eventType === 'NEXT_CARD' || p.eventType === 'NEXT_FOUL';
            if (radarMarketFilter === 'CORNERS') return p.eventType === 'NEXT_CORNER';
            if (radarMarketFilter === 'SHOTS')
              return p.eventType === 'NEXT_SHOT' || p.eventType === 'NEXT_SHOT_ON_TARGET';
            return (
              p.eventType === 'NEXT_GOAL' ||
              p.eventType === 'HOME_GOAL' ||
              p.eventType === 'AWAY_GOAL'
            );
          })
        )
        .sort((a, b) => b.probability - a.probability),
    [liveMatches, radarWindow, radarMarketFilter]
  );

  const momentumAlerts = useMemo(
    () =>
      matches
        .filter((m) => m.status === 'LIVE')
        .flatMap((m) => detectMomentumAlerts(m, m.timeline)),
    [matches]
  );

  const allMarkets = useMemo(
    () =>
      matches
        .filter((m) => m.status !== 'FINISHED' && m.status !== 'POSTPONED')
        .slice(0, 35)
        .flatMap((m) => {
          const hist = historiesByMatchId[m.id];
          const raw = analyzeMarkets(m, hist?.home, hist?.away);
          return selectSmartMatchPicks(raw, 4);
        })
        .sort(
          (a, b) =>
            b.modelProbability - a.modelProbability ||
            (b.expectedValue ?? -1) - (a.expectedValue ?? -1)
        ),
    [matches, historiesByMatchId]
  );

  const allValueBets = useMemo(
    () =>
      matches
        .filter((m) => m.odds != null)
        .flatMap((m) => {
          const hist = historiesByMatchId[m.id];
          const eligible = analyzeMarkets(m, hist?.home, hist?.away).filter(
            (mk) => mk.confidence !== 'Baja' && mk.hasIndividualEvidence !== false
          );
          return detectValueBets(m, eligible);
        })
        .filter(
          (vb) =>
            vb.confidence !== 'Baja' &&
            isAboveMinHitRate(vb.modelProbability) &&
            vb.realDecimalOdds >= MIN_MARKET_ODDS
        )
        .sort(
          (a, b) =>
            Number(b.isConfirmedValueBet) - Number(a.isConfirmedValueBet) ||
            b.expectedValue - a.expectedValue ||
            b.modelProbability - a.modelProbability
        ),
    [matches, historiesByMatchId]
  );

  const highAccuracyRadarPredictions = useMemo(
    () =>
      liveRadarPredictions
        .filter((p) => isAboveMinHitRate(p.probability))
        .sort((a, b) => b.probability - a.probability),
    [liveRadarPredictions]
  );

  const modelPerformance = useMemo(() => computeModelPerformance(logs), [logs]);

  // Evaluate probability surges + trigger real-time Snackbar notifications
  useEffect(() => {
    const out = evaluateProbabilitySurges({
      previousBaseline: baselineProbsRef.current,
      livePredictions: liveRadarPredictions,
      cardForecasts: liveCardForecasts,
      momentumAlerts,
      alreadyNotifiedIds: notifiedSurgeIdsRef.current,
      dismissedIds: dismissedSurgeIds
    });
    baselineProbsRef.current = out.updatedBaseline;
    setProbabilitySurges(out.priorityAlerts);

    if (out.snackbarCandidate && !notifiedSurgeIdsRef.current.has(out.snackbarCandidate.id)) {
      notifiedSurgeIdsRef.current.add(out.snackbarCandidate.id);
      pushToast({
        id: `toast_${out.snackbarCandidate.id}_${Date.now()}`,
        surge: out.snackbarCandidate
      });
    }
  }, [liveRadarPredictions, liveCardForecasts, momentumAlerts, dismissedSurgeIds, pushToast]);

  // Auto-verify pending prediction outcomes against live match events
  useEffect(() => {
    if (matches.length === 0 || logs.length === 0) return;
    const byId = new Map(matches.map((m) => [m.id, m]));
    const pending = logs.filter((l) => l.status === 'PENDING');
    if (pending.length === 0) return;
    const decisions = evaluatePendingRadarOutcomes(pending, byId);
    if (decisions.length > 0) {
      let updated = logs;
      for (const d of decisions) {
        updated = updatePredictionStatus(d.log.id, d.status);
      }
      setLogs(updated);
    }
  }, [matches, logs]);

  const openMatchDetail = useCallback(async (matchId: string) => {
    setSelectedMatchId(matchId);
    setRoute('match_detail');
    const found = matches.find((m) => m.id === matchId);
    if (found) {
      const [updated, homeH, awayH] = await Promise.all([
        enrichEspnMatchSummary(found),
        fetchTeamHistory(found.competition, found.homeTeamId, found.homeTeamName, 10, true),
        fetchTeamHistory(found.competition, found.awayTeamId, found.awayTeamName, 10, true)
      ]);
      setMatches((prev) => prev.map((m) => (m.id === matchId ? updated : m)));
      setHistoriesByMatchId((prev) => ({
        ...prev,
        [matchId]: { home: homeH, away: awayH }
      }));
    }
  }, [matches]);

  const handleLogCardForecast = (f: NextCardForecast) => {
    if (!f.hasSufficientData || f.anyCardProbability == null) {
      pushToast({ id: `t_${Date.now()}`, message: 'Datos insuficientes para registrar.' });
      return;
    }
    setLogs(
      appendPredictionLog({
        matchId: f.matchId,
        matchTitle: f.matchTitle,
        competitionName: f.competitionName,
        minute: f.minute,
        market: 'NEXT_CARD',
        selection: `Próxima tarjeta (${f.window} min) • ${f.highestRiskSide}`,
        modelProbability: f.anyCardProbability,
        methodology: f.methodology,
        status: 'PENDING'
      })
    );
    pushToast({ id: `t_${Date.now()}`, message: `Registrada Próxima Tarjeta (${f.matchTitle}).` });
  };

  const handleLogRadarPrediction = (p: RadarPrediction) => {
    setLogs(
      appendPredictionLog({
        matchId: p.matchId,
        matchTitle: p.matchTitle,
        competitionName: p.competitionName,
        minute: p.minute,
        market: p.eventType,
        selection: `${p.favoredSide} (${p.window} min)`,
        modelProbability: p.probability,
        methodology: p.methodology,
        status: 'PENDING'
      })
    );
    pushToast({ id: `t_${Date.now()}`, message: `Predicción registrada (${p.matchTitle}).` });
  };

  const handleLogMarket = (m: MarketAnalysis, odds?: number, ev?: number) => {
    const min = matches.find((x) => x.id === m.matchId)?.minute ?? 0;
    setLogs(
      appendPredictionLog({
        matchId: m.matchId,
        matchTitle: m.matchTitle,
        competitionName: m.competitionName,
        minute: min,
        market: m.marketName,
        selection: m.selection,
        modelProbability: m.modelProbability,
        decimalOdds: odds ?? null,
        expectedValue: ev ?? null,
        methodology: m.methodology,
        status: 'PENDING'
      })
    );
    pushToast({ id: `t_${Date.now()}`, message: `Mercado registrado (${m.selection}).` });
  };

  const handleLogValueBet = (vb: ValueBetOpportunity) => {
    const min = matches.find((x) => x.id === vb.matchId)?.minute ?? 0;
    setLogs(
      appendPredictionLog({
        matchId: vb.matchId,
        matchTitle: vb.matchTitle,
        competitionName: vb.competitionName,
        minute: min,
        market: vb.marketName,
        selection: vb.selection,
        modelProbability: vb.modelProbability,
        decimalOdds: vb.realDecimalOdds,
        expectedValue: vb.expectedValue,
        methodology: vb.methodology,
        status: 'PENDING'
      })
    );
    pushToast({ id: `t_${Date.now()}`, message: `Value Bet auditado (${vb.selection}).` });
  };

  const loadHistoryForMatch = useCallback(
    async (matchId: string, sample: number) => {
      const m = matches.find((x) => x.id === matchId);
      if (!m) return;
      setHistMatchId(matchId);
      setHistSampleSize(sample);
      setHistLoading(true);
      const [h, a] = await Promise.all([
        fetchTeamHistory(m.competition, m.homeTeamId, m.homeTeamName, sample, true),
        fetchTeamHistory(m.competition, m.awayTeamId, m.awayTeamName, sample, true)
      ]);
      setHistPair([h, a]);
      setHistLoading(false);
    },
    [matches]
  );

  useEffect(() => {
    if (route === 'history' && !histMatchId && matches.length > 0) {
      loadHistoryForMatch(matches[0].id, histSampleSize);
    }
  }, [route, histMatchId, matches, histSampleSize, loadHistoryForMatch]);

  const selectedMatch = matches.find((m) => m.id === selectedMatchId) ?? null;
  const currentTitle =
    route === 'match_detail'
      ? selectedMatch
        ? `${selectedMatch.homeShortName} vs ${selectedMatch.awayShortName}`
        : 'Ficha del Partido'
      : NAV_ITEMS.find((n) => n.route === route)?.label.replace(/^\d+\.\s*/, '') ??
        'Football Radar AI';

  return (
    <div className="app-shell">
      {drawerOpen && (
        <div className="drawer-backdrop" onClick={() => setDrawerOpen(false)} />
      )}

      {/* Sidebar */}
      <aside className={`sidebar ${drawerOpen ? 'mobile-open' : ''}`}>
        <div className="sidebar-brand">
          <h1>FOOTBALL RADAR AI</h1>
          <p>Plataforma Predictiva en Tiempo Real</p>
        </div>

        <nav style={{ flex: 1 }}>
          {NAV_ITEMS.map((item) => (
            <button
              key={item.route}
              type="button"
              className={`nav-item ${route === item.route ? 'active' : ''}`}
              onClick={() => {
                setRoute(item.route);
                setDrawerOpen(false);
              }}
            >
              {item.icon}
              <span>{item.label}</span>
            </button>
          ))}
        </nav>

        <div style={{ borderTop: '1px solid var(--border)', paddingTop: 12, marginTop: 10 }}>
          <div className="mono" style={{ fontSize: 10, color: 'var(--slate)', marginBottom: 6 }}>
            FRECUENCIA DE ACTUALIZACIÓN
          </div>
          <div style={{ display: 'flex', gap: 6 }}>
            {[15, 30, 60].map((sec) => (
              <button
                key={sec}
                type="button"
                className={`chip ${pollingSec === sec ? 'selected' : ''}`}
                onClick={() => setPollingSec(sec)}
                style={{ flex: 1, justifyContent: 'center', minHeight: 32, padding: '4px 8px' }}
              >
                {sec}s
              </button>
            ))}
          </div>
          <button
            type="button"
            className="btn"
            onClick={() => setShowKeyModal(true)}
            style={{ width: '100%', marginTop: 10 }}
          >
            <KeyRound size={15} color="var(--cyan)" /> Claves API opcionales
          </button>
        </div>
      </aside>

      {/* Main Content */}
      <div className="main-area">
        <header className="topbar">
          <div className="topbar-left">
            <button
              type="button"
              className="btn-icon mobile-only"
              aria-label="Abrir menú"
              onClick={() => setDrawerOpen(true)}
            >
              <Menu size={18} />
            </button>
            <h2 className="topbar-title">{currentTitle}</h2>
          </div>

          <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
            <span className="pill" style={{ background: 'var(--deep-emerald)', color: 'var(--neon-green)' }}>
              {liveMatches.length} EN VIVO
            </span>
            <button
              type="button"
              className="btn"
              onClick={refreshFeed}
              title="Sincronizar ahora"
            >
              <RefreshCw size={15} color="var(--neon-green)" />
              <span>Sincronizar</span>
            </button>
          </div>
        </header>

        <main className="content-wrap">
          {route === 'dashboard' && (
            <>
              <div className="hero-banner">
                <div className="hero-kicker">CENTRO DE INTELIGENCIA</div>
                <h2 className="hero-title">Football Radar AI</h2>
                <p className="hero-sub">
                  {ALL_COMPETITIONS.length} competiciones • Modelos Poisson, Supervivencia en Competencia y Regresión Logística en vivo
                </p>
              </div>

              <ConnectionTelemetryBanner
                diagnostics={diagnostics}
                isSyncing={isSyncing}
                onRefresh={refreshFeed}
              />

              {/* Priority Probability Surge Banners on Dashboard */}
              <PriorityAlertBannerDeck
                alerts={probabilitySurges}
                onOpenMatch={openMatchDetail}
                onDismissAlert={(id) =>
                  setDismissedSurgeIds((prev) => new Set([...prev, id]))
                }
              />

              <div className="kpi-grid">
                <div className="kpi-card" onClick={() => setRoute('live')}>
                  <div className="kpi-label">En vivo</div>
                  <div className="kpi-value" style={{ color: 'var(--neon-green)' }}>
                    {liveMatches.length}
                  </div>
                </div>
                <div className="kpi-card" onClick={() => setRoute('radar')}>
                  <div className="kpi-label">Alertas</div>
                  <div className="kpi-value" style={{ color: 'var(--amber)' }}>
                    {probabilitySurges.length || momentumAlerts.length}
                  </div>
                </div>
                <div className="kpi-card" onClick={() => setRoute('value_bets')}>
                  <div className="kpi-label">Value Bets</div>
                  <div className="kpi-value" style={{ color: 'var(--cyan)' }}>
                    {allValueBets.filter((v) => v.isConfirmedValueBet).length}
                  </div>
                </div>
                <div className="kpi-card" onClick={() => setRoute('performance')}>
                  <div className="kpi-label">Brier Score</div>
                  <div className="kpi-value" style={{ color: 'var(--crisp-white)' }}>
                    {modelPerformance.brierScore != null
                      ? modelPerformance.brierScore.toFixed(3)
                      : 'N/D'}
                  </div>
                </div>
              </div>

              <div className="chip-row">
                <button type="button" className="chip" onClick={() => setRoute('corners')}>
                  <Flag size={14} color="var(--neon-green)" /> Córners
                </button>
                <button type="button" className="chip" onClick={() => setRoute('shots')}>
                  <SportsSoccer size={14} color="var(--neon-green)" /> Remates
                </button>
                <button type="button" className="chip" onClick={() => setRoute('goals')}>
                  <TrendingUp size={14} color="var(--neon-green)" /> Goles
                </button>
                <button type="button" className="chip" onClick={() => setRoute('cards')}>
                  <Style size={14} color="var(--amber)" /> Tarjetas
                </button>
                <button type="button" className="chip" onClick={() => setRoute('history')}>
                  <History size={14} color="var(--cyan)" /> Historial
                </button>
                <button type="button" className="chip" onClick={() => setRoute('performance')}>
                  <BarChart3 size={14} color="var(--cyan)" /> Rendimiento
                </button>
              </div>

              {momentumAlerts.length > 0 && (
                <>
                  <div className="display" style={{ fontSize: 16, fontWeight: 700, color: 'var(--amber)' }}>
                    Radar de Cambios de Ritmo
                  </div>
                  <div className="cards-grid-2">
                    {momentumAlerts.slice(0, 4).map((a) => (
                      <MomentumAlertCard
                        key={a.id}
                        alert={a}
                        onClick={() => openMatchDetail(a.matchId)}
                      />
                    ))}
                  </div>
                </>
              )}

              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                <span className="display" style={{ fontSize: 16, fontWeight: 700 }}>
                  Picks en Vivo (&gt; 65% Acierto • Mayor a Menor)
                </span>
                <button type="button" className="btn btn-ghost" onClick={() => setRoute('radar')} style={{ color: 'var(--neon-green)' }}>
                  Ver todo
                </button>
              </div>

              {highAccuracyRadarPredictions.length === 0 ? (
                <EmptyDataNotice
                  title="Sin picks en vivo > 65% en esta ventana"
                  subtitle="Cambia a ventanas de 10/15 min en el Radar Predictivo o revisa los Mejores Picks del Día debajo."
                />
              ) : (
                <div className="cards-grid-2">
                  {highAccuracyRadarPredictions.slice(0, 4).map((p) => (
                    <RadarPredictionCard
                      key={`${p.matchId}_${p.eventType}_${p.window}`}
                      prediction={p}
                      onLogPrediction={() => handleLogRadarPrediction(p)}
                    />
                  ))}
                </div>
              )}

              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                <span className="display" style={{ fontSize: 16, fontWeight: 700 }}>
                  Mejores Picks del Día (&gt; 65% Acierto • Mayor a Menor)
                </span>
                <button type="button" className="btn btn-ghost" onClick={() => setRoute('goals')} style={{ color: 'var(--neon-green)' }}>
                  Explorar mercados
                </button>
              </div>

              {allMarkets.length === 0 ? (
                <EmptyDataNotice
                  title={isSyncing ? 'Analizando historial individual de clubes...' : 'Sin picks con > 65% de acierto confirmado'}
                  subtitle="El motor evalúa forma reciente, localía, córners, remates y tarjetas individuales sin rellenar selecciones por defecto."
                />
              ) : (
                <div className="cards-grid-2">
                  {allMarkets.slice(0, 6).map((m) => (
                    <MarketAnalysisCard
                      key={`dash_${m.matchId}_${m.marketName}_${m.selection}`}
                      market={m}
                      onLogMarket={() => handleLogMarket(m)}
                      onOpenMatch={() => openMatchDetail(m.matchId)}
                    />
                  ))}
                </div>
              )}

              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                <span className="display" style={{ fontSize: 16, fontWeight: 700 }}>
                  Partidos Destacados
                </span>
                <button type="button" className="btn btn-ghost" onClick={() => setRoute('live')} style={{ color: 'var(--neon-green)' }}>
                  Calendario completo
                </button>
              </div>

              {matches.length === 0 ? (
                <EmptyDataNotice
                  title="Sin partidos para mostrar"
                  subtitle="No hay encuentros devueltos por las fuentes reales para la ventana de fecha actual."
                />
              ) : (
                <div className="cards-grid-2">
                  {matches.slice(0, 8).map((m) => (
                    <MatchSummaryCard
                      key={m.id}
                      match={m}
                      isPinned={pinnedIds.includes(m.id)}
                      onTogglePin={() => setPinnedIds(togglePinnedMatchId(m.id))}
                      onOpen={() => openMatchDetail(m.id)}
                    />
                  ))}
                </div>
              )}
            </>
          )}

          {route === 'live' && (
            <>
              <ConnectionTelemetryBanner
                diagnostics={diagnostics}
                isSyncing={isSyncing}
                onRefresh={refreshFeed}
              />

              <div className="card" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
                <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap' }}>
                  <div style={{ position: 'relative', flex: '1 1 220px' }}>
                    <input
                      type="text"
                      className="input"
                      placeholder="Buscar equipo..."
                      value={filters.teamQuery}
                      onChange={(e) => setFilters((f) => ({ ...f, teamQuery: e.target.value }))}
                      style={{ width: '100%', paddingLeft: 34 }}
                    />
                    <span style={{ position: 'absolute', left: 10, top: 10, pointerEvents: 'none' }}>
                      <Search size={16} color="var(--slate)" />
                    </span>
                  </div>

                  <select
                    className="select"
                    value={filters.selectedCountry}
                    onChange={(e) =>
                      setFilters((f) => ({
                        ...f,
                        selectedCountry: e.target.value,
                        selectedCompetitionId: null
                      }))
                    }
                  >
                    {COUNTRIES.map((c) => (
                      <option key={c} value={c}>
                        País: {c}
                      </option>
                    ))}
                  </select>

                  <select
                    className="select"
                    value={filters.selectedCompetitionId ?? ''}
                    onChange={(e) =>
                      setFilters((f) => ({
                        ...f,
                        selectedCompetitionId: e.target.value || null
                      }))
                    }
                  >
                    <option value="">Todas las competiciones ({ALL_COMPETITIONS.length})</option>
                    {ALL_COMPETITIONS.map((c) => (
                      <option key={c.id} value={c.id}>
                        {c.name} ({c.country})
                      </option>
                    ))}
                  </select>
                </div>

                <div className="chip-row">
                  {(['TODAY', 'YESTERDAY', 'TOMORROW', 'WEEK'] as DateWindowFilter[]).map((dw) => (
                    <button
                      key={dw}
                      type="button"
                      className={`chip ${filters.dateWindow === dw ? 'selected' : ''}`}
                      onClick={() => setFilters((f) => ({ ...f, dateWindow: dw }))}
                    >
                      {dw === 'TODAY'
                        ? 'Hoy'
                        : dw === 'YESTERDAY'
                          ? 'Ayer'
                          : dw === 'TOMORROW'
                            ? 'Mañana'
                            : 'Semana'}
                    </button>
                  ))}
                  <button
                    type="button"
                    className={`chip ${filters.liveOnly ? 'selected-cyan' : ''}`}
                    onClick={() => setFilters((f) => ({ ...f, liveOnly: !f.liveOnly }))}
                  >
                    Solo en vivo
                  </button>
                  <button
                    type="button"
                    className={`chip ${filters.knockoutOnly ? 'selected-cyan' : ''}`}
                    onClick={() => setFilters((f) => ({ ...f, knockoutOnly: !f.knockoutOnly }))}
                  >
                    Eliminatorias
                  </button>
                  <button
                    type="button"
                    className={`chip ${filters.postponedOnly ? 'selected-cyan' : ''}`}
                    onClick={() => setFilters((f) => ({ ...f, postponedOnly: !f.postponedOnly }))}
                  >
                    Aplazados
                  </button>
                </div>
              </div>

              {filteredMatches.length === 0 ? (
                <EmptyDataNotice
                  title="Sin encuentros para los filtros actuales"
                  subtitle="Prueba ampliar la ventana de fechas o seleccionar Todas las competiciones."
                />
              ) : (
                <div className="cards-grid-2">
                  {filteredMatches.map((m) => (
                    <MatchSummaryCard
                      key={m.id}
                      match={m}
                      isPinned={pinnedIds.includes(m.id)}
                      onTogglePin={() => setPinnedIds(togglePinnedMatchId(m.id))}
                      onOpen={() => openMatchDetail(m.id)}
                    />
                  ))}
                </div>
              )}
            </>
          )}

          {route === 'radar' && (
            <>
              <ConnectionTelemetryBanner
                diagnostics={diagnostics}
                isSyncing={isSyncing}
                onRefresh={refreshFeed}
              />

              <div className="card" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
                <div className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
                  VENTANA PREDICTIVA EN VIVO
                </div>
                <div className="chip-row">
                  {WINDOWS.map((w) => (
                    <button
                      key={w}
                      type="button"
                      className={`chip ${radarWindow === w ? 'selected' : ''}`}
                      onClick={() => setRadarWindow(w)}
                    >
                      Próximos {w} min
                    </button>
                  ))}
                </div>

                <div className="mono" style={{ fontSize: 11, color: 'var(--slate)', marginTop: 4 }}>
                  RADARES INDEPENDIENTES POR MERCADO
                </div>
                <div className="chip-row">
                  {MARKET_FILTERS.map((mf) => (
                    <button
                      key={mf.id}
                      type="button"
                      className={`chip ${radarMarketFilter === mf.id ? 'selected-cyan' : ''}`}
                      onClick={() => setRadarMarketFilter(mf.id)}
                    >
                      {mf.label}
                    </button>
                  ))}
                  <button
                    type="button"
                    className={`chip ${radarOnlyHighHit ? 'selected' : ''}`}
                    onClick={() => setRadarOnlyHighHit((v) => !v)}
                  >
                    {radarOnlyHighHit ? 'Solo > 65% acierto ✓' : 'Mostrar todos los %'}
                  </button>
                </div>
              </div>

              {(radarMarketFilter === 'ALL' || radarMarketFilter === 'CARDS') &&
                liveCardForecasts.length > 0 && (
                  <>
                    <div className="display" style={{ fontSize: 16, fontWeight: 700, color: 'var(--amber)' }}>
                      Radar Disciplinario: Próxima Tarjeta ({liveCardForecasts.length})
                    </div>
                    <div className="cards-grid-2">
                      {liveCardForecasts.map((f) => (
                        <NextCardPredictionCard
                          key={`${f.matchId}_${f.window}`}
                          forecast={f}
                          onLogForecast={() => handleLogCardForecast(f)}
                          onOpenMatch={() => openMatchDetail(f.matchId)}
                        />
                      ))}
                    </div>
                  </>
                )}

              {(() => {
                const visibleRadar = liveRadarPredictions.filter((p) => {
                  if (radarMarketFilter === 'ALL' && p.eventType === 'NEXT_CARD') return false;
                  if (radarOnlyHighHit && !isAboveMinHitRate(p.probability)) return false;
                  return true;
                });
                return (
                  <>
                    <div className="display" style={{ fontSize: 16, fontWeight: 700 }}>
                      Acontecimientos Probables ({visibleRadar.length})
                    </div>
                    {visibleRadar.length === 0 && liveCardForecasts.length === 0 ? (
                      <EmptyDataNotice
                        title="Sin eventos en vivo para proyectar"
                        subtitle="El radar predictivo calcula probabilidades dinámicas cuando hay partidos en directo con métricas estadísticas reales."
                      />
                    ) : visibleRadar.length === 0 ? (
                      <EmptyDataNotice
                        title="Sin picks en vivo > 65% para esta ventana"
                        subtitle="Prueba seleccionar una ventana de 10 o 15 min o desactiva el filtro 'Solo > 65% acierto' para ver probabilidades menores."
                      />
                    ) : (
                      <div className="cards-grid-2">
                        {visibleRadar.map((p) => (
                          <RadarPredictionCard
                            key={`${p.matchId}_${p.eventType}_${p.window}`}
                            prediction={p}
                            onLogPrediction={() => handleLogRadarPrediction(p)}
                          />
                        ))}
                      </div>
                    )}
                  </>
                );
              })()}
            </>
          )}

          {route === 'value_bets' && (
            <>
              <ConnectionTelemetryBanner
                diagnostics={diagnostics}
                isSyncing={isSyncing}
                onRefresh={refreshFeed}
              />

              <div className="card" style={{ borderColor: 'rgba(56, 189, 248, 0.35)' }}>
                <div className="display" style={{ fontSize: 16, fontWeight: 700, color: 'var(--cyan)' }}>
                  Value Bets — Picks &gt; 65% Acierto (Mayor a Menor • Cuotas ≥ 1.50)
                </div>
                <p style={{ margin: '6px 0 10px', fontSize: 12, color: 'var(--slate)' }}>
                  Probabilidad implícita = 1 / Cuota decimal • Ordenados de mayor a menor % de acierto estimado • Filtro estricto: &gt; 65% de acierto y mercados razonables con cuota real ≥ 1.50.
                </p>
                <div className="chip-row">
                  <button
                    type="button"
                    className={`chip ${vbHitTierFilter === 'ALL' ? 'selected-cyan' : ''}`}
                    onClick={() => setVbHitTierFilter('ALL')}
                  >
                    Todos &gt; 65% ({allValueBets.length})
                  </button>
                  <button
                    type="button"
                    className={`chip ${vbHitTierFilter === 'TOP_75' ? 'selected' : ''}`}
                    onClick={() => setVbHitTierFilter('TOP_75')}
                  >
                    <CheckCircle2 size={14} color="var(--neon-green)" /> ≥ 75% Acierto (
                    {allValueBets.filter((v) => Math.round(v.modelProbability * 100) >= 75).length})
                  </button>
                  <button
                    type="button"
                    className={`chip ${vbHitTierFilter === 'SOLID_66' ? 'selected-cyan' : ''}`}
                    onClick={() => setVbHitTierFilter('SOLID_66')}
                  >
                    <Speed size={14} color="var(--cyan)" /> 66%–74% Acierto (
                    {
                      allValueBets.filter((v) => {
                        const pct = Math.round(v.modelProbability * 100);
                        return pct >= 66 && pct < 75;
                      }).length
                    }
                    )
                  </button>
                </div>
              </div>

              {allValueBets.filter((v) => {
                const pct = Math.round(v.modelProbability * 100);
                if (vbHitTierFilter === 'TOP_75') return pct >= 75;
                if (vbHitTierFilter === 'SOLID_66') return pct >= 66 && pct < 75;
                return true;
              }).length === 0 ? (
                <EmptyDataNotice
                  title="NO HAY PICKS CON VALOR MATEMÁTICO CONFIRMADO"
                  subtitle={
                    diagnostics.oddsApiConfigured
                      ? 'Ningún mercado evaluado con evidencia individual y cuota real ≥ 1.50 ofrece valor esperado positivo suficiente.'
                      : 'Sin proveedor de cuotas activo (ODDS_API_KEY). El motor no inventa cuotas; muestra predicciones estadísticas en la ficha de cada partido.'
                  }
                />
              ) : (
                <div className="cards-grid-2">
                  {allValueBets
                    .filter((v) => {
                      const pct = Math.round(v.modelProbability * 100);
                      if (vbHitTierFilter === 'TOP_75') return pct >= 75;
                      if (vbHitTierFilter === 'SOLID_66') return pct >= 66 && pct < 75;
                      return true;
                    })
                    .map((vb) => (
                      <ValueBetCard
                        key={`${vb.matchId}_${vb.marketName}_${vb.selection}`}
                        opportunity={vb}
                        onLogValueBet={() => handleLogValueBet(vb)}
                      />
                    ))}
                </div>
              )}
            </>
          )}

          {(route === 'corners' || route === 'shots' || route === 'goals' || route === 'cards') && (
            <SpecializedMarketSection
              category={
                route === 'corners'
                  ? 'CORNERS'
                  : route === 'shots'
                    ? 'SHOTS'
                    : route === 'goals'
                      ? 'GOALS'
                      : 'CARDS'
              }
              diagnostics={diagnostics}
              isSyncing={isSyncing}
              allMarkets={allMarkets}
              cardForecasts={liveCardForecasts}
              onRefresh={refreshFeed}
              onLogCardForecast={handleLogCardForecast}
              onLogMarket={handleLogMarket}
              onOpenMatch={openMatchDetail}
            />
          )}

          {route === 'history' && (
            <>
              <div className="card">
                <div className="display" style={{ fontSize: 17, fontWeight: 700 }}>
                  Estadísticas Históricas y Tendencias
                </div>
                <p style={{ margin: '4px 0 10px', fontSize: 12, color: 'var(--slate)' }}>
                  Comparativa real de rendimiento reciente (últimos 5, 10 y 15 partidos) desde calendarios oficiales.
                </p>
                <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap', alignItems: 'center' }}>
                  <select
                    className="select"
                    value={histMatchId ?? ''}
                    onChange={(e) => loadHistoryForMatch(e.target.value, histSampleSize)}
                  >
                    {matches.slice(0, 30).map((m) => (
                      <option key={m.id} value={m.id}>
                        {m.homeTeamName} vs {m.awayTeamName} ({m.competition.shortName})
                      </option>
                    ))}
                  </select>
                  <div className="chip-row">
                    {[5, 10, 15].map((n) => (
                      <button
                        key={n}
                        type="button"
                        className={`chip ${histSampleSize === n ? 'selected' : ''}`}
                        onClick={() => histMatchId && loadHistoryForMatch(histMatchId, n)}
                      >
                        {n}P
                      </button>
                    ))}
                  </div>
                </div>
              </div>

              {histLoading ? (
                <div className="card" style={{ textAlign: 'center', padding: 30 }}>
                  Cargando historial real de clubes...
                </div>
              ) : !histPair[0] && !histPair[1] ? (
                <EmptyDataNotice
                  title="Selecciona un partido para consultar historial"
                  subtitle="Los promedios se calculan en vivo desde los últimos partidos finalizados de cada club."
                />
              ) : (
                <div className="cards-grid-2">
                  {histPair.map(
                    (prof) =>
                      prof && (
                        <div key={prof.teamId} className="card">
                          <div className="display" style={{ fontSize: 16, fontWeight: 700 }}>
                            {prof.teamName} ({prof.sampleSize} PJ)
                          </div>
                          <div className="mono" style={{ fontSize: 12, color: 'var(--neon-green)', marginTop: 6 }}>
                            GF/p: {prof.avgGoalsFor.toFixed(2)} • GC/p: {prof.avgGoalsAgainst.toFixed(2)}
                          </div>
                          <div style={{ marginTop: 10, display: 'flex', flexDirection: 'column', gap: 5 }}>
                            {prof.matches.map((hm) => (
                              <div
                                key={hm.matchId + hm.dateIso}
                                style={{
                                  display: 'flex',
                                  justifyContent: 'space-between',
                                  fontSize: 12,
                                  padding: '5px 8px',
                                  background: 'var(--pitch)',
                                  borderRadius: 6
                                }}
                              >
                                <span style={{ color: 'var(--slate)' }}>
                                  {hm.dateIso} • {hm.isHome ? 'vs' : '@'} {hm.opponentName}
                                </span>
                                <span
                                  className="mono"
                                  style={{
                                    fontWeight: 700,
                                    color:
                                      hm.goalsFor > hm.goalsAgainst
                                        ? 'var(--neon-green)'
                                        : hm.goalsFor === hm.goalsAgainst
                                          ? 'var(--amber)'
                                          : 'var(--crimson)'
                                  }}
                                >
                                  {hm.goalsFor} - {hm.goalsAgainst}
                                </span>
                              </div>
                            ))}
                          </div>
                          {prof.missingNote && (
                            <div style={{ marginTop: 8, fontSize: 11, color: 'var(--amber)' }}>
                              {prof.missingNote}
                            </div>
                          )}
                        </div>
                      )
                  )}
                </div>
              )}
            </>
          )}

          {route === 'performance' && (
            <>
              <div className="card">
                <div className="display" style={{ fontSize: 17, fontWeight: 700 }}>
                  Rendimiento y Calibración del Modelo
                </div>
                <div className="kpi-grid" style={{ marginTop: 12 }}>
                  <div>
                    <div className="kpi-label">Registradas</div>
                    <div className="kpi-value">{modelPerformance.totalLogged}</div>
                  </div>
                  <div>
                    <div className="kpi-label">Acierto</div>
                    <div className="kpi-value" style={{ color: 'var(--neon-green)' }}>
                      {modelPerformance.settledCount > 0
                        ? `${Math.round(modelPerformance.hitRate * 100)}%`
                        : 'N/D'}
                    </div>
                  </div>
                  <div>
                    <div className="kpi-label">Brier Score</div>
                    <div className="kpi-value" style={{ color: 'var(--cyan)' }}>
                      {modelPerformance.brierScore != null
                        ? modelPerformance.brierScore.toFixed(4)
                        : 'N/D'}
                    </div>
                  </div>
                  <div>
                    <div className="kpi-label">Log Loss</div>
                    <div className="kpi-value" style={{ color: 'var(--amber)' }}>
                      {modelPerformance.logLoss != null ? modelPerformance.logLoss.toFixed(4) : 'N/D'}
                    </div>
                  </div>
                </div>
                <div style={{ marginTop: 10, fontSize: 12, color: 'var(--slate)' }}>
                  Pendientes: {modelPerformance.pendingCount} • Liquidadas:{' '}
                  {modelPerformance.settledCount} ({modelPerformance.wonCount}W /{' '}
                  {modelPerformance.lostCount}L) • ROI simulado:{' '}
                  {modelPerformance.simulatedRoiPct != null
                    ? `${modelPerformance.simulatedRoiPct.toFixed(1)}%`
                    : 'Requiere cuotas'}
                </div>
              </div>

              <CalibrationCurveChart buckets={modelPerformance.calibrationBuckets} />

              {logs.length === 0 ? (
                <EmptyDataNotice
                  title="Sin predicciones registradas todavía"
                  subtitle="Pulsa 'Registrar' en cualquier tarjeta del Radar Predictivo, Mercados o Value Bets para auditar el rendimiento real del modelo."
                />
              ) : (
                <div className="cards-grid-2">
                  {logs.map((log) => {
                    const stColor =
                      log.status === 'WON'
                        ? 'var(--neon-green)'
                        : log.status === 'LOST'
                          ? 'var(--crimson)'
                          : log.status === 'VOID'
                            ? 'var(--slate)'
                            : 'var(--amber)';
                    return (
                      <div key={log.id} className="card" style={{ borderColor: stColor }}>
                        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                          <div>
                            <div className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
                              {log.matchTitle} • Min {log.minute}&apos;
                            </div>
                            <div className="display" style={{ fontSize: 15, fontWeight: 700 }}>
                              {log.market}: {log.selection}
                            </div>
                          </div>
                          <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                            <span className="mono" style={{ fontSize: 12, fontWeight: 700, color: stColor }}>
                              {log.status}
                            </span>
                            <button
                              type="button"
                              className="btn-icon"
                              aria-label="Eliminar registro"
                              onClick={() => setLogs(removePredictionLog(log.id))}
                              style={{ width: 32, height: 32, minWidth: 32, minHeight: 32 }}
                            >
                              <Trash2 size={14} color="var(--muted)" />
                            </button>
                          </div>
                        </div>
                        <div className="mono" style={{ fontSize: 11, color: 'var(--cyan)', marginTop: 6 }}>
                          Prob. IA: {Math.round(log.modelProbability * 100)}%
                          {log.decimalOdds != null ? ` • Cuota: ${log.decimalOdds}` : ''}
                          {log.brierContribution != null
                            ? ` • Brier: ${log.brierContribution.toFixed(4)}`
                            : ''}
                        </div>
                        {log.status === 'PENDING' && (
                          <div style={{ display: 'flex', gap: 8, marginTop: 10 }}>
                            <button
                              type="button"
                              className="btn"
                              onClick={() => setLogs(updatePredictionStatus(log.id, 'WON'))}
                              style={{ color: 'var(--neon-green)', borderColor: 'var(--neon-green)' }}
                            >
                              Marcar Acierto
                            </button>
                            <button
                              type="button"
                              className="btn"
                              onClick={() => setLogs(updatePredictionStatus(log.id, 'LOST'))}
                              style={{ color: 'var(--crimson)', borderColor: 'var(--crimson)' }}
                            >
                              Marcar Fallo
                            </button>
                          </div>
                        )}
                      </div>
                    );
                  })}
                </div>
              )}
            </>
          )}

          {route === 'match_detail' && selectedMatch && (
            <MatchDetailView
              match={selectedMatch}
              homeHistory={historiesByMatchId[selectedMatch.id]?.home ?? null}
              awayHistory={historiesByMatchId[selectedMatch.id]?.away ?? null}
              onBack={() => setRoute('dashboard')}
              onRefreshMatch={() => openMatchDetail(selectedMatch.id)}
              onLogCardForecast={handleLogCardForecast}
              onLogRadarPrediction={handleLogRadarPrediction}
              onLogMarket={handleLogMarket}
              onLogValueBet={handleLogValueBet}
            />
          )}
        </main>
      </div>

      {/* Mobile Bottom Nav */}
      <nav className="bottom-nav">
        {NAV_ITEMS.filter((n) =>
          ['dashboard', 'live', 'radar', 'value_bets', 'performance'].includes(n.route)
        ).map((item) => (
          <button
            key={item.route}
            type="button"
            className={`bottom-nav-btn ${route === item.route ? 'active' : ''}`}
            onClick={() => setRoute(item.route)}
          >
            {item.icon}
            <span>{item.shortLabel}</span>
          </button>
        ))}
      </nav>

      {/* Real-time Probability Surge Snackbar Stack */}
      <ProbabilitySurgeSnackbarStack
        items={toasts}
        onOpenMatch={openMatchDetail}
        onDismiss={(id) => setToasts((prev) => prev.filter((t) => t.id !== id))}
      />

      {showKeyModal && (
        <ProviderKeysModal
          onClose={() => setShowKeyModal(false)}
          onSaved={() => {
            setShowKeyModal(false);
            refreshFeed();
          }}
        />
      )}
    </div>
  );
}

const SpecializedMarketSection: React.FC<{
  category: MarketCategory;
  diagnostics: FeedDiagnostics;
  isSyncing: boolean;
  allMarkets: MarketAnalysis[];
  cardForecasts: NextCardForecast[];
  onRefresh: () => void;
  onLogCardForecast: (f: NextCardForecast) => void;
  onLogMarket: (m: MarketAnalysis) => void;
  onOpenMatch: (matchId: string) => void;
}> = ({
  category,
  diagnostics,
  isSyncing,
  allMarkets,
  cardForecasts,
  onRefresh,
  onLogCardForecast,
  onLogMarket,
  onOpenMatch
}) => {
  const filtered = allMarkets.filter((m) => m.category === category);
  const meta: Record<MarketCategory, { title: string; subtitle: string }> = {
    CORNERS: {
      title: 'Análisis de Córners',
      subtitle: 'Total, por equipo y líneas alternativas mediante Poisson compuesto en vivo.'
    },
    SHOTS: {
      title: 'Análisis de Remates',
      subtitle: 'Remates totales y remates a puerta ponderados por ritmo territorial.'
    },
    GOALS: {
      title: 'Análisis de Goles',
      subtitle: 'Más/Menos goles, Ambos Equipos Marcan (BTTS) y matriz Poisson.'
    },
    CARDS: {
      title: 'Análisis de Tarjetas y Disciplina',
      subtitle: 'Supervivencia de riesgos en competencia y regresión logística por faltas en vivo, árbitro y minuto.'
    },
    OTHER: {
      title: 'Otros Mercados',
      subtitle: 'Mercados complementarios.'
    }
  };

  return (
    <>
      <ConnectionTelemetryBanner
        diagnostics={diagnostics}
        isSyncing={isSyncing}
        onRefresh={onRefresh}
      />

      <div className="card">
        <div className="display" style={{ fontSize: 18, fontWeight: 700 }}>
          {meta[category].title}
        </div>
        <p style={{ margin: '4px 0 8px', fontSize: 12, color: 'var(--slate)' }}>
          {meta[category].subtitle}
        </p>
        <span className="pill" style={{ background: 'var(--deep-emerald)', color: 'var(--neon-green)' }}>
          Filtro activo: &gt; 65% Acierto (Mayor a Menor) • Mercados razonables (Cuota real ≥ 1.50)
        </span>
      </div>

      {category === 'CARDS' && cardForecasts.length > 0 && (
        <>
          <div className="display" style={{ fontSize: 16, fontWeight: 700 }}>
            Radar en Vivo: Próxima Tarjeta ({cardForecasts.length})
          </div>
          <div className="cards-grid-2">
            {cardForecasts.map((f) => (
              <NextCardPredictionCard
                key={`spec_${f.matchId}_${f.window}`}
                forecast={f}
                onLogForecast={() => onLogCardForecast(f)}
                onOpenMatch={() => onOpenMatch(f.matchId)}
              />
            ))}
          </div>
        </>
      )}

      {filtered.length === 0 && (category !== 'CARDS' || cardForecasts.length === 0) ? (
        <EmptyDataNotice
          title={`Sin mercados > 65% de acierto en ${category}`}
          subtitle="Solo se muestran mercados razonables con más de 65% de probabilidad de acierto estimada, ordenados de mayor a menor."
        />
      ) : (
        <div className="cards-grid-2">
          {filtered.map((m) => (
            <MarketAnalysisCard
              key={`${m.matchId}_${m.marketName}_${m.selection}`}
              market={m}
              onLogMarket={() => onLogMarket(m)}
              onOpenMatch={() => onOpenMatch(m.matchId)}
            />
          ))}
        </div>
      )}
    </>
  );
};

const ProviderKeysModal: React.FC<{
  onClose: () => void;
  onSaved: () => void;
}> = ({ onClose, onSaved }) => {
  const initial = loadProviderKeys();
  const [oddsKey, setOddsKey] = useState(initial.oddsApiKey);
  const [afKey, setAfKey] = useState(initial.apiFootballKey);

  return (
    <div
      className="drawer-backdrop"
      style={{ display: 'flex', alignItems: 'center', justifyContent: 'center', padding: 16 }}
      onClick={onClose}
    >
      <div
        className="card"
        style={{ width: 'min(480px, 100%)', background: 'var(--elevated)' }}
        onClick={(e) => e.stopPropagation()}
      >
        <div className="display" style={{ fontSize: 17, fontWeight: 700 }}>
          Proveedores de Cuotas y Datos (Opcional)
        </div>
        <p style={{ fontSize: 12, color: 'var(--slate)', margin: '6px 0 12px' }}>
          ESPN Live Feed funciona sin clave. Si deseas cuotas reales de casas o estadísticas Pro, ingresa tus claves (se guardan localmente en este navegador o mediante variables VITE_* en Vercel).
        </p>

        <label className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
          THE ODDS API v4 KEY (VITE_ODDS_API_KEY)
        </label>
        <input
          type="password"
          className="input"
          value={oddsKey}
          onChange={(e) => setOddsKey(e.target.value)}
          placeholder="Opcional: clave para Value Bets reales"
          style={{ width: '100%', marginTop: 4, marginBottom: 12 }}
        />

        <label className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
          API-FOOTBALL v3 KEY (VITE_API_FOOTBALL_KEY)
        </label>
        <input
          type="password"
          className="input"
          value={afKey}
          onChange={(e) => setAfKey(e.target.value)}
          placeholder="Opcional: clave API-Football"
          style={{ width: '100%', marginTop: 4, marginBottom: 16 }}
        />

        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8 }}>
          <button type="button" className="btn" onClick={onClose}>
            Cancelar
          </button>
          <button
            type="button"
            className="btn btn-primary"
            onClick={() => {
              saveProviderKeys({ oddsApiKey: oddsKey.trim(), apiFootballKey: afKey.trim() });
              onSaved();
            }}
          >
            Guardar y sincronizar
          </button>
        </div>
      </div>
    </div>
  );
};
