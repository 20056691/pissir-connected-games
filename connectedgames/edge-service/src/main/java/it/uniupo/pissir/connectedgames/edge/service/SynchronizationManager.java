package it.uniupo.pissir.connectedgames.edge.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.javalin.http.BadGatewayResponse;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.ConflictResponse;
import io.javalin.http.NotFoundResponse;
import io.javalin.http.UnauthorizedResponse;
import it.uniupo.pissir.connectedgames.edge.dao.EdgeDAO;
import it.uniupo.pissir.connectedgames.edge.dto.edge.EdgeStatusResponse;
import it.uniupo.pissir.connectedgames.edge.dto.synchronization.SynchronizationRequest.EventoPartita;
import it.uniupo.pissir.connectedgames.edge.dto.synchronization.SynchronizationRequest.Partecipante;
import it.uniupo.pissir.connectedgames.edge.dto.synchronization.SynchronizationRequest.Partita;
import it.uniupo.pissir.connectedgames.edge.dto.synchronization.SynchronizationResponse;
import it.uniupo.pissir.connectedgames.edge.model.EdgeDevice;
import it.uniupo.pissir.connectedgames.edge.mqtt.MQTTPublisher;
import it.uniupo.pissir.connectedgames.edge.mqtt.MQTTSubscriber;
import it.uniupo.pissir.connectedgames.edge.service.GameServiceClient.GameInfo;
import it.uniupo.pissir.connectedgames.edge.service.MatchServiceClient.Risposta;
import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gestione dei dispositivi edge e sincronizzazione con il server centrale (UC-07, UC-13,
 * UC-37 → UC-41), secondo i topic di asyncapi-server-edge.yaml.
 *
 * <p>Ricezione: {@link MQTTSubscriber} passa ogni messaggio a {@link #bufferEvent}; un thread
 * dedicato ({@link #transmitEvents}) li elabora in ordine e li inoltra al Match Service o al Game
 * Service. Se il servizio a valle non risponde, il messaggio torna in coda con un intervallo
 * crescente. Gli eventi, gli stati e i risultati delle partite vengono confermati all'edge sul topic
 * {@code conferme}.
 *
 * <p>Pubblicazione: la configurazione di ogni edge è ricavata dal Game Service, ha una versione
 * calcolata dal suo contenuto e viene ripubblicata (retained) quando cambia; il controllo è
 * periodico e alla connessione dell'edge. Nello stesso giro un edge senza heartbeat da troppo tempo
 * viene marcato OFFLINE.
 */
public class SynchronizationManager {

    private static final Logger LOG = LoggerFactory.getLogger(SynchronizationManager.class);

    private static final String EDGE_ISSUER = "connectedgames-edge-service";
    private static final String ONLINE = "ONLINE";
    private static final String OFFLINE = "OFFLINE";
    private static final String REVOCATO = "REVOCATO";
    private static final Set<String> HEARTBEAT_STATES = Set.of(ONLINE, "DEGRADATO", "GUASTO");
    private static final Set<String> GAME_STATES = Set.of("DISPONIBILE", "OCCUPATO", "MANUTENZIONE", "FUORI_SERVIZIO");
    private static final Set<String> COMMANDS = Set.of("AVVIA_PARTITA", "SOSPENDI_PARTITA", "RIPRENDI_PARTITA",
            "TERMINA_PARTITA", "ANNULLA_PARTITA", "CORREGGI_PUNTEGGIO", "CAMBIA_STATO");
    private static final Set<String> REVOCATION_REASONS =
            Set.of("DISPOSITIVO_COMPROMESSO", "SOSTITUZIONE_DISPOSITIVO", "DISMISSIONE_LOCALE");
    private static final long COMMAND_EXPIRY_SECONDS = 3600;
    private static final int MAX_ATTEMPTS = 5;
    private static final String UNIQUE_VIOLATION = "23505";

    private static final Pattern EDGE_TOPIC = Pattern.compile(
            "^connectedgames/locali/(\\d+)/edge/(\\d+)/(presenza|heartbeat|guasti|configurazione/conferma)$");
    private static final Pattern GAME_TOPIC =
            Pattern.compile("^connectedgames/locali/(\\d+)/giochi/(\\d+)/(stato|comandi/esito)$");
    private static final Pattern MATCH_TOPIC =
            Pattern.compile("^connectedgames/locali/(\\d+)/giochi/(\\d+)/partite/(\\d+)/(eventi|stato|risultato)$");

    /** Parametri operativi inviati agli edge: UC-13 non li modella, quindi sono valori predefiniti. */
    private static final Map<String, Integer> DEFAULT_PARAMETERS = new LinkedHashMap<>();

    static {
        DEFAULT_PARAMETERS.put("intervalloHeartbeatSecondi", 30);
        DEFAULT_PARAMETERS.put("sogliaAntirimbalzoMs", 250);
        DEFAULT_PARAMETERS.put("ritenzioneLocaleGiorni", 30);
        DEFAULT_PARAMETERS.put("capacitaCoda", 50000);
        DEFAULT_PARAMETERS.put("termineMassimoSospensioneSecondi", 900);
        DEFAULT_PARAMETERS.put("timeoutRispostaServerSecondi", 5);
    }

    /** Messaggio ricevuto in attesa di elaborazione, con i tentativi già fatti. */
    private record Pending(MQTTSubscriber.Messaggio messaggio, int attempts) {
    }

    /** Configurazione calcolata per un edge, con i giochi che coordina. */
    private record Snapshot(ObjectNode content, List<GameInfo> games) {
    }

    private final DBManager db;
    private final EdgeDAO edgeDAO;
    private final MQTTPublisher publisher;
    private final GameServiceClient gameServiceClient;
    private final MatchServiceClient matchServiceClient;
    private final Algorithm algorithm;
    private final Duration credentialTtl;
    private final Duration heartbeatTimeout;
    private final Duration configurationRefresh;
    private final ObjectMapper mapper = new ObjectMapper();
    private final BlockingQueue<Pending> buffer = new LinkedBlockingQueue<>();
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(3);
    /** Ultima versione di configurazione pubblicata per edge, e ultimo contenuto pubblicato per gioco. */
    private final Map<Long, String> publishedConfigurations = new ConcurrentHashMap<>();
    private final Map<Long, String> publishedContents = new ConcurrentHashMap<>();

    public SynchronizationManager(DBManager db, EdgeDAO edgeDAO, MQTTPublisher publisher,
                                  GameServiceClient gameServiceClient, MatchServiceClient matchServiceClient,
                                  String jwtSecret, Duration credentialTtl, Duration heartbeatTimeout,
                                  Duration configurationRefresh) {
        this.db = db;
        this.edgeDAO = edgeDAO;
        this.publisher = publisher;
        this.gameServiceClient = gameServiceClient;
        this.matchServiceClient = matchServiceClient;
        this.algorithm = Algorithm.HMAC256(jwtSecret);
        this.credentialTtl = credentialTtl;
        this.heartbeatTimeout = heartbeatTimeout;
        this.configurationRefresh = configurationRefresh;
    }

    // --- Dispositivi (REST) ----------------------------------------------------------------------

    /** Registra il dispositivo nel locale e ne genera la credenziale con scadenza (UC-07). */
    public EdgeStatusResponse registerEdge(EdgeDevice edge) throws SQLException {
        if (edge.getIdEdge() == null || edge.getIdEdge() <= 0 || edge.getLocaleId() == null) {
            throw new BadRequestResponse("edgeId e localeId sono obbligatori.");
        }
        if (gameServiceClient.getLocale(edge.getLocaleId()).isEmpty()) {
            throw new NotFoundResponse("Locale " + edge.getLocaleId() + " inesistente.");
        }
        if (edgeDAO.findById(edge.getIdEdge()).isPresent()) {
            throw new ConflictResponse("Dispositivo edge " + edge.getIdEdge() + " già registrato.");
        }
        edge.setStato(OFFLINE);
        edge.setModalitaOffline(false);
        edge.setUltimaConnessione(null);
        edge.setConfigurationVersion(null);
        try {
            edgeDAO.save(edge);
        } catch (SQLException e) {
            if (UNIQUE_VIOLATION.equals(e.getSQLState())) {
                throw new ConflictResponse("Dispositivo edge " + edge.getIdEdge() + " già registrato.");
            }
            throw e;
        }
        Instant expiry = Instant.now().plus(credentialTtl);
        return EdgeStatusResponse.withCredential(edge, credential(edge.getIdEdge(), expiry), expiry);
    }

    /** Stato del dispositivo; senza heartbeat da oltre il termine l'edge risulta OFFLINE (UC-40). */
    public EdgeDevice getEdgeStatus(long id) throws SQLException {
        EdgeDevice edge = edgeDAO.findById(id)
                .orElseThrow(() -> new NotFoundResponse("Dispositivo edge " + id + " non trovato."));
        markOfflineIfSilent(edge);
        return edge;
    }

    /**
     * Nuova credenziale per il dispositivo, anche dopo una revoca (non presente nel diagramma, UC-07:
     * credenziali scadute, dispositivo sostituito, rinnovo periodico). Viene anche pubblicata sul
     * topic {@code credenziali}, così un edge collegato la riceve senza interruzioni.
     */
    public EdgeStatusResponse regenerateCredentials(long id) throws SQLException {
        EdgeDevice edge = getEdgeStatus(id);
        if (REVOCATO.equals(edge.getStato())) {
            edge.setStato(OFFLINE);
            edgeDAO.update(edge);
        }
        Instant now = Instant.now();
        Instant expiry = now.plus(credentialTtl);
        String credential = credential(id, expiry);
        ObjectNode renewal = mapper.createObjectNode()
                .put("tipo", "RINNOVO")
                .put("edgeId", id)
                .put("credenziale", credential)
                .put("validaDal", now.toString())
                .put("scadenza", expiry.toString())
                .put("emessaIl", now.toString());
        publishQuietly(new MQTTPublisher.Evento(edgeTopic(edge, "credenziali"), renewal.toString(), false, null));
        return EdgeStatusResponse.withCredential(edge, credential, expiry);
    }

    /**
     * Revoca le credenziali (non presente nel diagramma, UC-07): l'Edge Service rifiuta da subito i
     * messaggi e le sincronizzazioni del dispositivo; gli altri servizi verificano solo firma e
     * scadenza del suo JWT.
     */
    public EdgeDevice revokeCredentials(long id, String motivo) throws SQLException {
        EdgeDevice edge = getEdgeStatus(id);
        String reason = motivo == null || motivo.isBlank() ? "DISPOSITIVO_COMPROMESSO" : motivo.toUpperCase(Locale.ROOT);
        if (!REVOCATION_REASONS.contains(reason)) {
            throw new BadRequestResponse("Motivo non valido: ammessi " + REVOCATION_REASONS + ".");
        }
        edge.setStato(REVOCATO);
        edgeDAO.update(edge);
        publishedConfigurations.remove(id);
        ObjectNode revocation = mapper.createObjectNode()
                .put("tipo", "REVOCA")
                .put("edgeId", id)
                .put("motivo", reason)
                .put("revocataIl", Instant.now().toString());
        publishQuietly(new MQTTPublisher.Evento(edgeTopic(edge, "credenziali"), revocation.toString(), false, null));
        return edge;
    }

    /**
     * Inoltra all'edge che coordina il gioco un comando del Match o del Game Service (non presente
     * nel diagramma). Aggiunge {@code commandId}, {@code gameId} ed {@code emessoIl} e lo pubblica
     * sul topic {@code comandi}; l'edge risponde su {@code comandi/esito}.
     */
    public String sendCommand(long gameId, ObjectNode command) throws SQLException {
        String tipo = command.path("tipo").asText();
        if (!COMMANDS.contains(tipo)) {
            throw new BadRequestResponse("Tipo di comando non valido: " + tipo + ".");
        }
        GameInfo game = gameServiceClient.getGame(gameId)
                .orElseThrow(() -> new NotFoundResponse("Gioco " + gameId + " inesistente."));
        EdgeDevice edge = edgeDAO.findById(game.edgeId())
                .orElseThrow(() -> new ConflictResponse("L'edge " + game.edgeId() + " del gioco non è registrato."));
        if (REVOCATO.equals(edge.getStato())) {
            throw new ConflictResponse("Le credenziali dell'edge " + edge.getIdEdge() + " sono revocate.");
        }
        String commandId = UUID.randomUUID().toString();
        command.put("commandId", commandId);
        command.put("gameId", gameId);
        command.put("emessoIl", Instant.now().toString());
        publisher.publishEvent(new MQTTPublisher.Evento(gameTopic(game.localeId(), gameId, "comandi"),
                command.toString(), false, COMMAND_EXPIRY_SECONDS));
        return commandId;
    }

    /**
     * Sincronizza i dati raccolti offline (UC-39): le partite offline sono registrate nel Match
     * Service con i loro eventi, gli altri eventi si aggiungono alle partite già note. I duplicati
     * sono riconosciuti dal Match Service. Se la configurazione dell'edge non è quella corrente
     * risponde 409 e l'edge deve prima allinearsi.
     */
    public SynchronizationResponse synchronize(long id, String configurationVersion, List<Partita> matches,
                                               List<EventoPartita> events) throws SQLException {
        EdgeDevice edge = getEdgeStatus(id);
        if (REVOCATO.equals(edge.getStato())) {
            throw new UnauthorizedResponse("Credenziali del dispositivo revocate.");
        }
        if (configurationVersion == null || configurationVersion.isBlank()) {
            throw new BadRequestResponse("configurationVersion è obbligatoria.");
        }
        String current = version(buildConfiguration(edge).content());
        if (!current.equals(configurationVersion)) {
            throw new ConflictResponse("Versione della configurazione obsoleta: allineare alla versione " + current + ".");
        }

        List<Partita> offlineMatches = matches == null ? List.of() : matches;
        List<EventoPartita> allEvents = events == null ? List.of() : events;
        Map<Long, List<EventoPartita>> offlineEvents = new HashMap<>();
        for (Partita match : offlineMatches) {
            if (match.idPartita() != null) {
                offlineEvents.put(match.idPartita(), new ArrayList<>());
            }
        }
        List<EventoPartita> onlineEvents = new ArrayList<>();
        for (EventoPartita event : allEvents) {
            List<EventoPartita> group = event.matchId() == null ? null : offlineEvents.get(event.matchId());
            if (group != null) {
                group.add(event);
            } else {
                onlineEvents.add(event);
            }
        }

        int synced = 0;
        int duplicates = 0;
        int rejected = 0;
        List<String> problems = new ArrayList<>();
        for (Partita match : offlineMatches) {
            List<EventoPartita> matchEvents = match.idPartita() == null ? List.of() : offlineEvents.get(match.idPartita());
            int items = 1 + matchEvents.size();
            Risposta response = matchServiceClient.importMatch(id, importBody(match, matchEvents));
            if (response.status() == 201) {
                synced += items;
            } else if (response.status() == 409 && response.message().startsWith("Partita già sincronizzata")) {
                duplicates += items;
            } else {
                rejected += items;
                problems.add("partita " + match.idPartita() + ": " + response.message());
            }
        }
        for (EventoPartita event : onlineEvents) {
            if (event.matchId() == null) {
                rejected++;
                problems.add("evento " + event.sequenceNumber() + ": partita non indicata");
                continue;
            }
            Risposta response = matchServiceClient.createEvent(event.matchId(), id, eventBody(event));
            if (response.status() == 201) {
                synced++;
            } else if (response.status() == 409) {
                duplicates++;
            } else {
                rejected++;
                problems.add("evento " + event.sequenceNumber() + " della partita " + event.matchId() + ": "
                        + response.message());
            }
        }

        edge.setStato(ONLINE);
        edge.setModalitaOffline(false);
        edge.setUltimaConnessione(Instant.now());
        edgeDAO.update(edge);
        if (rejected > 0) {
            // UC-39: i dati rifiutati restano sull'edge e vanno segnalati all'amministratore di locale.
            LOG.warn("Sincronizzazione dell'edge {}: {} elementi rifiutati: {}", id, rejected, problems);
        }
        String message = rejected == 0 ? "Sincronizzazione completata."
                : "Elementi rifiutati: " + String.join("; ", problems.subList(0, Math.min(5, problems.size())));
        return new SynchronizationResponse(rejected == 0, synced, duplicates, rejected, message);
    }

    // --- Ricezione MQTT --------------------------------------------------------------------------

    /** Mette in coda un messaggio ricevuto dal broker; l'elaborazione avviene in {@link #transmitEvents}. */
    public void bufferEvent(MQTTSubscriber.Messaggio event) {
        buffer.add(new Pending(event, 0));
    }

    /**
     * Elabora in ordine i messaggi in coda finché il thread non viene interrotto. Se il Match o il
     * Game Service non rispondono, il messaggio torna in coda con un intervallo crescente (fino a
     * {@value #MAX_ATTEMPTS} tentativi); gli altri errori lo scartano: per gli eventi l'edge, senza
     * conferma, li ritrasmetterà.
     */
    public void transmitEvents() {
        while (!Thread.currentThread().isInterrupted()) {
            Pending pending;
            try {
                pending = buffer.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            try {
                process(pending.messaggio());
            } catch (BadGatewayResponse e) {
                retry(pending, e.getMessage());
            } catch (SQLException | RuntimeException e) {
                LOG.warn("Messaggio su {} scartato: {}", pending.messaggio().topic(), e.getMessage());
            } finally {
                db.closeConnection();
            }
        }
    }

    /** Avvia l'elaborazione dei messaggi ricevuti e il controllo periodico delle configurazioni. */
    public void receiveEvents() {
        scheduler.execute(this::transmitEvents);
        scheduler.scheduleWithFixedDelay(this::refreshConfigurations, 0, configurationRefresh.toSeconds(),
                TimeUnit.SECONDS);
    }

    private void retry(Pending pending, String reason) {
        int attempts = pending.attempts() + 1;
        if (attempts >= MAX_ATTEMPTS) {
            LOG.warn("Messaggio su {} scartato dopo {} tentativi: {}", pending.messaggio().topic(), attempts, reason);
            return;
        }
        long delay = 1L << attempts;
        scheduler.schedule(() -> buffer.add(new Pending(pending.messaggio(), attempts)), delay, TimeUnit.SECONDS);
    }

    private void process(MQTTSubscriber.Messaggio message) throws SQLException {
        JsonNode payload;
        try {
            payload = mapper.readTree(message.payload());
        } catch (JsonProcessingException e) {
            LOG.warn("Messaggio non JSON su {}", message.topic());
            return;
        }
        Matcher matcher;
        if ((matcher = EDGE_TOPIC.matcher(message.topic())).matches()) {
            handleEdgeMessage(Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2)), matcher.group(3), payload);
        } else if ((matcher = GAME_TOPIC.matcher(message.topic())).matches()) {
            handleGameMessage(Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2)), matcher.group(3), payload);
        } else if ((matcher = MATCH_TOPIC.matcher(message.topic())).matches()) {
            handleMatchMessage(Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(3)), matcher.group(4), payload);
        } else {
            LOG.info("Topic non gestito: {}", message.topic());
        }
    }

    /** Presenza, heartbeat, guasti e conferma della configurazione (UC-40, UC-41, UC-13). */
    private void handleEdgeMessage(long localeId, long edgeId, String kind, JsonNode payload) throws SQLException {
        Optional<EdgeDevice> found = registeredEdge(edgeId, localeId);
        if (found.isEmpty()) {
            return;
        }
        EdgeDevice edge = found.get();
        switch (kind) {
            case "presenza" -> {
                boolean online = ONLINE.equals(payload.path("stato").asText());
                edge.setStato(online ? ONLINE : OFFLINE);
                if (online) {
                    edge.setUltimaConnessione(Instant.now());
                    edge.setModalitaOffline(false);
                }
                edgeDAO.update(edge);
                if (online) {
                    publishConfiguration(edge);
                }
            }
            case "heartbeat" -> {
                String stato = payload.path("stato").asText();
                edge.setStato(HEARTBEAT_STATES.contains(stato) ? stato : ONLINE);
                edge.setModalitaOffline(payload.path("modalitaOffline").asBoolean());
                edge.setUltimaConnessione(Instant.now());
                edgeDAO.update(edge);
            }
            case "guasti" -> handleFault(edge, payload);
            default -> {
                String version = payload.path("configurationVersion").asText();
                if ("APPLICATA".equals(payload.path("esito").asText())) {
                    edge.setConfigurationVersion(version);
                    edgeDAO.update(edge);
                } else {
                    LOG.warn("Configurazione {} rifiutata dall'edge {}: {}", version, edgeId, payload.path("motivo").asText());
                }
            }
        }
    }

    /**
     * Segnalazione di guasto (UC-41): aggiorna lo stato dell'edge se il guasto è suo e mette il gioco
     * in manutenzione se l'edge lo indica. Non c'è un modello delle segnalazioni né un sistema di
     * notifiche: la segnalazione viene scritta nel log.
     */
    private void handleFault(EdgeDevice edge, JsonNode payload) throws SQLException {
        String component = payload.path("componente").path("tipo").asText();
        String severity = payload.path("gravita").asText();
        boolean closed = "CHIUSA".equals(payload.path("statoSegnalazione").asText());
        LOG.warn("Guasto segnalato dall'edge {} ({} {}, {}): {}", edge.getIdEdge(), component, severity,
                closed ? "chiusa" : "aperta", payload.path("descrizione").asText());
        if ("EDGE".equals(component)) {
            if (closed) {
                edge.setStato(ONLINE);
            } else if ("GUASTO".equals(severity) || "DEGRADATO".equals(severity)) {
                edge.setStato(severity);
            }
            edgeDAO.update(edge);
        }
        boolean maintenance = false;
        for (JsonNode action : payload.path("azioni")) {
            maintenance |= "GIOCO_IN_MANUTENZIONE".equals(action.asText());
        }
        if (maintenance && !closed && payload.hasNonNull("gameId")) {
            gameServiceClient.changeGameState(payload.get("gameId").asLong(), "MANUTENZIONE");
        }
        String key = payload.path("idempotencyKey").asText(null);
        if (key != null) {
            publishAck(edge.getLocaleId(), edge.getIdEdge(), List.of(ackElement(key, "REGISTRATO", null, null)));
        }
    }

    /** Stato del gioco applicato dall'edge, compreso OCCUPATO (UC-14, UC-19, UC-22); esiti dei comandi. */
    private void handleGameMessage(long localeId, long gameId, String kind, JsonNode payload) throws SQLException {
        if (!"stato".equals(kind)) {
            LOG.info("Esito del comando {} sul gioco {}: {} {}", payload.path("commandId").asText(), gameId,
                    payload.path("esito").asText(), payload.path("motivo").asText());
            return;
        }
        String stato = payload.path("stato").asText();
        long edgeId = payload.path("edgeId").asLong();
        if (!GAME_STATES.contains(stato) || registeredEdge(edgeId, localeId).isEmpty()) {
            return;
        }
        GameInfo game = gameServiceClient.getGame(gameId).orElse(null);
        if (game == null || game.edgeId() != edgeId) {
            LOG.warn("L'edge {} non coordina il gioco {}", edgeId, gameId);
            return;
        }
        if (!stato.equals(game.stato())) {
            gameServiceClient.changeGameState(gameId, stato);
        }
    }

    /** Eventi, stato e risultato della partita (UC-20, UC-22, UC-37), con conferma all'edge. */
    private void handleMatchMessage(long localeId, long matchId, String kind, JsonNode payload) throws SQLException {
        if ("eventi".equals(kind)) {
            ArrayNode single = mapper.createArrayNode();
            JsonNode events = payload.has("eventi") ? payload.get("eventi") : single.add(payload);
            Map<Long, List<ObjectNode>> acks = new LinkedHashMap<>();
            for (JsonNode event : events) {
                long edgeId = event.path("edgeId").asLong();
                if (registeredEdge(edgeId, localeId).isEmpty()) {
                    continue;
                }
                ObjectNode body = mapper.createObjectNode();
                body.set("timestamp", event.get("timestamp"));
                body.set("sequenceNumber", event.get("sequenceNumber"));
                body.set("tipo", event.get("tipo"));
                body.set("valore", event.get("valore"));
                Risposta response = matchServiceClient.createEvent(matchId, edgeId, body);
                String key = event.path("idempotencyKey").asText(null);
                if (key == null) {
                    continue;
                }
                ObjectNode ack;
                if (response.status() == 201) {
                    ack = ackElement(key, "REGISTRATO", null, response.body().path("idEvento").asLong());
                } else if (response.status() == 409) {
                    ack = ackElement(key, "DUPLICATO", null, null);
                } else {
                    ack = ackElement(key, "RIFIUTATO",
                            response.status() == 404 ? "PARTITA_INESISTENTE" : "DATI_NON_VALIDI", null);
                }
                acks.computeIfAbsent(edgeId, k -> new ArrayList<>()).add(ack);
            }
            acks.forEach((edgeId, elements) -> publishAck(localeId, edgeId, elements));
            return;
        }
        long edgeId = payload.path("edgeId").asLong();
        if (registeredEdge(edgeId, localeId).isEmpty()) {
            return;
        }
        String key = payload.path("idempotencyKey").asText(null);
        ObjectNode ack;
        if ("risultato".equals(kind) || "TERMINATA".equals(payload.path("stato").asText())) {
            // Il risultato lo calcola il Match Service dagli eventi: il messaggio dell'edge chiude la partita.
            Risposta response = matchServiceClient.endMatch(matchId, edgeId);
            if (response.status() == 200) {
                ack = ackElement(key, "REGISTRATO", null, null);
            } else if (response.status() == 409) {
                ack = ackElement(key, "DUPLICATO", null, null);
            } else {
                ack = ackElement(key, "RIFIUTATO",
                        response.status() == 404 ? "PARTITA_INESISTENTE" : "DATI_NON_VALIDI", null);
            }
        } else {
            // Sospensione, ripresa e annullamento il Match Service li accetta solo dall'amministratore del locale.
            LOG.info("Stato {} della partita {} segnalato dall'edge {}", payload.path("stato").asText(), matchId, edgeId);
            ack = ackElement(key, "REGISTRATO", null, null);
        }
        if (key != null) {
            publishAck(localeId, edgeId, List.of(ack));
        }
    }

    // --- Configurazione --------------------------------------------------------------------------

    private void refreshConfigurations() {
        try {
            for (EdgeDevice edge : edgeDAO.findAll()) {
                if (REVOCATO.equals(edge.getStato())) {
                    continue;
                }
                markOfflineIfSilent(edge);
                try {
                    publishConfiguration(edge);
                } catch (RuntimeException e) {
                    LOG.warn("Configurazione dell'edge {} non pubblicata: {}", edge.getIdEdge(), e.getMessage());
                }
            }
        } catch (SQLException | RuntimeException e) {
            LOG.warn("Controllo periodico degli edge non riuscito: {}", e.getMessage());
        } finally {
            db.closeConnection();
        }
    }

    /** Pubblica (retained) configurazione e contenuti dell'edge, se sono cambiati dall'ultima volta. */
    private void publishConfiguration(EdgeDevice edge) {
        Snapshot snapshot = buildConfiguration(edge);
        String version = version(snapshot.content());
        if (!version.equals(publishedConfigurations.get(edge.getIdEdge()))) {
            ObjectNode configuration = snapshot.content();
            configuration.put("configurationVersion", version);
            configuration.put("emessaIl", Instant.now().toString());
            publisher.publishEvent(new MQTTPublisher.Evento(edgeTopic(edge, "configurazione"),
                    configuration.toString(), true, null));
            publishedConfigurations.put(edge.getIdEdge(), version);
        }
        for (GameInfo game : snapshot.games()) {
            publishContents(game);
        }
    }

    /**
     * Configurazione dell'edge (schema ConfigurazioneEdge): parametri operativi e, per ogni gioco
     * coordinato, tipologia, regolamenti (corrente e predefinito del gioco), sensori e attuatori.
     */
    private Snapshot buildConfiguration(EdgeDevice edge) {
        List<GameInfo> games = gameServiceClient.getGames(edge.getLocaleId()).stream()
                .filter(game -> game.edgeId() == edge.getIdEdge())
                .toList();
        ObjectNode content = mapper.createObjectNode();
        content.put("edgeId", edge.getIdEdge());
        content.put("localeId", edge.getLocaleId());
        ObjectNode parameters = content.putObject("parametri");
        DEFAULT_PARAMETERS.forEach(parameters::put);
        ArrayNode configured = content.putArray("giochi");
        Map<Long, JsonNode> gameTypes = new HashMap<>();
        for (GameInfo game : games) {
            JsonNode gameType = gameTypes.computeIfAbsent(game.gameTypeId(),
                    typeId -> gameServiceClient.getGameType(typeId).orElse(mapper.createObjectNode()));
            ObjectNode item = configured.addObject();
            item.put("gameId", game.gameId());
            item.put("gameTypeId", game.gameTypeId());
            item.put("nome", game.nome());
            item.put("codice", game.codice());
            item.put("label", game.label());
            // L'occupazione la gestisce l'edge: nella configurazione conta solo lo stato deciso dall'amministratore,
            // altrimenti la versione cambierebbe a ogni partita.
            item.put("stato", "OCCUPATO".equals(game.stato()) ? "DISPONIBILE" : game.stato());
            item.put("numeroContendenti", gameType.path("numeroContendenti").asInt());
            String current = gameType.hasNonNull("versioneRegolamento")
                    ? String.valueOf(gameType.get("versioneRegolamento").asInt()) : null;
            Integer preferred = preferredRegulation(game.configuration());
            item.put("regolamentoPredefinito", preferred != null ? String.valueOf(preferred) : current);
            ArrayNode regulations = item.putArray("regolamenti");
            if (current != null) {
                regulations.addObject().put("versione", current).put("contenuto", gameType.path("regolamento").asText());
            }
            if (preferred != null && !String.valueOf(preferred).equals(current)) {
                gameServiceClient.getRegulation(game.gameTypeId(), preferred).ifPresent(regulation ->
                        regulations.addObject().put("versione", String.valueOf(preferred)).put("contenuto", regulation));
            }
            ArrayNode sensors = item.putArray("sensori");
            for (JsonNode sensor : gameType.path("sensors")) {
                ObjectNode spec = sensors.addObject();
                spec.put("idSensore", sensor.path("idSensore").asLong());
                spec.put("tipo", sensor.path("tipo").asText());
                spec.put("descrizione", sensor.path("descrizione").asText(null));
                spec.put("obbligatorio", sensor.path("obbligatorio").asBoolean());
                spec.put("emulato", sensor.path("emulato").asBoolean());
            }
            ArrayNode actuators = item.putArray("attuatori");
            for (JsonNode actuator : gameType.path("actuators")) {
                ObjectNode spec = actuators.addObject();
                spec.put("idAttuatore", actuator.path("idAttuatore").asLong());
                spec.put("tipo", actuator.path("tipo").asText());
                spec.put("descrizione", actuator.path("descrizione").asText(null));
                spec.put("emulato", actuator.path("emulato").asBoolean());
            }
        }
        return new Snapshot(content, games);
    }

    /**
     * Contenuti del display del gioco (schema ContenutiDisplay, UC-15). Il Game Service conserva un
     * solo contenuto senza validità né priorità: viene pubblicato come sempre valido.
     */
    private void publishContents(GameInfo game) {
        String content = game.content() == null ? "" : game.content();
        if (content.equals(publishedContents.get(game.gameId()))) {
            return;
        }
        ObjectNode payload = mapper.createObjectNode();
        payload.put("gameId", game.gameId());
        payload.put("versione", content.hashCode() & 0x7fffffff);
        payload.put("aggiornatoIl", Instant.now().toString());
        ArrayNode items = payload.putArray("contenuti");
        if (!content.isEmpty()) {
            items.addObject()
                    .put("contenutoId", game.gameId())
                    .put("content", content)
                    .put("formato", contentFormat(content))
                    .put("priorita", 0)
                    .put("validoDal", "1970-01-01T00:00:00Z")
                    .put("validoAl", "9999-12-31T23:59:59Z");
        }
        publisher.publishEvent(new MQTTPublisher.Evento(gameTopic(game.localeId(), game.gameId(), "contenuti"),
                payload.toString(), true, null));
        publishedContents.put(game.gameId(), content);
    }

    // --- Supporto --------------------------------------------------------------------------------

    private void markOfflineIfSilent(EdgeDevice edge) throws SQLException {
        boolean active = HEARTBEAT_STATES.contains(edge.getStato());
        boolean silent = edge.getUltimaConnessione() == null
                || edge.getUltimaConnessione().plus(heartbeatTimeout).isBefore(Instant.now());
        if (active && silent) {
            edge.setStato(OFFLINE);
            edgeDAO.update(edge);
        }
    }

    /** Edge registrato, non revocato e del locale del topic; altrimenti il messaggio viene ignorato. */
    private Optional<EdgeDevice> registeredEdge(long edgeId, long localeId) throws SQLException {
        Optional<EdgeDevice> edge = edgeDAO.findById(edgeId)
                .filter(e -> !REVOCATO.equals(e.getStato()) && e.getLocaleId() == localeId);
        if (edge.isEmpty()) {
            LOG.warn("Messaggio ignorato: edge {} non registrato, revocato o di un altro locale", edgeId);
        }
        return edge;
    }

    private ObjectNode ackElement(String key, String esito, String motivo, Long idAssegnato) {
        ObjectNode element = mapper.createObjectNode().put("idempotencyKey", key).put("esito", esito);
        if (motivo != null) {
            element.put("motivo", motivo);
        }
        if (idAssegnato != null) {
            element.put("idAssegnato", idAssegnato);
        }
        return element;
    }

    /** Conferma di ricezione sul topic {@code conferme} dell'edge (UC-37). */
    private void publishAck(long localeId, long edgeId, List<ObjectNode> elements) {
        if (elements.isEmpty()) {
            return;
        }
        ObjectNode payload = mapper.createObjectNode().put("edgeId", edgeId).put("timestamp", Instant.now().toString());
        ArrayNode items = payload.putArray("elementi");
        elements.forEach(items::add);
        publisher.publish("connectedgames/locali/" + localeId + "/edge/" + edgeId + "/conferme", payload.toString());
    }

    private void publishQuietly(MQTTPublisher.Evento event) {
        try {
            publisher.publishEvent(event);
        } catch (RuntimeException e) {
            LOG.warn("Pubblicazione su {} non riuscita: {}", event.topic(), e.getMessage());
        }
    }

    private ObjectNode importBody(Partita match, List<EventoPartita> events) {
        ObjectNode body = mapper.createObjectNode();
        body.put("gameId", match.gameId());
        body.put("incontroId", match.incontroId());
        body.put("modalita", match.modalita());
        body.put("dataOra", match.dataOra() == null ? null : match.dataOra().toString());
        body.put("durata", match.durata());
        body.put("stato", match.stato());
        body.put("regolamentoVersione", match.regolamentoVersione());
        ArrayNode participants = body.putArray("partecipanti");
        if (match.partecipanti() != null) {
            for (Partecipante participant : match.partecipanti()) {
                ObjectNode item = participants.addObject();
                item.put("participantId", participant.participantId());
                ArrayNode players = item.putArray("playerIds");
                if (participant.playerIds() != null) {
                    participant.playerIds().forEach(players::add);
                }
            }
        }
        ArrayNode items = body.putArray("events");
        events.forEach(event -> items.add(eventBody(event)));
        return body;
    }

    private ObjectNode eventBody(EventoPartita event) {
        return mapper.createObjectNode()
                .put("timestamp", event.timestamp() == null ? null : event.timestamp().toString())
                .put("sequenceNumber", event.sequenceNumber())
                .put("tipo", event.tipo())
                .put("valore", event.valore());
    }

    /** Versione predefinita del regolamento indicata nella configurazione del gioco (es. "v2" o "2"). */
    private Integer preferredRegulation(String configuration) {
        if (configuration == null) {
            return null;
        }
        try {
            String value = mapper.readTree(configuration).path("regolamentoPredefinito").asText("");
            return value.isBlank() ? null : Integer.valueOf(value.replaceFirst("^[vV]", ""));
        } catch (JsonProcessingException | NumberFormatException e) {
            return null;
        }
    }

    private static String contentFormat(String content) {
        String lower = content.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".gif")) {
            return "image/gif";
        }
        if (lower.endsWith(".mp4")) {
            return "video/mp4";
        }
        return lower.endsWith(".webm") ? "video/webm" : "text/plain";
    }

    /** Versione calcolata dal contenuto: cambia solo se cambia la configurazione. */
    private static String version(ObjectNode content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content.toString().getBytes(StandardCharsets.UTF_8));
            return "v" + HexFormat.of().formatHex(digest).substring(0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 non disponibile", e);
        }
    }

    /** Credenziale del dispositivo: JWT firmato con la chiave condivisa, claim {@code edgeId}. */
    private String credential(long edgeId, Instant expiry) {
        return JWT.create()
                .withIssuer(EDGE_ISSUER)
                .withSubject("edge-" + edgeId)
                .withClaim("edgeId", edgeId)
                .withIssuedAt(Instant.now())
                .withExpiresAt(expiry)
                .sign(algorithm);
    }

    private static String edgeTopic(EdgeDevice edge, String suffix) {
        return "connectedgames/locali/" + edge.getLocaleId() + "/edge/" + edge.getIdEdge() + "/" + suffix;
    }

    private static String gameTopic(long localeId, long gameId, String suffix) {
        return "connectedgames/locali/" + localeId + "/giochi/" + gameId + "/" + suffix;
    }
}
