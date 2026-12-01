package it.uniupo.pissir.connectedgames.statistics.service;

import io.javalin.http.BadGatewayResponse;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.NotFoundResponse;
import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.statistics.dao.StatisticsDAO;
import it.uniupo.pissir.connectedgames.statistics.dto.statistics.GlobalStatsResponse;
import it.uniupo.pissir.connectedgames.statistics.dto.statistics.LeaderboardEntry;
import it.uniupo.pissir.connectedgames.statistics.dto.statistics.LeaderboardResponse;
import it.uniupo.pissir.connectedgames.statistics.dto.statistics.LocalStatsResponse;
import it.uniupo.pissir.connectedgames.statistics.dto.statistics.PlayerStatsResponse;
import it.uniupo.pissir.connectedgames.statistics.model.StatisticType;
import it.uniupo.pissir.connectedgames.statistics.model.Statistica;
import it.uniupo.pissir.connectedgames.statistics.service.EdgeServiceClient.EdgeInfo;
import it.uniupo.pissir.connectedgames.statistics.service.GameServiceClient.GameInfo;
import it.uniupo.pissir.connectedgames.statistics.service.MatchServiceClient.MatchInfo;
import it.uniupo.pissir.connectedgames.statistics.service.MatchServiceClient.ParticipantResult;
import it.uniupo.pissir.connectedgames.statistics.service.UserServiceClient.UserInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Statistiche personali, del locale, globali e leaderboard (UC-33..UC-36). Si consultano gli
 * aggregati mensili salvati; {@code recalculate} (aggiunto rispetto al diagramma, concordato) li
 * ricostruisce dalle partite terminate del Match Service, all'avvio, periodicamente e su richiesta
 * dell'amministratore di piattaforma.
 */
public class StatisticsService {

    private static final Logger LOG = LoggerFactory.getLogger(StatisticsService.class);
    private static final Pattern YEAR = Pattern.compile("\\d{4}");
    private static final Pattern MONTH = Pattern.compile("\\d{4}-(0[1-9]|1[0-2])");
    private static final String ANONIMO = "Giocatore anonimo";

    /** Periodo di consultazione: mese, anno oppure, con estremi {@code null}, tutto lo storico. */
    private record Periodo(YearMonth inizio, YearMonth fine, String etichetta) {

        static Periodo mese(YearMonth mese) {
            return new Periodo(mese, mese, mese.toString());
        }

        static Periodo anno(int anno) {
            return new Periodo(YearMonth.of(anno, 1), YearMonth.of(anno, 12), String.valueOf(anno));
        }

        boolean contiene(String mese) {
            if (inizio == null) {
                return true;
            }
            YearMonth month = YearMonth.parse(mese);
            return !month.isBefore(inizio) && !month.isAfter(fine);
        }

        Periodo precedente() {
            return inizio.equals(fine) ? mese(inizio.minusMonths(1)) : anno(inizio.getYear() - 1);
        }
    }

    /** Dimensioni di un aggregato in costruzione. */
    private record Chiave(Long playerId, Long teamId, long localeId, Long gameId, long gameTypeId, String mese) {
    }

    /** Somme di un aggregato in costruzione. */
    private static final class Accumulo {
        int partite;
        int vittorie;
        double punteggio;
        int contendenti;
        long secondi;
    }

    private final DBManager db;
    private final StatisticsDAO statisticsDAO;
    private final StatisticsCalculator calculator;
    private final MatchServiceClient matchServiceClient;
    private final GameServiceClient gameServiceClient;
    private final UserServiceClient userServiceClient;
    private final EdgeServiceClient edgeServiceClient;
    private final ZoneId zone;
    private final StatisticType leaderboardIndex;
    private final int leaderboardMinMatches;
    private final int leaderboardSize;
    private final Duration edgeRetention;

    /**
     * @param leaderboardIndex      indice della leaderboard (PARTITE_GIOCATE, PERCENTUALE_VITTORIE o PUNTEGGIO_MEDIO)
     * @param leaderboardMinMatches partite minime per comparire in leaderboard
     * @param leaderboardSize       prime posizioni mostrate, oltre a quella dell'utente
     * @param edgeRetention         per quanto un edge offline conserva le partite da sincronizzare
     */
    public StatisticsService(DBManager db, StatisticsDAO statisticsDAO, StatisticsCalculator calculator,
                             MatchServiceClient matchServiceClient, GameServiceClient gameServiceClient,
                             UserServiceClient userServiceClient, EdgeServiceClient edgeServiceClient, ZoneId zone,
                             StatisticType leaderboardIndex, int leaderboardMinMatches, int leaderboardSize,
                             Duration edgeRetention) {
        this.db = db;
        this.statisticsDAO = statisticsDAO;
        this.calculator = calculator;
        this.matchServiceClient = matchServiceClient;
        this.gameServiceClient = gameServiceClient;
        this.userServiceClient = userServiceClient;
        this.edgeServiceClient = edgeServiceClient;
        this.zone = zone;
        this.leaderboardIndex = leaderboardIndex;
        this.leaderboardMinMatches = leaderboardMinMatches;
        this.leaderboardSize = leaderboardSize;
        this.edgeRetention = edgeRetention;
    }

    /**
     * Indicatori del giocatore per tipologia e periodo (UC-33); con {@code teamId}, quelli di una
     * sua squadra. Gli altri utenti li vedono solo se il giocatore li rende visibili.
     */
    public PlayerStatsResponse getPlayerStats(long playerId, Long gameTypeId, String period, Long teamId,
                                              long richiedenteId, String userToken) throws SQLException {
        Periodo periodo = periodo(period, null);
        if (playerId != richiedenteId) {
            UserInfo player = userServiceClient.getUser(playerId, userToken)
                    .orElseThrow(() -> new NotFoundResponse("Giocatore " + playerId + " inesistente."));
            if (!player.statisticheVisibili()) {
                throw new ForbiddenResponse("Il giocatore non rende visibili le proprie statistiche.");
            }
        }
        List<Statistica> rows;
        if (teamId == null) {
            rows = statisticsDAO.findByPlayerId(playerId);
        } else {
            userServiceClient.getTeam(teamId, userToken)
                    .filter(team -> team.playerIds().contains(playerId))
                    .orElseThrow(() -> new NotFoundResponse(
                            "Squadra " + teamId + " non trovata fra quelle del giocatore " + playerId + "."));
            rows = statisticsDAO.findByTeamId(teamId);
        }
        rows = filter(rows, gameTypeId, periodo, null);
        int totalMatches = (int) Math.round(sum(rows, StatisticType.PARTITE_GIOCATE));
        if (totalMatches == 0) {
            throw new NotFoundResponse("Nessuna partita valida nel periodo scelto.");
        }
        Double winRate = calculator.calculateWinRate(rows);
        int wins = (int) Math.round(winRate * totalMatches / 100);
        return new PlayerStatsResponse(playerId, gameTypeId, periodo.etichetta(), totalMatches, wins,
                round(winRate, 2), round(calculator.calculateAverage(rows, StatisticType.PUNTEGGIO_MEDIO), 2));
    }

    /**
     * Indicatori di utilizzo dei giochi del locale nel periodo (di default il mese corrente), con la
     * variazione rispetto al periodo precedente (UC-34). L'autorizzazione è verificata dal controller.
     */
    public LocalStatsResponse getLocalStats(long localeId, String period, List<Long> gameIds, String userToken)
            throws SQLException {
        Periodo periodo = periodo(period, YearMonth.now(zone));
        List<GameInfo> installed = gameServiceClient.getGames(localeId);
        List<Statistica> rows = statisticsDAO.findByLocaleId(localeId);

        Set<Long> selected = new TreeSet<>();
        if (gameIds == null || gameIds.isEmpty()) {
            installed.forEach(game -> selected.add(game.gameId()));
            rows.stream().filter(row -> periodo.contiene(row.getPeriodoRiferimento()))
                    .forEach(row -> selected.add(row.getGameId()));
        } else {
            Set<Long> known = new TreeSet<>();
            installed.forEach(game -> known.add(game.gameId()));
            rows.forEach(row -> known.add(row.getGameId()));
            for (Long gameId : gameIds) {
                if (!known.contains(gameId)) {
                    throw new NotFoundResponse("Gioco " + gameId + " non trovato nel locale " + localeId + ".");
                }
                selected.add(gameId);
            }
        }

        Instant calcolataIl = statisticsDAO.findLastCalculation().orElseGet(Instant::now);
        Map<String, Double> metrics = usageMetrics(rows, selected, periodo, calcolataIl);
        Map<String, Double> previous = usageMetrics(rows, selected, periodo.precedente(), calcolataIl);
        Map<String, Double> comparison = new LinkedHashMap<>();
        metrics.forEach((name, value) -> {
            Double before = previous.get(name);
            if (before != null && before != 0) {
                comparison.put(name, round((value - before) / before, 4));
            }
        });
        metrics.replaceAll((name, value) -> round(value, 4));
        String dataStatus = partial(installed, selected, periodo, userToken) ? "PARZIALI" : "COMPLETI";
        return new LocalStatsResponse(localeId, periodo.etichetta(), List.copyOf(selected), metrics, comparison,
                dataStatus);
    }

    /**
     * Indicatori aggregati della piattaforma per tipologia, periodo e area, con l'istante
     * dell'ultimo calcolo (UC-35). I locali privati contribuiscono solo ai totali.
     */
    public GlobalStatsResponse getGlobalStats(Long gameTypeId, String period, String area) throws SQLException {
        Periodo periodo = periodo(period, null);
        String areaFilter = area == null || area.isBlank() ? null : area.trim();
        List<Statistica> rows = filter(statisticsDAO.findGlobal(), gameTypeId, periodo, areaFilter);
        Map<String, Double> metrics = new LinkedHashMap<>();
        if (!rows.isEmpty()) {
            metrics.put(StatisticType.PARTITE_GIOCATE.name(), sum(rows, StatisticType.PARTITE_GIOCATE));
            Double average = calculator.calculateAverage(rows, StatisticType.PUNTEGGIO_MEDIO);
            if (average != null) {
                metrics.put(StatisticType.PUNTEGGIO_MEDIO.name(), round(average, 2));
            }
        }
        return new GlobalStatsResponse(gameTypeId, periodo.etichetta(), areaFilter, metrics,
                statisticsDAO.findLastCalculation().orElse(null));
    }

    /**
     * Prime posizioni dei giocatori secondo l'indice configurato, più quella dell'utente se è fuori
     * dalle prime (UC-36). Chi ha disattivato la visibilità compare in forma anonima.
     */
    public LeaderboardResponse getLeaderboard(Long gameTypeId, String period, String area, long richiedenteId,
                                              String userToken) throws SQLException {
        Periodo periodo = periodo(period, null);
        String areaFilter = area == null || area.isBlank() ? null : area.trim();
        List<Statistica> rows = filter(statisticsDAO.findByGameTypeId(gameTypeId), gameTypeId, periodo, areaFilter);
        List<LeaderboardEntry> ranking = calculator.calculateLeaderboard(rows, leaderboardIndex, leaderboardMinMatches);
        List<LeaderboardEntry> entries = new ArrayList<>();
        for (int i = 0; i < ranking.size(); i++) {
            LeaderboardEntry entry = ranking.get(i);
            boolean own = entry.playerId() == richiedenteId;
            if (i < leaderboardSize || own) {
                entries.add(named(entry, own, userToken));
            }
        }
        return new LeaderboardResponse(entries);
    }

    /**
     * Ricostruisce tutti gli aggregati mensili dalle partite terminate: per giocatore e per squadra
     * (gli ospiti non sono conteggiati) e per gioco del locale. Restituisce l'istante del calcolo.
     */
    public synchronized Instant recalculate() throws SQLException {
        Instant calcolataIl = Instant.now();
        Map<Long, Optional<GameInfo>> games = new HashMap<>();
        Map<Chiave, Accumulo> players = new HashMap<>();
        Map<Chiave, Accumulo> teams = new HashMap<>();
        Map<Chiave, Accumulo> gameUsage = new HashMap<>();
        int skipped = 0;
        for (MatchInfo match : matchServiceClient.getTerminatedMatches()) {
            Optional<GameInfo> found = games.computeIfAbsent(match.gameId(), gameServiceClient::getGame);
            if (found.isEmpty() || match.dataOra() == null) {
                skipped++;
                continue;
            }
            GameInfo game = found.get();
            String mese = YearMonth.from(match.dataOra().atZone(zone)).toString();
            Accumulo usage = gameUsage.computeIfAbsent(
                    new Chiave(null, null, game.localeId(), game.gameId(), game.gameTypeId(), mese), k -> new Accumulo());
            usage.partite++;
            usage.secondi += match.durata() == null ? 0 : match.durata();
            for (ParticipantResult participant : match.partecipanti()) {
                int punteggio = participant.punteggio() == null ? 0 : participant.punteggio();
                usage.punteggio += punteggio;
                usage.contendenti++;
                if (participant.participantId() == null) {
                    continue;
                }
                boolean vittoria = "VITTORIA".equals(participant.esito());
                if ("SQUADRE".equals(match.modalita())) {
                    add(teams, new Chiave(null, participant.participantId(), game.localeId(), null,
                            game.gameTypeId(), mese), vittoria, punteggio);
                }
                for (Long playerId : participant.playerIds()) {
                    add(players, new Chiave(playerId, null, game.localeId(), null, game.gameTypeId(), mese),
                            vittoria, punteggio);
                }
            }
        }

        List<Statistica> rows = new ArrayList<>();
        players.forEach((key, sums) -> addPerformance(rows, key, sums));
        teams.forEach((key, sums) -> addPerformance(rows, key, sums));
        gameUsage.forEach((key, sums) -> {
            rows.add(row(key, StatisticType.PARTITE_GIOCATE, sums.partite));
            Double average = calculator.calculateAverage(sums.punteggio, sums.contendenti);
            if (average != null) {
                rows.add(row(key, StatisticType.PUNTEGGIO_MEDIO, average));
            }
            YearMonth month = YearMonth.parse(key.mese());
            rows.add(row(key, StatisticType.UTILIZZO_GIOCO,
                    calculator.calculateAverage(sums.secondi, seconds(month, month, null))));
        });

        db.beginTransaction();
        try {
            statisticsDAO.saveAll(rows, calcolataIl);
            db.commit();
        } catch (SQLException | RuntimeException e) {
            db.rollback();
            throw e;
        }
        LOG.info("Statistiche ricalcolate: {} aggregati, {} partite su giochi sconosciuti", rows.size(), skipped);
        return calcolataIl;
    }

    private static void add(Map<Chiave, Accumulo> sums, Chiave key, boolean vittoria, int punteggio) {
        Accumulo sum = sums.computeIfAbsent(key, k -> new Accumulo());
        sum.partite++;
        sum.vittorie += vittoria ? 1 : 0;
        sum.punteggio += punteggio;
    }

    private void addPerformance(List<Statistica> rows, Chiave key, Accumulo sums) {
        rows.add(row(key, StatisticType.PARTITE_GIOCATE, sums.partite));
        rows.add(row(key, StatisticType.PERCENTUALE_VITTORIE, calculator.calculateWinRate(sums.vittorie, sums.partite)));
        rows.add(row(key, StatisticType.PUNTEGGIO_MEDIO, calculator.calculateAverage(sums.punteggio, sums.partite)));
    }

    private static Statistica row(Chiave key, StatisticType tipo, double valore) {
        Statistica statistica = new Statistica();
        statistica.setPlayerId(key.playerId());
        statistica.setTeamId(key.teamId());
        statistica.setLocaleId(key.localeId());
        statistica.setGameId(key.gameId());
        statistica.setGameTypeId(key.gameTypeId());
        statistica.setTipo(tipo);
        statistica.setValore(valore);
        statistica.setPeriodoRiferimento(key.mese());
        return statistica;
    }

    /**
     * PARTITE_GIOCATE e UTILIZZO_GIOCO dei giochi scelti nel periodo; vuoto se non ci sono dati.
     * L'utilizzo è la frazione del periodo, fino all'ultimo calcolo, in cui i giochi erano occupati.
     */
    private Map<String, Double> usageMetrics(List<Statistica> rows, Set<Long> gameIds, Periodo periodo,
                                             Instant calcolataIl) {
        List<Statistica> inPeriod = rows.stream()
                .filter(row -> gameIds.contains(row.getGameId()) && periodo.contiene(row.getPeriodoRiferimento()))
                .toList();
        Map<String, Double> metrics = new LinkedHashMap<>();
        if (inPeriod.isEmpty()) {
            return metrics;
        }
        metrics.put(StatisticType.PARTITE_GIOCATE.name(), sum(inPeriod, StatisticType.PARTITE_GIOCATE));
        double busySeconds = 0;
        for (Statistica row : inPeriod) {
            if (row.getTipo() == StatisticType.UTILIZZO_GIOCO) {
                YearMonth month = YearMonth.parse(row.getPeriodoRiferimento());
                busySeconds += row.getValore() * seconds(month, month, null);
            }
        }
        Double usage = calculator.calculateAverage(busySeconds,
                (double) gameIds.size() * seconds(periodo.inizio(), periodo.fine(), calcolataIl));
        if (usage != null) {
            metrics.put(StatisticType.UTILIZZO_GIOCO.name(), usage);
        }
        return metrics;
    }

    /**
     * Dati parziali (UC-34): un edge dei giochi scelti è offline e il periodo rientra nei giorni in
     * cui l'edge conserva le partite non ancora sincronizzate. Se l'Edge Service non risponde la
     * completezza non è verificabile e i dati sono indicati come parziali.
     */
    private boolean partial(List<GameInfo> installed, Set<Long> selected, Periodo periodo, String userToken) {
        Instant end = periodo.fine().plusMonths(1).atDay(1).atStartOfDay(zone).toInstant();
        if (end.isBefore(Instant.now().minus(edgeRetention))) {
            return false;
        }
        Set<Long> edgeIds = new TreeSet<>();
        installed.stream().filter(game -> selected.contains(game.gameId())).forEach(game -> edgeIds.add(game.edgeId()));
        try {
            for (Long edgeId : edgeIds) {
                Optional<EdgeInfo> edge = edgeServiceClient.getEdgeStatus(edgeId, userToken);
                if (edge.isPresent() && ("OFFLINE".equals(edge.get().stato()) || edge.get().modalitaOffline())) {
                    return true;
                }
            }
        } catch (BadGatewayResponse e) {
            LOG.warn("Stato degli edge non verificabile: {}", e.getMessage());
            return true;
        }
        return false;
    }

    private LeaderboardEntry named(LeaderboardEntry entry, boolean own, String userToken) {
        Optional<UserInfo> user = userServiceClient.getUser(entry.playerId(), userToken);
        Double score = round(entry.score(), 2);
        if (!own && !user.map(UserInfo::statisticheVisibili).orElse(false)) {
            return new LeaderboardEntry(entry.position(), null, ANONIMO, score);
        }
        return new LeaderboardEntry(entry.position(), entry.playerId(), user.map(UserInfo::username).orElse(ANONIMO),
                score);
    }

    /** Righe della tipologia (se indicata), del periodo e, se indicata, dei locali dell'area. */
    private List<Statistica> filter(List<Statistica> rows, Long gameTypeId, Periodo periodo, String area) {
        Map<Long, Boolean> inArea = new HashMap<>();
        List<Statistica> result = new ArrayList<>();
        for (Statistica row : rows) {
            if ((gameTypeId != null && !gameTypeId.equals(row.getGameTypeId()))
                    || !periodo.contiene(row.getPeriodoRiferimento())) {
                continue;
            }
            if (area != null && !inArea.computeIfAbsent(row.getLocaleId(), id -> gameServiceClient.getLocale(id)
                    .map(locale -> area.equalsIgnoreCase(locale.area())).orElse(false))) {
                continue;
            }
            result.add(row);
        }
        return result;
    }

    private static double sum(List<Statistica> rows, StatisticType tipo) {
        return rows.stream().filter(row -> row.getTipo() == tipo).mapToDouble(Statistica::getValore).sum();
    }

    /** Secondi da inizio di {@code from} a fine di {@code to}, senza superare {@code limit}. */
    private long seconds(YearMonth from, YearMonth to, Instant limit) {
        Instant start = from.atDay(1).atStartOfDay(zone).toInstant();
        Instant end = to.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant();
        if (limit != null && limit.isBefore(end)) {
            end = limit;
        }
        return Math.max(0, Duration.between(start, end).toSeconds());
    }

    /** {@code AAAA} (anno), {@code AAAA-MM} (mese) oppure assente: {@code predefinito}, o tutto lo storico. */
    private static Periodo periodo(String value, YearMonth predefinito) {
        if (value == null || value.isBlank()) {
            return predefinito == null ? new Periodo(null, null, null) : Periodo.mese(predefinito);
        }
        String trimmed = value.trim();
        if (YEAR.matcher(trimmed).matches()) {
            return Periodo.anno(Integer.parseInt(trimmed));
        }
        if (MONTH.matcher(trimmed).matches()) {
            return Periodo.mese(YearMonth.parse(trimmed));
        }
        throw new BadRequestResponse("Periodo non valido: usa AAAA (anno) oppure AAAA-MM (mese).");
    }

    private static Double round(Double value, int decimals) {
        return value == null ? null : BigDecimal.valueOf(value).setScale(decimals, RoundingMode.HALF_UP).doubleValue();
    }
}
