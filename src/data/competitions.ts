import { CompetitionInfo } from '../types/radar';

export const ALL_COMPETITIONS: CompetitionInfo[] = [
  // 5 Grandes Ligas Europeas
  {
    id: 'eng_1',
    name: 'Premier League',
    shortName: 'Premier',
    country: 'Inglaterra',
    tier: 'BIG_FIVE_LEAGUE',
    espnSlug: 'eng.1',
    apiFootballId: 39,
    oddsApiSportKey: 'soccer_epl'
  },
  {
    id: 'esp_1',
    name: 'LaLiga',
    shortName: 'LaLiga',
    country: 'España',
    tier: 'BIG_FIVE_LEAGUE',
    espnSlug: 'esp.1',
    apiFootballId: 140,
    oddsApiSportKey: 'soccer_spain_la_liga'
  },
  {
    id: 'ita_1',
    name: 'Serie A',
    shortName: 'Serie A',
    country: 'Italia',
    tier: 'BIG_FIVE_LEAGUE',
    espnSlug: 'ita.1',
    apiFootballId: 135,
    oddsApiSportKey: 'soccer_italy_serie_a'
  },
  {
    id: 'ger_1',
    name: 'Bundesliga',
    shortName: 'Bundesliga',
    country: 'Alemania',
    tier: 'BIG_FIVE_LEAGUE',
    espnSlug: 'ger.1',
    apiFootballId: 78,
    oddsApiSportKey: 'soccer_germany_bundesliga'
  },
  {
    id: 'fra_1',
    name: 'Ligue 1',
    shortName: 'Ligue 1',
    country: 'Francia',
    tier: 'BIG_FIVE_LEAGUE',
    espnSlug: 'fra.1',
    apiFootballId: 61,
    oddsApiSportKey: 'soccer_france_ligue_one'
  },

  // Copas Domésticas y Supercopas
  {
    id: 'eng_fa',
    name: 'FA Cup',
    shortName: 'FA Cup',
    country: 'Inglaterra',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'eng.fa',
    apiFootballId: 45,
    oddsApiSportKey: 'soccer_fa_cup',
    isKnockoutDefault: true
  },
  {
    id: 'eng_efl',
    name: 'EFL Cup / Carabao Cup',
    shortName: 'Carabao Cup',
    country: 'Inglaterra',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'eng.league_cup',
    apiFootballId: 48,
    oddsApiSportKey: 'soccer_england_efl_cup',
    isKnockoutDefault: true
  },
  {
    id: 'esp_cdr',
    name: 'Copa del Rey',
    shortName: 'Copa del Rey',
    country: 'España',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'esp.copa_del_rey',
    apiFootballId: 143,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },
  {
    id: 'esp_sc',
    name: 'Supercopa de España',
    shortName: 'Supercopa ESP',
    country: 'España',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'esp.super_cup',
    apiFootballId: 556,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },
  {
    id: 'ita_ci',
    name: 'Coppa Italia',
    shortName: 'Coppa Italia',
    country: 'Italia',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'ita.coppa_italia',
    apiFootballId: 137,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },
  {
    id: 'ger_dfb',
    name: 'DFB-Pokal',
    shortName: 'DFB-Pokal',
    country: 'Alemania',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'ger.dfb_pokal',
    apiFootballId: 81,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },
  {
    id: 'fra_cdf',
    name: 'Coupe de France',
    shortName: 'Coupe France',
    country: 'Francia',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'fra.coupe_de_france',
    apiFootballId: 66,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },

  // Competiciones Europeas UEFA
  {
    id: 'uefa_ucl',
    name: 'UEFA Champions League',
    shortName: 'Champions',
    country: 'Europa',
    tier: 'EUROPEAN_CLUB',
    espnSlug: 'uefa.champions',
    apiFootballId: 2,
    oddsApiSportKey: 'soccer_uefa_champs_league'
  },
  {
    id: 'uefa_uel',
    name: 'UEFA Europa League',
    shortName: 'Europa League',
    country: 'Europa',
    tier: 'EUROPEAN_CLUB',
    espnSlug: 'uefa.europa',
    apiFootballId: 3,
    oddsApiSportKey: 'soccer_uefa_europa_league'
  },
  {
    id: 'uefa_uecl',
    name: 'UEFA Conference League',
    shortName: 'Conference',
    country: 'Europa',
    tier: 'EUROPEAN_CLUB',
    espnSlug: 'uefa.europa.conf',
    apiFootballId: 848,
    oddsApiSportKey: 'soccer_uefa_europa_conference_league'
  },
  {
    id: 'uefa_sc',
    name: 'Supercopa de Europa',
    shortName: 'UEFA Super Cup',
    country: 'Europa',
    tier: 'EUROPEAN_CLUB',
    espnSlug: 'uefa.super_cup',
    apiFootballId: 531,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },

  // Fútbol Chileno
  {
    id: 'chi_1',
    name: 'Primera División de Chile',
    shortName: 'Primera CHI',
    country: 'Chile',
    tier: 'CHILEAN_FOOTBALL',
    espnSlug: 'chi.1',
    apiFootballId: 265,
    oddsApiSportKey: 'soccer_chile_campeonato'
  },
  {
    id: 'chi_2',
    name: 'Primera B de Chile',
    shortName: 'Primera B CHI',
    country: 'Chile',
    tier: 'CHILEAN_FOOTBALL',
    espnSlug: 'chi.2',
    apiFootballId: 266,
    oddsApiSportKey: null
  },
  {
    id: 'chi_copa',
    name: 'Copa Chile',
    shortName: 'Copa Chile',
    country: 'Chile',
    tier: 'CHILEAN_FOOTBALL',
    espnSlug: 'chi.copa_chi',
    apiFootballId: 267,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },
  {
    id: 'chi_sc',
    name: 'Supercopa de Chile',
    shortName: 'Supercopa CHI',
    country: 'Chile',
    tier: 'CHILEAN_FOOTBALL',
    espnSlug: 'chi.super_cup',
    apiFootballId: 528,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  }
];

export const COUNTRIES = [
  'Todos',
  'Inglaterra',
  'España',
  'Italia',
  'Alemania',
  'Francia',
  'Europa',
  'Chile'
];
