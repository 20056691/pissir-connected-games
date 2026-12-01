package it.uniupo.pissir.connectedgames.device;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import it.uniupo.pissir.connectedgames.device.GameRuntime.AcceptedEvent;
import it.uniupo.pissir.connectedgames.device.GameRuntime.Match;
import it.uniupo.pissir.connectedgames.device.GameRuntime.Reading;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Applicazione del dispositivo edge: è l'unico ponte fra il broker locale dei dispositivi di campo
 * (asyncapi-edge-campo.yaml) e il broker centrale (asyncapi-server-edge.yaml), dove esegue le
 * operazioni speculari a quelle dell'Edge Service.
 *
 * <p>Tutti i metodi pubblici vengono chiamati da un solo thread (l'executor dei {@link MqttLink}),
 * quindi lo stato non ha bisogno di sincronizzazione.
 *
 * <p>Non implementati: modalità autonoma e sincronizzazione offline ({@code POST /edges/{id}/sync}),
 * identificazione e avvio dal gioco, tabellone {@code live}, uso della credenziale rinnovata.
 */
public class EdgeDevice {

    private static final Logger LOG = LoggerFactory.getLogger(EdgeDevice.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern COMMAND_TOPIC = Pattern.compile("^connectedgames/locali/\\d+/giochi/(\\d+)/comandi$");
    private static final Pattern SENSOR_TOPIC = Pattern.compile("^connectedgames/giochi/(\\d+)/sensori/(\\d+)/(eventi|stato)$");
    private static final Set<String> SETTABLE_STATES = Set.of("DISPONIBILE", "MANUTENZIONE", "FUORI_SERVIZIO", "DISMESSO");
    private static final int QUEUE_CAPACITY_DEFAULT = 50000;

    private final long edgeId;
    private final long localeId;
    private final String localeBase;
    private final String edgeBase;
    private final PendingQueue pending = new PendingQueue(Duration.ofSeconds(10));
    private final Map<Long, GameRuntime> games = new LinkedHashMap<>();
    private MqttLink central;
    private MqttLink local;

    private String configurationVersion;
    private int heartbeatSeconds = 30;
    private long debounceMs = 250;
    private int queueCapacity = QUEUE_CAPACITY_DEFAULT;
    private Instant lastHeartbeat = Instant.EPOCH;

    public EdgeDevice(long edgeId, long localeId) {
        this.edgeId = edgeId;
        this.localeId = localeId;
        this.localeBase = "connectedgames/locali/" + localeId;
        this.edgeBase = localeBase + "/edge/" + edgeId;
    }

    public void attach(MqttLink central, MqttLink local) {
        this.central = central;
        this.local = local;
    }

    // --- Topic e Last Will ------------------------------------------------------------------------

    public List<String> centralTopics() {
        return List.of(edgeBase + "/configurazione", edgeBase + "/conferme", edgeBase + "/credenziali",
                localeBase + "/giochi/+/comandi");
    }

    public static List<String> localTopics() {
        return List.of("connectedgames/giochi/+/sensori/+/eventi", "connectedgames/giochi/+/sensori/+/stato");
    }

    public MqttLink.Will will() {
        return new MqttLink.Will(edgeBase + "/presenza", presence("OFFLINE", false).toString());
    }

    // --- Collegamento al broker centrale ----------------------------------------------------------

    /** Alla connessione (e a ogni riconnessione): presenza ONLINE e ritrasmissione della coda. */
    public void onCentralConnected() {
        central.publish(edgeBase + "/presenza", presence("ONLINE", true).toString(), true);
        resend(true);
        sendHeartbeat();
    }

    /** Chiusura ordinata: con DISCONNECT il broker non pubblica il Last Will, quindi l'assenza la pubblica l'edge. */
    public void shutdown() {
        central.publish(edgeBase + "/presenza", presence("OFFLINE", true).toString(), true);
    }

    public void onCentralMessage(String topic, String payload) {
        JsonNode message = parse(topic, payload);
        if (message == null) {
            return;
        }
        if (topic.equals(edgeBase + "/configurazione")) {
            applyConfiguration(message);
        } else if (topic.equals(edgeBase + "/conferme")) {
            handleAcks(message);
        } else if (topic.equals(edgeBase + "/credenziali")) {
            if ("REVOCA".equals(message.path("tipo").asText())) {
                LOG.warn("Credenziali dell'edge revocate: {}", message.path("motivo").asText());
            } else {
                LOG.info("Nuova credenziale ricevuta, valida fino a {} (da usare al prossimo avvio come EDGE_CREDENTIAL)",
                        message.path("scadenza").asText());
            }
        } else {
            Matcher matcher = COMMAND_TOPIC.matcher(topic);
            if (matcher.matches()) {
                handleCommand(Long.parseLong(matcher.group(1)), message);
            }
        }
    }

    /** Configurazione retained (UC-07, UC-11, UC-13): giochi, regolamenti e parametri; poi la conferma. */
    private void applyConfiguration(JsonNode configuration) {
        String version = configuration.path("configurationVersion").asText();
        JsonNode parameters = configuration.path("parametri");
        heartbeatSeconds = Math.max(1, parameters.path("intervalloHeartbeatSecondi").asInt(heartbeatSeconds));
        debounceMs = parameters.path("sogliaAntirimbalzoMs").asLong(debounceMs);
        queueCapacity = parameters.path("capacitaCoda").asInt(queueCapacity);

        Set<Long> configured = new HashSet<>();
        for (JsonNode game : configuration.path("giochi")) {
            long gameId = game.path("gameId").asLong();
            configured.add(gameId);
            games.computeIfAbsent(gameId, GameRuntime::new).applyConfiguration(game);
        }
        games.keySet().removeIf(gameId -> !configured.contains(gameId));
        configurationVersion = version;

        ObjectNode ack = MAPPER.createObjectNode()
                .put("edgeId", edgeId)
                .put("configurationVersion", version)
                .put("esito", "APPLICATA")
                .put("timestamp", Instant.now().toString());
        central.publish(edgeBase + "/configurazione/conferma", ack.toString(), false);
        LOG.info("Configurazione {} applicata: {}", version, games.values().stream()
                .map(g -> "gioco " + g.gameId() + " \"" + g.label() + "\" (" + g.state() + ")")
                .collect(Collectors.joining(", ")));
        games.values().forEach(this::publishViews);
    }

    // --- Comandi del server -----------------------------------------------------------------------

    /** Comandi inoltrati dall'Edge Service (UC-14, UC-19, UC-22, UC-24, UC-25); esito su {@code comandi/esito}. */
    private void handleCommand(long gameId, JsonNode command) {
        GameRuntime game = games.get(gameId);
        if (game == null) {
            return; // gioco di un altro edge dello stesso locale
        }
        String tipo = command.path("tipo").asText();
        String commandId = command.path("commandId").asText();
        long matchId = command.path("matchId").asLong();
        LOG.info("Comando {} per il gioco {}{}", tipo, gameId, matchId > 0 ? " (partita " + matchId + ")" : "");
        switch (tipo) {
            case "AVVIA_PARTITA" -> {
                game.match().filter(m -> m.matchId() != matchId).ifPresent(old -> game.close(old.matchId(), true));
                game.start(command);
                publishGameState(game, "PARTITA");
                reply(game, command, "ESEGUITO", null);
            }
            case "SOSPENDI_PARTITA" -> replyIf(game, command, game.suspend(matchId));
            case "RIPRENDI_PARTITA" -> replyIf(game, command, game.resume(matchId));
            case "CORREGGI_PUNTEGGIO" -> replyIf(game, command, game.correct(matchId, command.path("punteggi")));
            case "TERMINA_PARTITA", "ANNULLA_PARTITA" -> {
                Optional<Match> closed = game.close(matchId, "ANNULLA_PARTITA".equals(tipo));
                if (closed.isPresent()) {
                    afterClose(game);
                    reply(game, command, "ESEGUITO", null);
                } else {
                    reply(game, command, "ESEGUITO", "Partita già chiusa sull'edge.");
                }
            }
            case "CAMBIA_STATO" -> {
                String stato = command.path("stato").asText();
                if (!SETTABLE_STATES.contains(stato)) {
                    reply(game, command, "RIFIUTATO", "Stato non valido: " + stato + ".");
                } else if (game.changeState(stato, commandId)) {
                    publishGameState(game, "COMANDO");
                    reply(game, command, "ESEGUITO", null);
                } else {
                    reply(game, command, "DIFFERITO", "Partita in corso; transizione alla fine della partita.");
                }
            }
            default -> reply(game, command, "RIFIUTATO", "Comando non supportato: " + tipo + ".");
        }
        publishViews(game);
    }

    private void replyIf(GameRuntime game, JsonNode command, boolean done) {
        reply(game, command, done ? "ESEGUITO" : "RIFIUTATO", done ? null : "Partita non in corso sull'edge.");
    }

    private void reply(GameRuntime game, JsonNode command, String esito, String motivo) {
        reply(game.gameId(), command.path("commandId").asText(), command.path("tipo").asText(), esito, motivo);
    }

    private void reply(long gameId, String commandId, String tipo, String esito, String motivo) {
        ObjectNode reply = MAPPER.createObjectNode()
                .put("commandId", commandId)
                .put("tipo", tipo)
                .put("gameId", gameId)
                .put("esito", esito);
        if (motivo != null) {
            reply.put("motivo", motivo);
        }
        reply.put("timestamp", Instant.now().toString());
        central.publish(localeBase + "/giochi/" + gameId + "/comandi/esito", reply.toString(), false);
    }

    /** Dopo la chiusura di una partita: nuovo stato del gioco ed eventuale cambio di stato differito. */
    private void afterClose(GameRuntime game) {
        publishGameState(game, "PARTITA");
        game.takeAppliedDeferredCommand().ifPresent(commandId ->
                reply(game.gameId(), commandId, "CAMBIA_STATO", "ESEGUITO", null));
    }

    // --- Dispositivi di campo ---------------------------------------------------------------------

    public void onLocalMessage(String topic, String payload) {
        Matcher matcher = SENSOR_TOPIC.matcher(topic);
        if (!matcher.matches() || payload.isBlank()) {
            return;
        }
        JsonNode message = parse(topic, payload);
        if (message == null) {
            return;
        }
        long gameId = Long.parseLong(matcher.group(1));
        long sensorId = Long.parseLong(matcher.group(2));
        if ("stato".equals(matcher.group(3))) {
            LOG.info("Sensore {} del gioco {}: {}{}", sensorId, gameId, message.path("stato").asText(),
                    message.path("emulato").asBoolean() ? " (emulato)" : "");
            return;
        }
        GameRuntime game = games.get(gameId);
        if (game == null) {
            LOG.info("Lettura scartata: il gioco {} non è coordinato da questo edge", gameId);
            return;
        }
        Reading reading = game.accept(sensorId, message, debounceMs);
        if (reading.event() == null) {
            LOG.info("Lettura del sensore {} (gioco {}) scartata: {}", sensorId, gameId, reading.discardReason());
            return;
        }
        sendEvent(game, reading.event());
        publishViews(game);
        game.match().filter(Match::ended).ifPresent(m ->
                LOG.info("Partita {}: condizione di fine raggiunta ({}), invio del risultato appena confermati gli eventi",
                        m.matchId(), m.endCondition));
        tryFinish(game);
    }

    /** Evento di gioco verso il server (schema EventoGioco), accodato fino alla conferma. */
    private void sendEvent(GameRuntime game, AcceptedEvent event) {
        String key = edgeId + ":" + event.matchId() + ":" + event.sequenceNumber();
        ObjectNode message = MAPPER.createObjectNode()
                .put("idempotencyKey", key)
                .put("matchId", event.matchId())
                .put("edgeId", edgeId)
                .put("gameId", game.gameId())
                .put("sensorId", event.sensorId())
                .put("sequenceNumber", event.sequenceNumber())
                .put("timestamp", event.timestamp().toString())
                .put("tipo", event.tipo())
                .put("valore", event.valore())
                .put("conteggiato", event.conteggiato());
        if (event.motivoNonConteggiato() != null) {
            message.put("motivoNonConteggiato", event.motivoNonConteggiato());
        }
        message.put("configurationVersion", configurationVersion);
        String topic = matchTopic(game.gameId(), event.matchId(), "eventi");
        pending.add(key, topic, message.toString(), event.matchId());
        if (central.publish(topic, message.toString(), false)) {
            LOG.info("Partita {}: evento {} {} postazione {}{}", event.matchId(), event.sequenceNumber(), event.tipo(),
                    event.valore(), event.conteggiato() ? "" : " (non conteggiato: partita sospesa)");
        }
    }

    /**
     * Se la condizione di fine è raggiunta e tutti gli eventi della partita sono confermati, invia il
     * risultato (UC-22) e chiude la partita locale: così il server registra il termine dopo l'ultimo evento.
     */
    private void tryFinish(GameRuntime game) {
        Optional<Match> ended = game.match().filter(Match::ended);
        if (ended.isEmpty() || pending.hasItemsOf(ended.get().matchId())) {
            return;
        }
        Match match = ended.get();
        ObjectNode result = game.resultMessage(match, edgeId);
        String topic = matchTopic(game.gameId(), match.matchId(), "risultato");
        String key = result.path("idempotencyKey").asText();
        pending.add(key, topic, result.toString(), match.matchId());
        central.publish(topic, result.toString(), false);
        LOG.info("Partita {}: risultato {} inviato", match.matchId(), result.path("risultato").asText());
        game.close(match.matchId(), false);
        afterClose(game);
        publishViews(game);
    }

    // --- Conferme, heartbeat e ritrasmissione -----------------------------------------------------

    /** Conferme applicative del server (UC-37): REGISTRATO e DUPLICATO liberano la coda. */
    private void handleAcks(JsonNode ack) {
        for (JsonNode element : ack.path("elementi")) {
            String key = element.path("idempotencyKey").asText();
            String esito = element.path("esito").asText();
            if (pending.remove(key).isEmpty()) {
                continue;
            }
            if ("RIFIUTATO".equals(esito)) {
                // Per la demo l'elemento rifiutato non resta in coda: verrebbe ritrasmesso senza fine.
                LOG.warn("Elemento {} rifiutato dal server: {}", key, element.path("motivo").asText());
            } else {
                LOG.debug("Elemento {} confermato: {}", key, esito);
            }
        }
        games.values().forEach(this::tryFinish);
    }

    /** Chiamato ogni secondo: heartbeat, ritrasmissione degli elementi non confermati, chiusura delle partite finite. */
    public void tick() {
        if (Duration.between(lastHeartbeat, Instant.now()).toSeconds() >= heartbeatSeconds) {
            sendHeartbeat();
        }
        resend(false);
        games.values().forEach(this::tryFinish);
    }

    private void resend(boolean all) {
        if (central == null || !central.isConnected()) {
            return;
        }
        for (PendingQueue.Item item : pending.due(all)) {
            if (central.publish(item.topic(), item.payload(), false)) {
                pending.markSent(item.key());
                LOG.info("Ritrasmesso {} (in attesa di conferma)", item.key());
            }
        }
    }

    private void sendHeartbeat() {
        lastHeartbeat = Instant.now();
        ObjectNode heartbeat = MAPPER.createObjectNode()
                .put("edgeId", edgeId)
                .put("localeId", localeId)
                .put("timestamp", lastHeartbeat.toString())
                .put("stato", "ONLINE")
                .put("modalitaOffline", false);
        if (configurationVersion != null) {
            heartbeat.put("configurationVersion", configurationVersion);
        }
        ObjectNode queue = heartbeat.putObject("coda").put("elementiInAttesa", pending.size()).put("capacita", queueCapacity);
        pending.oldest().ifPresent(oldest -> queue.put("elementoPiuVecchio", oldest.toString()));
        ArrayNode list = heartbeat.putArray("giochi");
        for (GameRuntime game : games.values()) {
            ObjectNode item = list.addObject().put("gameId", game.gameId()).put("stato", game.state());
            game.match().ifPresent(m -> item.put("matchId", m.matchId()));
        }
        central.publish(edgeBase + "/heartbeat", heartbeat.toString(), 0, false, null);
    }

    // --- Pubblicazioni di supporto ----------------------------------------------------------------

    /** Stato operativo del gioco (retained): l'edge è la fonte di OCCUPATO e del ritorno a DISPONIBILE. */
    private void publishGameState(GameRuntime game, String origine) {
        ObjectNode state = MAPPER.createObjectNode()
                .put("gameId", game.gameId())
                .put("edgeId", edgeId)
                .put("stato", game.state());
        game.match().ifPresent(m -> state.put("matchId", m.matchId()));
        state.put("riservato", false)
                .put("origine", origine)
                .put("timestamp", Instant.now().toString());
        central.publish(localeBase + "/giochi/" + game.gameId() + "/stato", state.toString(), true);
    }

    /** Viste retained per il display e per l'interfaccia locale del gioco. */
    private void publishViews(GameRuntime game) {
        String base = "connectedgames/giochi/" + game.gameId();
        local.publish(base + "/interfaccia/vista", game.interfaceView().toString(), true);
        String display = game.displayView().toString();
        for (long actuatorId : game.displays()) {
            local.publish(base + "/attuatori/" + actuatorId + "/vista", display, true);
        }
    }

    private ObjectNode presence(String stato, boolean withTimestamp) {
        ObjectNode presence = MAPPER.createObjectNode().put("edgeId", edgeId).put("localeId", localeId).put("stato", stato);
        if (withTimestamp) {
            presence.put("timestamp", Instant.now().toString());
            if (configurationVersion != null) {
                presence.put("configurationVersion", configurationVersion);
            }
        }
        return presence;
    }

    private String matchTopic(long gameId, long matchId, String suffix) {
        return localeBase + "/giochi/" + gameId + "/partite/" + matchId + "/" + suffix;
    }

    private static JsonNode parse(String topic, String payload) {
        try {
            return MAPPER.readTree(payload);
        } catch (JsonProcessingException e) {
            LOG.warn("Messaggio non JSON su {}", topic);
            return null;
        }
    }
}
