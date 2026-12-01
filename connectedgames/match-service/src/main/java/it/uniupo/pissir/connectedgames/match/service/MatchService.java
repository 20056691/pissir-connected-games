package it.uniupo.pissir.connectedgames.match.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.ConflictResponse;
import io.javalin.http.NotFoundResponse;
import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.match.dao.EventDAO;
import it.uniupo.pissir.connectedgames.match.dao.MatchDAO;
import it.uniupo.pissir.connectedgames.match.dto.match.CorrectScoreRequest;
import it.uniupo.pissir.connectedgames.match.model.EventoPartita;
import it.uniupo.pissir.connectedgames.match.model.MatchMode;
import it.uniupo.pissir.connectedgames.match.model.MatchState;
import it.uniupo.pissir.connectedgames.match.model.PartecipantePartita;
import it.uniupo.pissir.connectedgames.match.model.Partita;
import it.uniupo.pissir.connectedgames.match.service.GameServiceClient.GameInfo;
import it.uniupo.pissir.connectedgames.match.service.GameServiceClient.GameTypeInfo;
import it.uniupo.pissir.connectedgames.match.service.TournamentServiceClient.ScheduledMatchInfo;
import it.uniupo.pissir.connectedgames.match.service.TournamentServiceClient.TournamentInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Ciclo di vita delle partite e calcolo del punteggio (UC-19, UC-22, UC-24, UC-25, UC-32).
 *
 * <p>Sospensione, ripresa, correzione, termine e annullamento sono registrati come eventi della
 * partita con i tipi riservati di {@link #SYSTEM_EVENTS}: la cronologia è completa e il calcolo sa
 * quali eventi di gioco non contare. Il punteggio si ricalcola dagli eventi con il regolamento
 * congelato all'avvio:
 * <ul>
 *   <li>ogni contendente parte da {@code punteggioIniziale};</li>
 *   <li>un evento di gioco conta se è avvenuto dopo l'avvio, fuori dalle sospensioni e prima del
 *       termine; il suo {@code valore} indica la postazione (1, 2, ...) del contendente;</li>
 *   <li>ogni regola con lo stesso {@code evento} assegna {@code delta} a quel contendente
 *       ({@code destinatario} STESSO, predefinito) o a tutti gli altri (AVVERSARIO); le regole con
 *       {@code condizione} non sono ancora interpretate;</li>
 *   <li>una correzione sostituisce i punteggi; gli eventi successivi si sommano ai valori corretti;</li>
 *   <li>a fine partita vince il punteggio più alto; in parità decide la regola facoltativa
 *       {@code spareggio} (PRIMO_A_SEGNARE o ULTIMO_A_SEGNARE), altrimenti è pareggio.</li>
 * </ul>
 */
public class MatchService {

    static final String SOSPENSIONE = "SOSPENSIONE";
    static final String RIPRESA = "RIPRESA";
    static final String CORREZIONE = "CORREZIONE";
    static final String TERMINE = "TERMINE";
    static final String ANNULLAMENTO = "ANNULLAMENTO";
    /** Tipi di evento riservati agli eventi registrati dal server. */
    static final Set<String> SYSTEM_EVENTS = Set.of(SOSPENSIONE, RIPRESA, CORREZIONE, TERMINE, ANNULLAMENTO);
    static final String UNIQUE_VIOLATION = "23505";

    private static final Pattern RISULTATO = Pattern.compile("^\\d{1,6}(-\\d{1,6})*$");

    private static final Logger LOG = LoggerFactory.getLogger(MatchService.class);

    private final DBManager db;
    private final MatchDAO matchDAO;
    private final EventDAO eventDAO;
    private final GameServiceClient gameServiceClient;
    private final TournamentServiceClient tournamentServiceClient;
    private final EdgeServiceClient edgeServiceClient;
    /** Oltre questo termine una partita sospesa viene annullata (UC-25). */
    private final Duration suspensionMax;
    private final ObjectMapper mapper = new ObjectMapper();

    public MatchService(DBManager db, MatchDAO matchDAO, EventDAO eventDAO, GameServiceClient gameServiceClient,
                        TournamentServiceClient tournamentServiceClient, EdgeServiceClient edgeServiceClient,
                        Duration suspensionMax) {
        this.db = db;
        this.matchDAO = matchDAO;
        this.eventDAO = eventDAO;
        this.gameServiceClient = gameServiceClient;
        this.tournamentServiceClient = tournamentServiceClient;
        this.edgeServiceClient = edgeServiceClient;
        this.suspensionMax = suspensionMax;
    }

    /**
     * Avvia una partita (UC-19, UC-29): verifica gioco e contendenti, congela regolamento e
     * composizione delle squadre e porta la partita in {@code IN_CORSO}.
     */
    public Partita createMatch(Partita match) throws SQLException {
        if (match.getGameId() == null || match.getModalita() == null) {
            throw new BadRequestResponse("gameId e modalita sono obbligatori.");
        }
        if (match.getPartecipanti() == null || match.getPartecipanti().isEmpty()) {
            throw new BadRequestResponse("participantIds è obbligatorio.");
        }
        GameInfo game = gameServiceClient.getGame(match.getGameId())
                .orElseThrow(() -> new NotFoundResponse("Gioco " + match.getGameId() + " inesistente."));
        if (!"DISPONIBILE".equals(game.stato())) {
            throw new ConflictResponse("Gioco non disponibile: stato " + game.stato() + ".");
        }
        if (hasActiveMatch(game.gameId())) {
            throw new ConflictResponse("Gioco occupato da un'altra partita.");
        }
        GameTypeInfo gameType = gameServiceClient.getGameType(game.gameTypeId())
                .orElseThrow(() -> new ConflictResponse("Tipologia del gioco non disponibile."));
        if (gameType.regolamento() == null || gameType.versioneRegolamento() == null) {
            throw new ConflictResponse("Regolamento non pubblicato per la tipologia del gioco.");
        }
        if (match.getPartecipanti().size() != gameType.numeroContendenti()) {
            throw new BadRequestResponse("La tipologia ammette " + gameType.numeroContendenti()
                    + " contendenti, ne sono stati indicati " + match.getPartecipanti().size() + ".");
        }
        validateParticipants(match);
        if (match.getIncontroId() == null) {
            match.setRegolamento(gameType.regolamento());
            match.setRegolamentoVersione(gameType.versioneRegolamento());
        } else {
            applyTournamentRules(match, game);
        }
        match.setDataOra(Instant.now());
        match.setDurata(null);
        match.setStato(MatchState.IN_CORSO);
        computeScores(match, List.of(), false);
        db.beginTransaction();
        try {
            matchDAO.save(match);
            db.commit();
            edgeServiceClient.sendCommand(match.getGameId(), startCommand(match));
            return match;
        } catch (SQLException e) {
            db.rollback();
            // Avvio concorrente sullo stesso gioco: lo impedisce l'indice delle partite attive.
            if (UNIQUE_VIOLATION.equals(e.getSQLState())) {
                throw new ConflictResponse("Gioco occupato da un'altra partita.");
            }
            throw e;
        } catch (RuntimeException e) {
            db.rollback();
            throw e;
        }
    }

    public Partita getMatch(long id) throws SQLException {
        return matchDAO.findById(id)
                .orElseThrow(() -> new NotFoundResponse("Partita " + id + " non trovata."));
    }

    /**
     * Ricerca con i filtri di match-service.yaml: {@code playerId}, {@code gameId},
     * {@code incontroId}, {@code stato}, {@code modalita}, {@code dataInizio}, {@code dataFine}.
     */
    public List<Partita> getMatches(Map<String, String> filters) throws SQLException {
        Map<String, Object> parsed = new HashMap<>();
        for (Map.Entry<String, String> filter : filters.entrySet()) {
            String key = filter.getKey();
            String value = filter.getValue();
            if (value == null || value.isBlank()) {
                continue;
            }
            try {
                switch (key) {
                    case MatchDAO.PLAYER_ID, MatchDAO.GAME_ID, MatchDAO.INCONTRO_ID -> parsed.put(key, Long.valueOf(value));
                    case MatchDAO.STATO -> parsed.put(key, MatchState.valueOf(value));
                    case MatchDAO.MODALITA -> parsed.put(key, MatchMode.valueOf(value));
                    case MatchDAO.DATA_INIZIO, MatchDAO.DATA_FINE -> parsed.put(key, Instant.parse(value));
                    default -> throw new BadRequestResponse("Filtro sconosciuto: " + key + ".");
                }
            } catch (IllegalArgumentException | DateTimeParseException e) {
                throw new BadRequestResponse("Valore non valido per il filtro " + key + ".");
            }
        }
        return matchDAO.findByFilters(parsed);
    }

    /** Termina la partita e ne calcola punteggi ed esiti (UC-22). */
    public Partita endMatch(long id) throws SQLException {
        Partita match = getMatch(id);
        List<EventoPartita> events = new ArrayList<>(eventDAO.findByMatchId(id));
        if (expireSuspension(match, events)) {
            throw new ConflictResponse("Partita annullata: sospensione oltre il termine massimo.");
        }
        if (match.getStato() != MatchState.IN_CORSO && match.getStato() != MatchState.SOSPESA) {
            throw new ConflictResponse("La partita non è in corso né sospesa.");
        }
        Instant now = Instant.now();
        EventoPartita end = systemEvent(match, TERMINE, null, now);
        events.add(end);
        computeScores(match, events, true);
        match.setDurata((int) Duration.between(match.getDataOra(), now).toSeconds());
        match.setStato(MatchState.TERMINATA);
        saveChange(end, match);
        notifyRanking(match);
        edgeServiceClient.sendCommand(match.getGameId(), command("TERMINA_PARTITA", match));
        return match;
    }

    /**
     * Corregge il punteggio con un evento di correzione a nome dell'operatore, senza cancellare gli
     * eventi registrati (UC-24). Il parametro {@code operatoreId} è aggiunto rispetto al diagramma.
     */
    public Partita correctScore(long id, CorrectScoreRequest risultato, long operatoreId) throws SQLException {
        if (risultato == null || isBlank(risultato.risultato()) || isBlank(risultato.motivo())) {
            throw new BadRequestResponse("risultato e motivo sono obbligatori.");
        }
        Partita match = getMatch(id);
        List<EventoPartita> events = new ArrayList<>(eventDAO.findByMatchId(id));
        if (expireSuspension(match, events)) {
            throw new ConflictResponse("Partita annullata: sospensione oltre il termine massimo.");
        }
        if (match.getStato() == MatchState.ANNULLATA) {
            throw new ConflictResponse("La partita è annullata.");
        }
        requireTournamentOpen(match);
        parseRisultato(risultato.risultato().trim(), match.getPartecipanti().size());
        String valore = mapper.createObjectNode()
                .put("risultato", risultato.risultato().trim())
                .put("motivo", risultato.motivo().trim())
                .put("operatoreId", operatoreId)
                .toString();
        EventoPartita correction = systemEvent(match, CORREZIONE, valore, Instant.now());
        events.add(correction);
        computeScores(match, events, match.getStato() == MatchState.TERMINATA);
        saveChange(correction, match);
        notifyRanking(match);
        edgeServiceClient.sendCommand(match.getGameId(), correctionCommand(match, risultato));
        return match;
    }

    /** Annulla la partita: resta nello storico ma è esclusa da statistiche e classifiche. */
    public Partita cancelMatch(long id) throws SQLException {
        Partita match = getMatch(id);
        if (match.getStato() == MatchState.ANNULLATA) {
            throw new ConflictResponse("La partita è già annullata.");
        }
        requireTournamentOpen(match);
        match.setStato(MatchState.ANNULLATA);
        saveChange(systemEvent(match, ANNULLAMENTO, null, Instant.now()), match);
        notifyRanking(match);
        edgeServiceClient.sendCommand(match.getGameId(),
                command("ANNULLA_PARTITA", match).put("motivo", "Partita annullata dall'amministratore del locale."));
        return match;
    }

    /** Sospende la partita: gli eventi di gioco successivi sono registrati ma non conteggiati (UC-25). */
    public Partita suspendMatch(long id) throws SQLException {
        Partita match = getMatch(id);
        if (match.getStato() != MatchState.IN_CORSO) {
            throw new ConflictResponse("La partita non è in corso.");
        }
        match.setStato(MatchState.SOSPESA);
        saveChange(systemEvent(match, SOSPENSIONE, null, Instant.now()), match);
        edgeServiceClient.sendCommand(match.getGameId(),
                command("SOSPENDI_PARTITA", match).put("motivo", "Sospensione richiesta dall'amministratore del locale."));
        return match;
    }

    /** Riprende la partita dal punto di sospensione, se non è scaduto il termine massimo (UC-25). */
    public Partita resumeMatch(long id) throws SQLException {
        Partita match = getMatch(id);
        if (expireSuspension(match, new ArrayList<>(eventDAO.findByMatchId(id)))) {
            throw new ConflictResponse("Partita annullata: sospensione oltre il termine massimo.");
        }
        if (match.getStato() != MatchState.SOSPESA) {
            throw new ConflictResponse("La partita non è sospesa.");
        }
        match.setStato(MatchState.IN_CORSO);
        saveChange(systemEvent(match, RIPRESA, null, Instant.now()), match);
        edgeServiceClient.sendCommand(match.getGameId(), command("RIPRENDI_PARTITA", match));
        return match;
    }

    /**
     * Registra una partita giocata offline sull'edge, con i suoi eventi (UC-38, UC-39; non presente
     * nel diagramma, concordato). Il risultato si calcola dagli eventi con la versione di regolamento
     * indicata dall'edge. Una partita con lo stesso gioco e istante di inizio è già sincronizzata.
     * Per un torneo già chiuso la partita viene registrata ma la classifica non cambia.
     */
    public Partita importMatch(Partita match, List<EventoPartita> events) throws SQLException {
        if (match.getGameId() == null || match.getModalita() == null || match.getDataOra() == null
                || match.getStato() == null || match.getDurata() == null || match.getDurata() < 0) {
            throw new BadRequestResponse("gameId, modalita, dataOra, durata e stato sono obbligatori.");
        }
        if (match.getStato() != MatchState.TERMINATA && match.getStato() != MatchState.ANNULLATA) {
            throw new BadRequestResponse("Si sincronizzano solo partite terminate o annullate.");
        }
        if (match.getPartecipanti() == null || match.getPartecipanti().isEmpty()) {
            throw new BadRequestResponse("partecipanti è obbligatorio.");
        }
        if (!matchDAO.findByFilters(Map.of(MatchDAO.GAME_ID, match.getGameId(), MatchDAO.DATA_INIZIO, match.getDataOra(),
                MatchDAO.DATA_FINE, match.getDataOra())).isEmpty()) {
            throw new ConflictResponse("Partita già sincronizzata.");
        }
        GameInfo game = gameServiceClient.getGame(match.getGameId())
                .orElseThrow(() -> new NotFoundResponse("Gioco " + match.getGameId() + " inesistente."));
        GameTypeInfo gameType = gameServiceClient.getGameType(game.gameTypeId())
                .orElseThrow(() -> new ConflictResponse("Tipologia del gioco non disponibile."));
        if (match.getPartecipanti().size() != gameType.numeroContendenti()) {
            throw new BadRequestResponse("La tipologia ammette " + gameType.numeroContendenti() + " contendenti.");
        }
        validateParticipants(match);

        Integer version = match.getRegolamentoVersione();
        if (match.getIncontroId() != null) {
            ScheduledMatchInfo incontro = tournamentServiceClient.getScheduledMatch(match.getIncontroId())
                    .orElseThrow(() -> new BadRequestResponse("Incontro " + match.getIncontroId() + " inesistente."));
            Set<Long> contenders = match.getPartecipanti().stream()
                    .map(PartecipantePartita::getParticipantId)
                    .collect(Collectors.toCollection(HashSet::new));
            if (!contenders.equals(new HashSet<>(incontro.contenderIds()))) {
                throw new BadRequestResponse("I contendenti devono essere quelli dell'incontro.");
            }
            if (version == null) {
                version = tournamentServiceClient.getTournament(incontro.tournamentId())
                        .map(TournamentInfo::regolamentoVersione).orElse(null);
            }
        }
        if (version == null) {
            version = gameType.versioneRegolamento();
        }
        if (version == null) {
            throw new ConflictResponse("Regolamento non pubblicato per la tipologia del gioco.");
        }
        int regulationVersion = version;
        match.setRegolamento(gameServiceClient.getRegulation(game.gameTypeId(), regulationVersion)
                .orElseThrow(() -> new ConflictResponse("Versione " + regulationVersion + " del regolamento non disponibile.")));
        match.setRegolamentoVersione(regulationVersion);

        List<EventoPartita> all = new ArrayList<>();
        Set<Integer> sequenceNumbers = new HashSet<>();
        for (EventoPartita event : events) {
            if (event.getTimestamp() == null || event.getSequenceNumber() == null || event.getSequenceNumber() < 1
                    || event.getTipo() == null || event.getTipo().isBlank() || SYSTEM_EVENTS.contains(event.getTipo())) {
                throw new BadRequestResponse("Evento non valido nella partita offline.");
            }
            if (!sequenceNumbers.add(event.getSequenceNumber())) {
                throw new BadRequestResponse("sequenceNumber " + event.getSequenceNumber() + " ripetuto.");
            }
            event.setEdgeId(game.edgeId());
            all.add(event);
        }
        Instant end = match.getDataOra().plusSeconds(match.getDurata());
        all.add(systemEvent(match, match.getStato() == MatchState.TERMINATA ? TERMINE : ANNULLAMENTO, null, end));
        all.sort(Comparator.comparing(EventoPartita::getTimestamp));
        computeScores(match, all, match.getStato() == MatchState.TERMINATA);

        db.beginTransaction();
        try {
            matchDAO.save(match);
            for (EventoPartita event : all) {
                event.setMatchId(match.getIdPartita());
                eventDAO.save(event);
            }
            db.commit();
        } catch (SQLException e) {
            db.rollback();
            if (UNIQUE_VIOLATION.equals(e.getSQLState())) {
                throw new ConflictResponse("Partita già sincronizzata.");
            }
            throw e;
        } catch (RuntimeException e) {
            db.rollback();
            throw e;
        }
        notifyRanking(match);
        return match;
    }

    // --- Supporto --------------------------------------------------------------------------------

    private boolean hasActiveMatch(long gameId) throws SQLException {
        for (MatchState state : List.of(MatchState.IN_CORSO, MatchState.SOSPESA)) {
            if (!matchDAO.findByFilters(Map.of(MatchDAO.GAME_ID, gameId, MatchDAO.STATO, state)).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Contendenti: in modalità INDIVIDUALE un giocatore o un ospite; in modalità SQUADRE una squadra
     * con almeno due membri. Nessun giocatore può comparire in due contendenti.
     */
    private static void validateParticipants(Partita match) {
        Set<Long> participantIds = new HashSet<>();
        Set<Long> players = new HashSet<>();
        for (PartecipantePartita participant : match.getPartecipanti()) {
            Long participantId = participant.getParticipantId();
            if (participantId != null && !participantIds.add(participantId)) {
                throw new BadRequestResponse("Il contendente " + participantId + " è indicato più volte.");
            }
            if (match.getModalita() == MatchMode.INDIVIDUALE) {
                participant.setPlayerIds(participantId == null ? new ArrayList<>() : new ArrayList<>(List.of(participantId)));
            } else {
                if (participantId == null) {
                    throw new BadRequestResponse("In modalità SQUADRE ogni contendente deve essere una squadra.");
                }
                if (participant.getPlayerIds() == null || participant.getPlayerIds().size() < 2) {
                    throw new BadRequestResponse(
                            "La squadra " + participantId + " ha meno di due membri e non è utilizzabile.");
                }
            }
            for (Long playerId : participant.getPlayerIds()) {
                if (!players.add(playerId)) {
                    throw new BadRequestResponse("Il giocatore " + playerId + " compare in più contendenti.");
                }
            }
        }
    }

    /** Se la partita è sospesa da più del termine massimo, la annulla e restituisce {@code true}. */
    private boolean expireSuspension(Partita match, List<EventoPartita> events) throws SQLException {
        if (match.getStato() != MatchState.SOSPESA) {
            return false;
        }
        Instant suspendedAt = null;
        for (EventoPartita event : events) {
            if (SOSPENSIONE.equals(event.getTipo())) {
                suspendedAt = event.getTimestamp();
            }
        }
        if (suspendedAt == null || Instant.now().isBefore(suspendedAt.plus(suspensionMax))) {
            return false;
        }
        match.setStato(MatchState.ANNULLATA);
        saveChange(systemEvent(match, ANNULLAMENTO, "Sospensione oltre il termine massimo.", Instant.now()), match);
        notifyRanking(match);
        edgeServiceClient.sendCommand(match.getGameId(),
                command("ANNULLA_PARTITA", match).put("motivo", "Sospensione oltre il termine massimo."));
        return true;
    }

    // --- Comandi all'edge (schemi Comando* di asyncapi-server-edge.yaml) -------------------------

    private ObjectNode command(String tipo, Partita match) {
        return mapper.createObjectNode().put("tipo", tipo).put("matchId", match.getIdPartita());
    }

    /** AVVIA_PARTITA: contendenti con la loro postazione (1, 2, ...) e il regolamento congelato. */
    private ObjectNode startCommand(Partita match) {
        ObjectNode command = command("AVVIA_PARTITA", match)
                .put("modalita", match.getModalita().name())
                .put("regolamentoVersione", String.valueOf(match.getRegolamentoVersione()));
        if (match.getIncontroId() != null) {
            command.put("incontroId", match.getIncontroId());
        }
        ArrayNode contenders = command.putArray("contendenti");
        List<PartecipantePartita> participants = match.getPartecipanti();
        for (int i = 0; i < participants.size(); i++) {
            PartecipantePartita participant = participants.get(i);
            ObjectNode contender = contenders.addObject();
            if (participant.getParticipantId() == null) {
                contender.put("tipo", "OSPITE");
            } else {
                contender.put("participantId", participant.getParticipantId());
                contender.put("tipo", match.getModalita() == MatchMode.SQUADRE ? "SQUADRA" : "GIOCATORE");
            }
            ArrayNode players = contender.putArray("playerIds");
            participant.getPlayerIds().forEach(players::add);
            contender.put("postazione", String.valueOf(i + 1));
        }
        return command;
    }

    /** CORREGGI_PUNTEGGIO: l'edge riparte dai punteggi corretti per gli eventi successivi. */
    private ObjectNode correctionCommand(Partita match, CorrectScoreRequest correction) {
        ObjectNode command = command("CORREGGI_PUNTEGGIO", match)
                .put("risultato", correction.risultato().trim())
                .put("motivo", correction.motivo().trim());
        ArrayNode scores = command.putArray("punteggi");
        List<PartecipantePartita> participants = match.getPartecipanti();
        for (int i = 0; i < participants.size(); i++) {
            ObjectNode score = scores.addObject();
            if (participants.get(i).getParticipantId() == null) {
                score.put("participantId", String.valueOf(i + 1));
            } else {
                score.put("participantId", participants.get(i).getParticipantId());
            }
            score.put("punteggio", participants.get(i).getPunteggio());
        }
        return command;
    }

    /**
     * Partita di torneo (UC-29): l'incontro deve essere da disputare, nella finestra del torneo, sul
     * gioco della tipologia e nel locale previsti, con i contendenti dell'incontro; il regolamento è
     * la versione scelta per il torneo.
     */
    private void applyTournamentRules(Partita match, GameInfo game) {
        ScheduledMatchInfo incontro = tournamentServiceClient.getScheduledMatch(match.getIncontroId())
                .orElseThrow(() -> new BadRequestResponse("Incontro " + match.getIncontroId() + " inesistente."));
        if (!"PROGRAMMATO".equals(incontro.stato())) {
            throw new ConflictResponse("L'incontro non è da disputare (stato " + incontro.stato() + ").");
        }
        TournamentInfo tournament = tournamentServiceClient.getTournament(incontro.tournamentId())
                .orElseThrow(() -> new ConflictResponse("Torneo dell'incontro non trovato."));
        if (!"IN_CORSO".equals(tournament.state())) {
            throw new ConflictResponse("Il torneo non è in corso.");
        }
        Instant now = Instant.now();
        if (now.isBefore(tournament.startDate()) || now.isAfter(tournament.endDate())) {
            throw new ConflictResponse("Incontro fuori dalla finestra di svolgimento del torneo.");
        }
        if (game.gameTypeId() != tournament.gameTypeId()) {
            throw new ConflictResponse("Il gioco non è della tipologia del torneo.");
        }
        if (game.localeId() != incontro.localeId()) {
            throw new ConflictResponse("L'incontro è programmato nel locale " + incontro.localeId() + ".");
        }
        MatchMode expected = "SQUADRE".equals(tournament.mode()) ? MatchMode.SQUADRE : MatchMode.INDIVIDUALE;
        if (match.getModalita() != expected) {
            throw new BadRequestResponse("La modalità deve essere quella del torneo: " + expected + ".");
        }
        Set<Long> contenders = match.getPartecipanti().stream()
                .map(PartecipantePartita::getParticipantId)
                .collect(Collectors.toCollection(HashSet::new));
        if (!contenders.equals(new HashSet<>(incontro.contenderIds()))) {
            throw new BadRequestResponse("I contendenti devono essere quelli dell'incontro: " + incontro.contenderIds() + ".");
        }
        String regolamento = gameServiceClient.getRegulation(tournament.gameTypeId(), tournament.regolamentoVersione())
                .orElseThrow(() -> new ConflictResponse("Regolamento del torneo non disponibile."));
        match.setRegolamento(regolamento);
        match.setRegolamentoVersione(tournament.regolamentoVersione());
    }

    /** Le partite di un torneo già chiuso non si possono più correggere né annullare (UC-24). */
    private void requireTournamentOpen(Partita match) {
        if (match.getIncontroId() == null) {
            return;
        }
        tournamentServiceClient.getScheduledMatch(match.getIncontroId())
                .flatMap(incontro -> tournamentServiceClient.getTournament(incontro.tournamentId()))
                .filter(tournament -> "CONCLUSO".equals(tournament.state()))
                .ifPresent(tournament -> {
                    throw new ConflictResponse("Partita di un torneo già chiuso.");
                });
    }

    /**
     * Dopo una partita di torneo terminata, corretta o annullata chiede l'aggiornamento della
     * classifica (UC-30). Un errore non annulla l'operazione: la classifica si può ricalcolare dopo.
     */
    private void notifyRanking(Partita match) {
        if (match.getIncontroId() == null) {
            return;
        }
        try {
            tournamentServiceClient.getScheduledMatch(match.getIncontroId())
                    .ifPresent(incontro -> tournamentServiceClient.updateRanking(incontro.tournamentId()));
        } catch (RuntimeException e) {
            LOG.warn("Aggiornamento della classifica non riuscito per la partita {}", match.getIdPartita(), e);
        }
    }

    private void saveChange(EventoPartita event, Partita match) throws SQLException {
        db.beginTransaction();
        try {
            eventDAO.save(event);
            matchDAO.update(match);
            db.commit();
        } catch (SQLException | RuntimeException e) {
            db.rollback();
            throw e;
        }
    }

    private static EventoPartita systemEvent(Partita match, String tipo, String valore, Instant istante) {
        EventoPartita event = new EventoPartita();
        event.setMatchId(match.getIdPartita());
        event.setTimestamp(istante);
        event.setTipo(tipo);
        event.setValore(valore);
        return event;
    }

    /** Ricalcola punteggi e risultato; con {@code finale} assegna anche gli esiti. */
    private void computeScores(Partita match, List<EventoPartita> events, boolean finale) {
        JsonNode regolamento = readJson(match.getRegolamento());
        List<PartecipantePartita> participants = match.getPartecipanti();
        int n = participants.size();
        int[] scores = new int[n];
        Arrays.fill(scores, regolamento.path("punteggioIniziale").asInt(0));
        int[] firstScored = new int[n];
        int[] lastScored = new int[n];
        Arrays.fill(firstScored, -1);
        Arrays.fill(lastScored, -1);

        boolean suspended = false;
        boolean closed = false;
        int order = 0;
        for (EventoPartita event : events) {
            order++;
            switch (event.getTipo()) {
                case SOSPENSIONE -> suspended = true;
                case RIPRESA -> suspended = false;
                case TERMINE, ANNULLAMENTO -> closed = true;
                case CORREZIONE -> scores = parseRisultato(readJson(event.getValore()).path("risultato").asText(), n);
                default -> {
                    Integer seat = seat(event.getValore(), n);
                    if (suspended || closed || seat == null || event.getTimestamp().isBefore(match.getDataOra())) {
                        continue;
                    }
                    for (JsonNode rule : regolamento.path("regole")) {
                        if (!event.getTipo().equals(rule.path("evento").asText()) || rule.hasNonNull("condizione")) {
                            continue;
                        }
                        int delta = rule.path("delta").asInt();
                        boolean opponents = "AVVERSARIO".equals(rule.path("destinatario").asText("STESSO"));
                        for (int i = 0; i < n; i++) {
                            if (opponents ? i == seat : i != seat) {
                                continue;
                            }
                            scores[i] += delta;
                            if (delta > 0) {
                                if (firstScored[i] < 0) {
                                    firstScored[i] = order;
                                }
                                lastScored[i] = order;
                            }
                        }
                    }
                }
            }
        }

        for (int i = 0; i < n; i++) {
            participants.get(i).setPunteggio(scores[i]);
            participants.get(i).setEsito(null);
        }
        match.setRisultato(Arrays.stream(scores).mapToObj(String::valueOf).collect(Collectors.joining("-")));
        if (finale) {
            assignOutcomes(participants, scores, firstScored, lastScored, regolamento.path("spareggio").asText(""));
        }
    }

    private static void assignOutcomes(List<PartecipantePartita> participants, int[] scores, int[] firstScored,
                                       int[] lastScored, String tieBreak) {
        int max = Arrays.stream(scores).max().orElse(0);
        List<Integer> top = new ArrayList<>();
        for (int i = 0; i < scores.length; i++) {
            if (scores[i] == max) {
                top.add(i);
            }
        }
        Integer winner = top.size() == 1 ? top.get(0) : null;
        if (winner == null && "PRIMO_A_SEGNARE".equals(tieBreak)) {
            winner = uniqueBest(top, firstScored, false);
        } else if (winner == null && "ULTIMO_A_SEGNARE".equals(tieBreak)) {
            winner = uniqueBest(top, lastScored, true);
        }
        for (int i = 0; i < scores.length; i++) {
            String outcome;
            if (winner != null) {
                outcome = i == winner ? "VITTORIA" : "SCONFITTA";
            } else {
                outcome = top.contains(i) ? "PAREGGIO" : "SCONFITTA";
            }
            participants.get(i).setEsito(outcome);
        }
    }

    /** Fra i contendenti in parità, quello con l'ordine minimo (o massimo) di segnatura, se unico. */
    private static Integer uniqueBest(List<Integer> candidates, int[] order, boolean highest) {
        Integer best = null;
        boolean unique = false;
        for (int i : candidates) {
            if (order[i] < 0) {
                continue;
            }
            if (best == null || (highest ? order[i] > order[best] : order[i] < order[best])) {
                best = i;
                unique = true;
            } else if (order[i] == order[best]) {
                unique = false;
            }
        }
        return unique ? best : null;
    }

    /** Postazione (base 0) indicata dal valore dell'evento, oppure {@code null} se non valida. */
    private static Integer seat(String valore, int participants) {
        if (valore == null) {
            return null;
        }
        try {
            int seat = Integer.parseInt(valore.trim());
            return seat >= 1 && seat <= participants ? seat - 1 : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int[] parseRisultato(String risultato, int participants) {
        if (risultato == null || !RISULTATO.matcher(risultato).matches()) {
            throw new BadRequestResponse("Il risultato deve contenere i punteggi separati da \"-\", es. 10-8.");
        }
        int[] scores = Arrays.stream(risultato.split("-")).mapToInt(Integer::parseInt).toArray();
        if (scores.length != participants) {
            throw new BadRequestResponse("Il risultato deve indicare " + participants + " punteggi.");
        }
        return scores;
    }

    private JsonNode readJson(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON memorizzato non valido", e);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
