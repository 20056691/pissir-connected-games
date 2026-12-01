package it.uniupo.pissir.connectedgames.tournament.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.ConflictResponse;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.NotFoundResponse;
import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.tournament.dao.RegistrationDAO;
import it.uniupo.pissir.connectedgames.tournament.dao.TournamentDAO;
import it.uniupo.pissir.connectedgames.tournament.dto.ranking.RankingEntry;
import it.uniupo.pissir.connectedgames.tournament.dto.ranking.RankingResponse;
import it.uniupo.pissir.connectedgames.tournament.model.IncontroProgrammato;
import it.uniupo.pissir.connectedgames.tournament.model.IscrizioneTorneo;
import it.uniupo.pissir.connectedgames.tournament.model.MatchScheduleState;
import it.uniupo.pissir.connectedgames.tournament.model.RegistrationState;
import it.uniupo.pissir.connectedgames.tournament.model.RegistrationType;
import it.uniupo.pissir.connectedgames.tournament.model.Torneo;
import it.uniupo.pissir.connectedgames.tournament.model.TournamentMode;
import it.uniupo.pissir.connectedgames.tournament.model.TournamentState;
import it.uniupo.pissir.connectedgames.tournament.service.GameServiceClient.GameTypeInfo;
import it.uniupo.pissir.connectedgames.tournament.service.GameServiceClient.LocaleInfo;
import it.uniupo.pissir.connectedgames.tournament.service.MatchServiceClient.MatchInfo;
import it.uniupo.pissir.connectedgames.tournament.service.MatchServiceClient.ParticipantResult;
import it.uniupo.pissir.connectedgames.tournament.service.UserServiceClient.TeamInfo;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Tornei, iscrizioni, calendario e classifica (UC-26 → UC-31). Formato supportato: girone
 * all'italiana ({@code ROUND_ROBIN}), con incontri fra due contendenti.
 *
 * <p>Lo stato degli incontri si ricava dalle partite del Match Service a ogni aggiornamento della
 * classifica: un incontro è DISPUTATO se c'è una partita terminata con i suoi contendenti, è
 * FORFAIT se un contendente si è ritirato (vince l'altro a tavolino), è ANNULLATO se alla chiusura
 * non è stato giocato (escluso dalla classifica). La classifica è memorizzata nel torneo e
 * congelata alla chiusura; i contendenti in parità dopo tutti i criteri restano a pari merito.
 */
public class TournamentService {

    private static final String ROUND_ROBIN = "ROUND_ROBIN";
    private static final Set<String> OUTCOMES = Set.of("VITTORIA", "PAREGGIO", "SCONFITTA");
    private static final Set<String> TIEBREAKS = Set.of("SCONTRO_DIRETTO", "DIFFERENZA_RETI", "PUNTI_FATTI");
    private static final int MIN_PARTICIPANTS = 2;
    private static final int CONTENDERS_PER_MATCH = 2;
    private static final String UNIQUE_VIOLATION = "23505";

    private final DBManager db;
    private final TournamentDAO tournamentDAO;
    private final RegistrationDAO registrationDAO;
    private final GameServiceClient gameServiceClient;
    private final MatchServiceClient matchServiceClient;
    private final UserServiceClient userServiceClient;
    private final ObjectMapper mapper = new ObjectMapper();

    public TournamentService(DBManager db, TournamentDAO tournamentDAO, RegistrationDAO registrationDAO,
                             GameServiceClient gameServiceClient, MatchServiceClient matchServiceClient,
                             UserServiceClient userServiceClient) {
        this.db = db;
        this.tournamentDAO = tournamentDAO;
        this.registrationDAO = registrationDAO;
        this.gameServiceClient = gameServiceClient;
        this.matchServiceClient = matchServiceClient;
        this.userServiceClient = userServiceClient;
    }

    /**
     * Crea il torneo (UC-26): verifica dati e finestre temporali, tipologia pubblicata e locali con
     * giochi idonei, congela la versione del regolamento e apre le iscrizioni se la finestra è iniziata.
     */
    public Torneo createTournament(Torneo tournament) throws SQLException {
        tournament.setNome(required(tournament.getNome(), "nome", 100));
        if (tournament.getGameTypeId() == null || tournament.getModalita() == null) {
            throw new BadRequestResponse("gameTypeId e mode sono obbligatori.");
        }
        String format = required(tournament.getFormat(), "format", 30).toUpperCase(Locale.ROOT);
        if (!ROUND_ROBIN.equals(format)) {
            throw new BadRequestResponse("Formato non supportato: ammesso solo ROUND_ROBIN (girone all'italiana).");
        }
        tournament.setFormat(format);
        if (tournament.getLocaleIds() == null || tournament.getLocaleIds().isEmpty()
                || tournament.getLocaleIds().contains(null)) {
            throw new BadRequestResponse("Indicare almeno un locale partecipante.");
        }
        tournament.setLocaleIds(new ArrayList<>(new LinkedHashSet<>(tournament.getLocaleIds())));
        validateWindows(tournament);
        parseScoring(tournament.getScoringCriteria());
        parseTiebreaks(tournament.getTiebreakCriteria());
        if (tournament.getMaxPartecipanti() != null && tournament.getMaxPartecipanti() < MIN_PARTICIPANTS) {
            throw new BadRequestResponse("maxPartecipanti deve essere almeno " + MIN_PARTICIPANTS + ".");
        }

        GameTypeInfo gameType = gameServiceClient.getGameType(tournament.getGameTypeId())
                .orElseThrow(() -> new NotFoundResponse("Tipologia di gioco " + tournament.getGameTypeId() + " inesistente."));
        if (!gameType.pubblicata()) {
            throw new ConflictResponse("Tipologia di gioco non pubblicata.");
        }
        if (gameType.numeroContendenti() != CONTENDERS_PER_MATCH) {
            throw new ConflictResponse("Il girone all'italiana richiede una tipologia a 2 contendenti.");
        }
        if (tournament.getRegolamentoVersione() == null) {
            tournament.setRegolamentoVersione(gameType.versioneRegolamento());
        } else if (!gameServiceClient.regulationExists(tournament.getGameTypeId(), tournament.getRegolamentoVersione())) {
            throw new BadRequestResponse("Versione " + tournament.getRegolamentoVersione() + " del regolamento inesistente.");
        }
        for (Long localeId : tournament.getLocaleIds()) {
            LocaleInfo locale = gameServiceClient.getLocale(localeId)
                    .orElseThrow(() -> new NotFoundResponse("Locale " + localeId + " inesistente."));
            if (!"ATTIVO".equals(locale.stato())) {
                throw new ConflictResponse("Il locale " + localeId + " non è attivo.");
            }
            if (gameServiceClient.getGames(localeId, tournament.getGameTypeId()).isEmpty()) {
                throw new ConflictResponse("Il locale " + localeId + " non ha giochi idonei per la tipologia del torneo.");
            }
        }

        tournament.setStato(Instant.now().isBefore(tournament.getRegistrationStart())
                ? TournamentState.CREATO : TournamentState.APERTO);
        tournament.setClassifica(null);
        tournament.setClassificaAggiornataIl(null);
        db.beginTransaction();
        try {
            tournamentDAO.save(tournament);
            db.commit();
            return tournament;
        } catch (SQLException | RuntimeException e) {
            db.rollback();
            throw e;
        }
    }

    public Torneo getTournament(long id) throws SQLException {
        Torneo tournament = tournamentDAO.findById(id)
                .orElseThrow(() -> new NotFoundResponse("Torneo " + id + " non trovato."));
        refreshState(tournament);
        return tournament;
    }

    public List<Torneo> getTournaments() throws SQLException {
        List<Torneo> tournaments = tournamentDAO.findAll();
        for (Torneo tournament : tournaments) {
            refreshState(tournament);
        }
        return tournaments;
    }

    /**
     * Iscrive un contendente (UC-27). La squadra incompleta resta IN_ATTESA_COMPLETAMENTO: quando è
     * completa, una nuova richiesta del capitano conferma l'iscrizione. A posti esauriti l'iscrizione
     * va in LISTA_ATTESA.
     */
    public IscrizioneTorneo registerParticipant(long tournamentId, IscrizioneTorneo registration) throws SQLException {
        Torneo tournament = getTournament(tournamentId);
        Instant now = Instant.now();
        if (tournament.getStato() != TournamentState.APERTO || now.isBefore(tournament.getRegistrationStart())
                || now.isAfter(tournament.getRegistrationEnd())) {
            throw new ConflictResponse("Iscrizioni non aperte.");
        }
        RegistrationType expected = tournament.getModalita() == TournamentMode.SQUADRE
                ? RegistrationType.SQUADRA : RegistrationType.INDIVIDUALE;
        if (registration.getTipo() != expected) {
            throw new ForbiddenResponse("Requisiti di ammissione non soddisfatti: il torneo ammette solo iscrizioni "
                    + expected + ".");
        }
        IscrizioneTorneo existing =
                registrationDAO.findByTournamentAndParticipant(tournamentId, registration.getParticipantId()).orElse(null);
        if (existing != null && existing.getStato() != RegistrationState.RITIRATA
                && existing.getStato() != RegistrationState.IN_ATTESA_COMPLETAMENTO) {
            throw new ConflictResponse("Iscrizione già presente.");
        }
        if (registration.getStato() != RegistrationState.IN_ATTESA_COMPLETAMENTO) {
            boolean full = tournament.getMaxPartecipanti() != null
                    && countActive(tournamentId) >= tournament.getMaxPartecipanti();
            registration.setStato(full ? RegistrationState.LISTA_ATTESA : RegistrationState.ATTIVA);
        }
        registration.setTournamentId(tournamentId);
        boolean completion = existing != null && existing.getStato() == RegistrationState.IN_ATTESA_COMPLETAMENTO;
        registration.setDataIscrizione(completion ? existing.getDataIscrizione() : now);
        db.beginTransaction();
        try {
            if (existing != null) {
                registration.setIdIscrizione(existing.getIdIscrizione());
                registrationDAO.update(registration);
            } else {
                registrationDAO.save(registration);
            }
            db.commit();
            return registration;
        } catch (SQLException e) {
            db.rollback();
            if (UNIQUE_VIOLATION.equals(e.getSQLState())) {
                throw new ConflictResponse("Iscrizione già presente.");
            }
            throw e;
        } catch (RuntimeException e) {
            db.rollback();
            throw e;
        }
    }

    /**
     * Ritira l'iscrizione, consentito al titolare: il giocatore iscritto o il capitano della squadra.
     * Prima del calendario il posto passa al primo in lista d'attesa; dopo, gli incontri ancora da
     * giocare sono vinti a tavolino dagli avversari (UC-27, UC-28). I parametri
     * {@code richiedenteId} e {@code userToken} sono aggiunti rispetto al diagramma.
     */
    public IscrizioneTorneo withdrawRegistration(long tournamentId, long registrationId, long richiedenteId,
                                                 String userToken) throws SQLException {
        Torneo tournament = getTournament(tournamentId);
        IscrizioneTorneo registration = registrationDAO.findById(registrationId)
                .filter(r -> r.getTournamentId() == tournamentId)
                .orElseThrow(() -> new NotFoundResponse("Iscrizione " + registrationId + " non trovata."));
        boolean owner;
        if (registration.getTipo() == RegistrationType.INDIVIDUALE) {
            owner = registration.getParticipantId() == richiedenteId;
        } else {
            List<Long> members = userServiceClient.getTeam(registration.getParticipantId(), userToken)
                    .map(TeamInfo::playerIds).orElse(List.of());
            owner = !members.isEmpty() && members.get(0) == richiedenteId;
        }
        if (!owner) {
            throw new ForbiddenResponse("Solo il titolare dell'iscrizione può ritirarla.");
        }
        if (tournament.getStato() == TournamentState.CONCLUSO || tournament.getStato() == TournamentState.ANNULLATO) {
            throw new ConflictResponse("Il torneo è concluso.");
        }
        if (registration.getStato() == RegistrationState.RITIRATA) {
            throw new ConflictResponse("Iscrizione già ritirata.");
        }
        boolean wasActive = registration.getStato() == RegistrationState.ATTIVA;
        registration.setStato(RegistrationState.RITIRATA);
        db.beginTransaction();
        try {
            registrationDAO.update(registration);
            if (tournament.getStato() == TournamentState.IN_CORSO) {
                List<IncontroProgrammato> schedule = tournamentDAO.findScheduledMatchesByTournamentId(tournamentId);
                for (IncontroProgrammato match : schedule) {
                    if (match.getStato() == MatchScheduleState.PROGRAMMATO
                            && match.getContenderIds().contains(registration.getParticipantId())) {
                        match.setStato(MatchScheduleState.FORFAIT);
                    }
                }
                tournamentDAO.saveScheduledMatches(schedule);
            } else if (wasActive) {
                for (IscrizioneTorneo waiting : registrationDAO.findByTournamentId(tournamentId)) {
                    if (waiting.getStato() == RegistrationState.LISTA_ATTESA) {
                        waiting.setStato(RegistrationState.ATTIVA);
                        registrationDAO.update(waiting);
                        break;
                    }
                }
            }
            db.commit();
            return registration;
        } catch (SQLException | RuntimeException e) {
            db.rollback();
            throw e;
        }
    }

    /**
     * Genera il calendario del girone all'italiana (UC-28): ogni contendente incontra tutti gli altri
     * una volta; con iscritti dispari a ogni giornata uno riposa. Le giornate sono distribuite in modo
     * uniforme nella finestra di svolgimento e gli incontri a rotazione fra i locali. Si può
     * rigenerare finché non è stato disputato un incontro.
     */
    public List<IncontroProgrammato> generateSchedule(long id) throws SQLException {
        Torneo tournament = getTournament(id);
        if (tournament.getStato() == TournamentState.CONCLUSO || tournament.getStato() == TournamentState.ANNULLATO) {
            throw new ConflictResponse("Il torneo è concluso o annullato.");
        }
        if (tournament.getStato() == TournamentState.CREATO || !Instant.now().isAfter(tournament.getRegistrationEnd())) {
            throw new ConflictResponse("Iscrizioni non ancora chiuse.");
        }
        if (tournament.getStato() == TournamentState.IN_CORSO) {
            for (IncontroProgrammato match : tournamentDAO.findScheduledMatchesByTournamentId(id)) {
                boolean played = match.getStato() == MatchScheduleState.DISPUTATO
                        || match.getStato() == MatchScheduleState.IN_CORSO
                        || matchServiceClient.getMatchesByIncontro(match.getIdIncontro()).stream()
                                .anyMatch(m -> !"ANNULLATA".equals(m.stato()));
                if (played) {
                    throw new ConflictResponse("Calendario non rigenerabile: è già stato giocato un incontro.");
                }
            }
        }
        List<IscrizioneTorneo> participants = registrationDAO.findByTournamentId(id).stream()
                .filter(r -> r.getStato() == RegistrationState.ATTIVA)
                .collect(Collectors.toCollection(ArrayList::new));
        if (participants.size() < MIN_PARTICIPANTS) {
            tournament.setStato(TournamentState.ANNULLATO);
            tournamentDAO.update(tournament);
            throw new ConflictResponse("Iscritti sotto il minimo (" + MIN_PARTICIPANTS + "): torneo annullato.");
        }

        List<IncontroProgrammato> schedule = roundRobin(tournament, participants);
        tournament.setStato(TournamentState.IN_CORSO);
        setRanking(tournament, computeRanking(tournament, schedule, participants, new HashMap<>()));
        db.beginTransaction();
        try {
            tournamentDAO.saveScheduledMatches(schedule);
            tournamentDAO.update(tournament);
            db.commit();
            return schedule;
        } catch (SQLException | RuntimeException e) {
            db.rollback();
            throw e;
        }
    }

    /** Classifica corrente, oppure quella finale se il torneo è concluso. */
    public RankingResponse getRanking(long id) throws SQLException {
        return rankingResponse(getTournament(id));
    }

    /**
     * Ricalcola la classifica dai risultati validi (UC-30): punti secondo i criteri del torneo, ordine
     * con i criteri di spareggio, incontri a tavolino conteggiati, partite annullate escluse.
     */
    public RankingResponse updateRanking(long id) throws SQLException {
        Torneo tournament = getTournament(id);
        if (tournament.getStato() == TournamentState.CONCLUSO) {
            throw new ConflictResponse("Torneo già chiuso: la classifica non viene modificata.");
        }
        if (tournament.getStato() != TournamentState.IN_CORSO) {
            throw new ConflictResponse("Il torneo non è in corso: calendario non ancora generato o torneo annullato.");
        }
        recalculate(tournament, false);
        return rankingResponse(tournament);
    }

    /**
     * Chiude il torneo (UC-31): gli incontri non giocati alla scadenza sono esclusi, la classifica
     * finale è ricalcolata e congelata.
     */
    public Torneo closeTournament(long id) throws SQLException {
        Torneo tournament = getTournament(id);
        if (tournament.getStato() != TournamentState.IN_CORSO) {
            throw new ConflictResponse("Il torneo non è in corso.");
        }
        recalculate(tournament, true);
        return tournament;
    }

    /** Singolo incontro del calendario (non presente nel diagramma: serve al Match Service, UC-29). */
    public IncontroProgrammato getScheduledMatch(long id) throws SQLException {
        return tournamentDAO.findScheduledMatchById(id)
                .orElseThrow(() -> new NotFoundResponse("Incontro " + id + " non trovato."));
    }

    // --- Calendario e classifica -----------------------------------------------------------------

    private List<IncontroProgrammato> roundRobin(Torneo tournament, List<IscrizioneTorneo> participants) {
        List<Long> seats = new ArrayList<>(participants.stream().map(IscrizioneTorneo::getParticipantId).toList());
        if (seats.size() % 2 == 1) {
            seats.add(null);
        }
        int size = seats.size();
        int rounds = size - 1;
        Duration slot = Duration.between(tournament.getDataInizio(), tournament.getDataFine()).dividedBy(rounds);
        List<Long> localeIds = tournament.getLocaleIds();
        List<IncontroProgrammato> schedule = new ArrayList<>();
        for (int round = 0; round < rounds; round++) {
            Instant when = tournament.getDataInizio().plus(slot.multipliedBy(round));
            for (int i = 0; i < size / 2; i++) {
                Long home = seats.get(i);
                Long away = seats.get(size - 1 - i);
                if (home == null || away == null) {
                    continue;
                }
                IncontroProgrammato match = new IncontroProgrammato();
                match.setTournamentId(tournament.getIdTorneo());
                match.setContenderIds(new ArrayList<>(List.of(home, away)));
                match.setLocaleId(localeIds.get(schedule.size() % localeIds.size()));
                match.setDataOra(when);
                match.setStato(MatchScheduleState.PROGRAMMATO);
                schedule.add(match);
            }
            // Metodo del cerchio: il primo resta fermo, gli altri ruotano di una posizione.
            seats.add(1, seats.remove(size - 1));
        }
        return schedule;
    }

    /** Aggiorna gli incontri dalle partite, ricalcola e salva la classifica; con {@code close} chiude il torneo. */
    private void recalculate(Torneo tournament, boolean close) throws SQLException {
        long id = tournament.getIdTorneo();
        List<IncontroProgrammato> schedule = tournamentDAO.findScheduledMatchesByTournamentId(id);
        List<IscrizioneTorneo> registrations = registrationDAO.findByTournamentId(id);
        Set<Long> withdrawn = registrations.stream()
                .filter(r -> r.getStato() == RegistrationState.RITIRATA)
                .map(IscrizioneTorneo::getParticipantId)
                .collect(Collectors.toSet());
        Map<Long, MatchInfo> results = refreshMatches(schedule, withdrawn);
        if (close) {
            boolean pending = schedule.stream().anyMatch(m -> m.getStato() == MatchScheduleState.PROGRAMMATO
                    || m.getStato() == MatchScheduleState.IN_CORSO);
            if (pending && !Instant.now().isAfter(tournament.getDataFine())) {
                throw new ConflictResponse("Incontri non completati prima della scadenza della finestra di svolgimento.");
            }
            for (IncontroProgrammato match : schedule) {
                if (match.getStato() == MatchScheduleState.PROGRAMMATO || match.getStato() == MatchScheduleState.IN_CORSO) {
                    match.setStato(MatchScheduleState.ANNULLATO);
                }
            }
            tournament.setStato(TournamentState.CONCLUSO);
        }
        setRanking(tournament, computeRanking(tournament, schedule, registrations, results));
        db.beginTransaction();
        try {
            tournamentDAO.saveScheduledMatches(schedule);
            tournamentDAO.update(tournament);
            db.commit();
        } catch (SQLException | RuntimeException e) {
            db.rollback();
            throw e;
        }
    }

    /**
     * Aggiorna lo stato degli incontri dalle partite del Match Service e restituisce, per ogni
     * incontro disputato, la partita terminata più recente con i suoi contendenti.
     */
    private Map<Long, MatchInfo> refreshMatches(List<IncontroProgrammato> schedule, Set<Long> withdrawn) {
        Map<Long, MatchInfo> results = new HashMap<>();
        for (IncontroProgrammato match : schedule) {
            if (match.getStato() == MatchScheduleState.ANNULLATO || match.getStato() == MatchScheduleState.FORFAIT) {
                continue;
            }
            Set<Long> contenders = new HashSet<>(match.getContenderIds());
            MatchInfo finished = null;
            boolean running = false;
            for (MatchInfo game : matchServiceClient.getMatchesByIncontro(match.getIdIncontro())) {
                Set<Long> players = game.partecipanti().stream()
                        .map(ParticipantResult::participantId)
                        .collect(Collectors.toCollection(HashSet::new));
                if (!players.equals(contenders)) {
                    continue;
                }
                if ("TERMINATA".equals(game.stato()) && finished == null) {
                    finished = game;
                } else if ("IN_CORSO".equals(game.stato()) || "SOSPESA".equals(game.stato())) {
                    running = true;
                }
            }
            if (finished != null) {
                match.setStato(MatchScheduleState.DISPUTATO);
                results.put(match.getIdIncontro(), finished);
            } else if (running) {
                match.setStato(MatchScheduleState.IN_CORSO);
            } else if (contenders.stream().anyMatch(withdrawn::contains)) {
                match.setStato(MatchScheduleState.FORFAIT);
            } else {
                match.setStato(MatchScheduleState.PROGRAMMATO);
            }
        }
        return results;
    }

    private List<RankingEntry> computeRanking(Torneo tournament, List<IncontroProgrammato> schedule,
                                              List<IscrizioneTorneo> registrations, Map<Long, MatchInfo> results) {
        Map<String, Double> scoring = parseScoring(tournament.getScoringCriteria());
        Set<Long> scheduled = schedule.stream().flatMap(m -> m.getContenderIds().stream()).collect(Collectors.toSet());
        Map<Long, String> names = new LinkedHashMap<>();
        Set<Long> withdrawn = new HashSet<>();
        for (IscrizioneTorneo registration : registrations) {
            if (scheduled.contains(registration.getParticipantId())) {
                names.put(registration.getParticipantId(), registration.getParticipantName());
                if (registration.getStato() == RegistrationState.RITIRATA) {
                    withdrawn.add(registration.getParticipantId());
                }
            }
        }
        Map<Long, Standing> standings = new LinkedHashMap<>();
        names.keySet().forEach(participantId -> standings.put(participantId, new Standing()));

        for (IncontroProgrammato match : schedule) {
            List<Long> contenders = match.getContenderIds();
            if (match.getStato() == MatchScheduleState.FORFAIT) {
                Long loser = contenders.stream().filter(withdrawn::contains).findFirst().orElse(null);
                Long winner = contenders.stream().filter(c -> !withdrawn.contains(c)).findFirst().orElse(null);
                if (loser != null && winner != null) {
                    award(standings, winner, loser, scoring.get("VITTORIA"));
                    award(standings, loser, winner, scoring.get("SCONFITTA"));
                }
            } else if (match.getStato() == MatchScheduleState.DISPUTATO && results.containsKey(match.getIdIncontro())) {
                List<ParticipantResult> participants = results.get(match.getIdIncontro()).partecipanti();
                for (ParticipantResult result : participants) {
                    ParticipantResult opponent = participants.stream()
                            .filter(p -> !p.participantId().equals(result.participantId()))
                            .findFirst().orElse(null);
                    if (opponent == null) {
                        continue;
                    }
                    double points = result.esito() == null ? 0 : scoring.getOrDefault(result.esito(), 0.0);
                    award(standings, result.participantId(), opponent.participantId(), points);
                    Standing standing = standings.get(result.participantId());
                    if (standing != null) {
                        standing.scored += result.punteggio() == null ? 0 : result.punteggio();
                        standing.conceded += opponent.punteggio() == null ? 0 : opponent.punteggio();
                    }
                }
            }
        }

        List<String> tiebreaks = parseTiebreaks(tournament.getTiebreakCriteria());
        List<List<Long>> groups = new ArrayList<>();
        for (List<Long> group : splitBy(new ArrayList<>(standings.keySet()), p -> standings.get(p).points)) {
            groups.addAll(breakTies(group, tiebreaks, 0, standings));
        }
        List<RankingEntry> entries = new ArrayList<>();
        int position = 1;
        for (List<Long> group : groups) {
            for (Long participantId : group) {
                entries.add(new RankingEntry(position, participantId, names.get(participantId),
                        standings.get(participantId).points));
            }
            position += group.size();
        }
        return entries;
    }

    private static void award(Map<Long, Standing> standings, Long participantId, Long opponentId, double points) {
        Standing standing = standings.get(participantId);
        if (standing != null) {
            standing.points += points;
            standing.headToHead.merge(opponentId, points, Double::sum);
        }
    }

    /** Applica in ordine i criteri di spareggio ai gruppi in parità; chi resta in parità è a pari merito. */
    private static List<List<Long>> breakTies(List<Long> group, List<String> tiebreaks, int index,
                                              Map<Long, Standing> standings) {
        if (group.size() == 1 || index == tiebreaks.size()) {
            return List.of(group);
        }
        String criterion = tiebreaks.get(index);
        List<List<Long>> result = new ArrayList<>();
        for (List<Long> subgroup : splitBy(group, p -> tiebreakValue(criterion, p, group, standings))) {
            result.addAll(breakTies(subgroup, tiebreaks, index + 1, standings));
        }
        return result;
    }

    private static double tiebreakValue(String criterion, Long participantId, List<Long> group,
                                        Map<Long, Standing> standings) {
        Standing standing = standings.get(participantId);
        return switch (criterion) {
            case "SCONTRO_DIRETTO" -> group.stream()
                    .filter(other -> !other.equals(participantId))
                    .mapToDouble(other -> standing.headToHead.getOrDefault(other, 0.0))
                    .sum();
            case "DIFFERENZA_RETI" -> standing.scored - standing.conceded;
            default -> standing.scored;
        };
    }

    /** Ordina per valore decrescente e raggruppa i contendenti con lo stesso valore. */
    private static List<List<Long>> splitBy(List<Long> participants, java.util.function.ToDoubleFunction<Long> value) {
        List<Long> sorted = new ArrayList<>(participants);
        sorted.sort(Comparator.comparingDouble(value).reversed());
        List<List<Long>> groups = new ArrayList<>();
        for (Long participantId : sorted) {
            List<Long> last = groups.isEmpty() ? null : groups.get(groups.size() - 1);
            if (last != null && value.applyAsDouble(last.get(0)) == value.applyAsDouble(participantId)) {
                last.add(participantId);
            } else {
                groups.add(new ArrayList<>(List.of(participantId)));
            }
        }
        return groups;
    }

    // --- Supporto --------------------------------------------------------------------------------

    /** Se è iniziata la finestra di iscrizione, un torneo CREATO diventa APERTO. */
    private void refreshState(Torneo tournament) throws SQLException {
        if (tournament.getStato() == TournamentState.CREATO && !Instant.now().isBefore(tournament.getRegistrationStart())) {
            tournament.setStato(TournamentState.APERTO);
            tournamentDAO.update(tournament);
        }
    }

    private long countActive(long tournamentId) throws SQLException {
        return registrationDAO.findByTournamentId(tournamentId).stream()
                .filter(r -> r.getStato() == RegistrationState.ATTIVA)
                .count();
    }

    private void setRanking(Torneo tournament, List<RankingEntry> entries) {
        try {
            tournament.setClassifica(mapper.writeValueAsString(entries));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Serializzazione della classifica non riuscita", e);
        }
        tournament.setClassificaAggiornataIl(Instant.now());
    }

    private RankingResponse rankingResponse(Torneo tournament) {
        if (tournament.getClassifica() == null) {
            return new RankingResponse(tournament.getIdTorneo(), null, List.of());
        }
        try {
            List<RankingEntry> entries = List.of(mapper.readValue(tournament.getClassifica(), RankingEntry[].class));
            return new RankingResponse(tournament.getIdTorneo(), tournament.getClassificaAggiornataIl(), entries);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Classifica memorizzata non valida", e);
        }
    }

    /** Finestre: iscrizioni prima dello svolgimento, ciascuna con inizio prima della fine, non già scadute. */
    private static void validateWindows(Torneo tournament) {
        if (tournament.getRegistrationStart() == null || tournament.getRegistrationEnd() == null
                || tournament.getDataInizio() == null || tournament.getDataFine() == null) {
            throw new BadRequestResponse("Le finestre di iscrizione e di svolgimento sono obbligatorie.");
        }
        boolean coherent = tournament.getRegistrationStart().isBefore(tournament.getRegistrationEnd())
                && !tournament.getRegistrationEnd().isAfter(tournament.getDataInizio())
                && tournament.getDataInizio().isBefore(tournament.getDataFine())
                && tournament.getRegistrationEnd().isAfter(Instant.now());
        if (!coherent) {
            throw new BadRequestResponse("Finestre temporali incoerenti: servono inizio iscrizioni < fine iscrizioni"
                    + " <= inizio torneo < fine torneo, con le iscrizioni non ancora chiuse.");
        }
    }

    /** {@code VITTORIA=3;PAREGGIO=1;SCONFITTA=0}: VITTORIA obbligatoria, gli esiti assenti valgono 0. */
    private static Map<String, Double> parseScoring(String criteria) {
        if (criteria == null || criteria.isBlank()) {
            throw new BadRequestResponse("scoringCriteria è obbligatorio.");
        }
        Map<String, Double> scoring = new HashMap<>(Map.of("VITTORIA", 0.0, "PAREGGIO", 0.0, "SCONFITTA", 0.0));
        boolean victory = false;
        for (String part : criteria.split(";")) {
            String[] keyValue = part.split("=");
            String key = keyValue[0].trim().toUpperCase(Locale.ROOT);
            if (keyValue.length != 2 || !OUTCOMES.contains(key)) {
                throw new BadRequestResponse("scoringCriteria non valido: atteso ad esempio VITTORIA=3;PAREGGIO=1;SCONFITTA=0.");
            }
            try {
                scoring.put(key, Double.parseDouble(keyValue[1].trim()));
            } catch (NumberFormatException e) {
                throw new BadRequestResponse("scoringCriteria non valido: punti non numerici per " + key + ".");
            }
            victory |= "VITTORIA".equals(key);
        }
        if (!victory) {
            throw new BadRequestResponse("scoringCriteria deve indicare i punti della VITTORIA.");
        }
        return scoring;
    }

    /** Criteri di spareggio in ordine, separati da ";" (es. SCONTRO_DIRETTO;DIFFERENZA_RETI). */
    private static List<String> parseTiebreaks(String criteria) {
        if (criteria == null || criteria.isBlank()) {
            return List.of();
        }
        Set<String> tiebreaks = new LinkedHashSet<>();
        for (String part : criteria.split(";")) {
            String criterion = part.trim().toUpperCase(Locale.ROOT);
            if (!TIEBREAKS.contains(criterion)) {
                throw new BadRequestResponse("Criterio di spareggio non supportato: " + criterion
                        + ". Ammessi: SCONTRO_DIRETTO, DIFFERENZA_RETI, PUNTI_FATTI.");
            }
            tiebreaks.add(criterion);
        }
        return new ArrayList<>(tiebreaks);
    }

    private static String required(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new BadRequestResponse("Il campo " + field + " è obbligatorio.");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BadRequestResponse("Il campo " + field + " supera i " + maxLength + " caratteri.");
        }
        return trimmed;
    }

    /** Punti e reti di un contendente; {@code headToHead}: punti ottenuti contro ciascun avversario. */
    private static final class Standing {
        private double points;
        private int scored;
        private int conceded;
        private final Map<Long, Double> headToHead = new HashMap<>();
    }
}
