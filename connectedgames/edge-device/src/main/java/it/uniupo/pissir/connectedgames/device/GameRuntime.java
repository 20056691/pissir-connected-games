package it.uniupo.pissir.connectedgames.device;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Stato locale di un gioco coordinato dall'edge: specifiche ricevute con la configurazione
 * (sensori, attuatori, regolamenti), stato operativo e partita in corso.
 *
 * <p>Il punteggio ufficiale lo calcola il Match Service dagli eventi; qui viene calcolato con le
 * stesse regole del regolamento congelato per aggiornare il display e riconoscere la condizione di
 * fine (UC-21, UC-22), che il server non valuta da solo.
 */
public class GameRuntime {

    /** Sensore installato sul gioco. */
    public record Sensor(long id, String tipo, boolean obbligatorio, boolean emulato) {
    }

    /** Contendente della partita, nell'ordine delle postazioni (1, 2, ...). */
    public record Contender(Long participantId, String tipo) {
        String displayName() {
            if (participantId == null || "OSPITE".equals(tipo)) {
                return "Ospite";
            }
            return ("SQUADRA".equals(tipo) ? "Squadra " : "Giocatore ") + participantId;
        }
    }

    /** Regola evento-effetto del regolamento. */
    record Rule(String evento, int delta, boolean toOpponents) {
    }

    /** Regolamento interpretato: punteggio iniziale, regole, condizioni di fine e spareggio. */
    record Rules(int initialScore, List<Rule> rules, Integer targetScore, Integer shotsPerPlayer, String tieBreak) {
        static final Rules NONE = new Rules(0, List.of(), null, null, null);
    }

    /** Evento accettato: pronto per essere inviato al server. */
    public record AcceptedEvent(long matchId, long sensorId, int sequenceNumber, Instant timestamp, String tipo,
                                String valore, boolean conteggiato, String motivoNonConteggiato) {
    }

    /** Esito della lettura di un sensore: evento accettato oppure scartato con il motivo. */
    public record Reading(AcceptedEvent event, String discardReason) {
        static Reading discarded(String reason) {
            return new Reading(null, reason);
        }
    }

    /** Partita in corso sul gioco. */
    public static final class Match {
        final long matchId;
        final String regolamentoVersione;
        final Long incontroId;
        final Rules rules;
        final List<Contender> contenders;
        final int[] scores;
        final int[] shots;
        final List<Integer> scorers = new ArrayList<>();
        final Instant startedAt = Instant.now();
        int sequence;
        boolean suspended;
        /** Condizione di fine raggiunta: l'acquisizione è bloccata, si attende l'invio del risultato. */
        String endCondition;
        Instant endedAt;

        Match(long matchId, String regolamentoVersione, Long incontroId, Rules rules, List<Contender> contenders) {
            this.matchId = matchId;
            this.regolamentoVersione = regolamentoVersione;
            this.incontroId = incontroId;
            this.rules = rules;
            this.contenders = contenders;
            this.scores = new int[contenders.size()];
            this.shots = new int[contenders.size()];
            Arrays.fill(scores, rules.initialScore());
        }

        public long matchId() {
            return matchId;
        }

        public boolean ended() {
            return endCondition != null;
        }

        String result() {
            StringBuilder result = new StringBuilder();
            for (int i = 0; i < scores.length; i++) {
                result.append(i == 0 ? "" : "-").append(scores[i]);
            }
            return result.toString();
        }
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final long gameId;
    private String label;
    private String configuredState = "DISPONIBILE";
    private String state = "DISPONIBILE";
    private int numeroContendenti;
    private List<Sensor> sensors = List.of();
    private List<Long> displays = List.of();
    private Map<String, Rules> regulations = Map.of();
    private Match match;
    /** Vista ESITO dell'ultima partita, mostrata fino all'avvio della successiva. */
    private ObjectNode lastOutcome;
    /** Cambio di stato differito alla fine della partita (comando CAMBIA_STATO con partita in corso). */
    private String deferredState;
    private String deferredCommandId;
    private final Map<Long, Long> lastCounter = new HashMap<>();
    private final Map<Long, Instant> lastAccepted = new HashMap<>();

    public GameRuntime(long gameId) {
        this.gameId = gameId;
    }

    // --- Configurazione --------------------------------------------------------------------------

    /** Applica le specifiche del gioco ricevute con la configurazione (schema GiocoConfigurato). */
    public void applyConfiguration(JsonNode game) {
        label = game.path("label").asText(game.path("nome").asText("Gioco " + gameId));
        numeroContendenti = game.path("numeroContendenti").asInt(2);
        String newState = game.path("stato").asText("DISPONIBILE");
        if (!newState.equals(configuredState) && match == null) {
            state = newState;
        }
        configuredState = newState;
        List<Sensor> newSensors = new ArrayList<>();
        for (JsonNode sensor : game.path("sensori")) {
            newSensors.add(new Sensor(sensor.path("idSensore").asLong(), sensor.path("tipo").asText(),
                    sensor.path("obbligatorio").asBoolean(), sensor.path("emulato").asBoolean()));
        }
        sensors = List.copyOf(newSensors);
        List<Long> newDisplays = new ArrayList<>();
        for (JsonNode actuator : game.path("attuatori")) {
            newDisplays.add(actuator.path("idAttuatore").asLong());
        }
        displays = List.copyOf(newDisplays);
        Map<String, Rules> newRegulations = new LinkedHashMap<>();
        for (JsonNode regulation : game.path("regolamenti")) {
            newRegulations.put(regulation.path("versione").asText(), parseRules(regulation.path("contenuto").asText("")));
        }
        regulations = newRegulations;
    }

    // --- Ciclo di vita della partita -----------------------------------------------------------

    /** AVVIA_PARTITA: azzera il tabellone con i contendenti e il regolamento congelato dal server. */
    public void start(JsonNode command) {
        long matchId = command.path("matchId").asLong();
        if (match != null && match.matchId == matchId) {
            return;
        }
        List<Contender> contenders = new ArrayList<>();
        for (JsonNode contender : command.path("contendenti")) {
            Long id = contender.hasNonNull("participantId") ? contender.get("participantId").asLong() : null;
            contenders.add(new Contender(id, contender.path("tipo").asText("GIOCATORE")));
        }
        String version = command.path("regolamentoVersione").asText(null);
        Rules rules = Optional.ofNullable(version).map(regulations::get).orElse(Rules.NONE);
        Long incontroId = command.hasNonNull("incontroId") ? command.get("incontroId").asLong() : null;
        match = new Match(matchId, version, incontroId, rules, contenders);
        lastOutcome = null;
        state = "OCCUPATO";
    }

    public boolean suspend(long matchId) {
        if (!isCurrent(matchId)) {
            return false;
        }
        match.suspended = true;
        return true;
    }

    public boolean resume(long matchId) {
        if (!isCurrent(matchId)) {
            return false;
        }
        match.suspended = false;
        return true;
    }

    /** CORREGGI_PUNTEGGIO: i punteggi arrivano nell'ordine delle postazioni. */
    public boolean correct(long matchId, JsonNode punteggi) {
        if (!isCurrent(matchId)) {
            return false;
        }
        int i = 0;
        for (JsonNode score : punteggi) {
            if (i < match.scores.length) {
                match.scores[i++] = score.path("punteggio").asInt();
            }
        }
        return true;
    }

    /**
     * Chiude la partita locale (fine raggiunta, TERMINA_PARTITA o ANNULLA_PARTITA) e rende di nuovo
     * disponibile il gioco, oppure applica il cambio di stato differito. Restituisce la partita chiusa.
     */
    public Optional<Match> close(long matchId, boolean cancelled) {
        if (!isCurrent(matchId)) {
            return Optional.empty();
        }
        Match closed = match;
        if (closed.endedAt == null) {
            closed.endedAt = Instant.now();
        }
        lastOutcome = cancelled ? null : outcomeView(closed);
        match = null;
        state = deferredState != null ? deferredState : configuredState;
        deferredState = null;
        return Optional.of(closed);
    }

    /** CAMBIA_STATO: con una partita in corso il cambio viene differito alla sua fine. */
    public boolean changeState(String newState, String commandId) {
        if (match != null) {
            deferredState = newState;
            deferredCommandId = commandId;
            return false;
        }
        state = newState;
        configuredState = newState;
        lastOutcome = null;
        return true;
    }

    /** Comando del cambio di stato differito appena applicato, da confermare come ESEGUITO. */
    public Optional<String> takeAppliedDeferredCommand() {
        if (match != null || deferredCommandId == null) {
            return Optional.empty();
        }
        String id = deferredCommandId;
        deferredCommandId = null;
        return Optional.of(id);
    }

    // --- Letture dei sensori (UC-20) -------------------------------------------------------------

    /**
     * Elabora una lettura grezza del sensore: scarta duplicati e rimbalzi, traduce la postazione del
     * gioco (A, B, ... o PORTA_A) nella postazione numerica, assegna numero di sequenza e istante e
     * aggiorna il punteggio locale.
     */
    public Reading accept(long sensorId, JsonNode reading, long debounceMs) {
        Optional<Sensor> sensor = sensors.stream().filter(s -> s.id() == sensorId).findFirst();
        if (sensor.isEmpty()) {
            return Reading.discarded("sensore " + sensorId + " non installato sul gioco");
        }
        long counter = reading.path("contatore").asLong(-1);
        Long previous = lastCounter.get(sensorId);
        if (counter >= 0 && previous != null && counter <= previous) {
            return Reading.discarded("duplicato (contatore " + counter + ")");
        }
        if (counter >= 0) {
            lastCounter.put(sensorId, counter);
        }
        Instant now = Instant.now();
        Instant last = lastAccepted.get(sensorId);
        if (last != null && Duration.between(last, now).toMillis() < debounceMs) {
            return Reading.discarded("sotto la soglia di antirimbalzo di " + debounceMs + " ms");
        }
        if (match == null) {
            return Reading.discarded("nessuna partita in corso");
        }
        if (match.ended()) {
            return Reading.discarded("partita conclusa, acquisizione bloccata");
        }
        int station = station(reading.path("valore").asText(null), match.contenders.size());
        if (station < 1) {
            return Reading.discarded("postazione non valida: " + reading.path("valore").asText());
        }
        lastAccepted.put(sensorId, now);
        String tipo = reading.path("tipo").asText(sensor.get().tipo());
        boolean counted = !match.suspended;
        if (counted) {
            apply(tipo, station);
        }
        match.sequence++;
        return new Reading(new AcceptedEvent(match.matchId, sensorId, match.sequence, now, tipo,
                String.valueOf(station), counted, counted ? null : "PARTITA_SOSPESA"), null);
    }

    private void apply(String tipo, int station) {
        int index = station - 1;
        match.shots[index]++;
        for (Rule rule : match.rules.rules()) {
            if (!rule.evento().equals(tipo)) {
                continue;
            }
            for (int i = 0; i < match.scores.length; i++) {
                if (rule.toOpponents() ? i != index : i == index) {
                    match.scores[i] += rule.delta();
                    if (rule.delta() > 0) {
                        match.scorers.add(i);
                    }
                }
            }
        }
        Rules rules = match.rules;
        if (rules.targetScore() != null) {
            for (int score : match.scores) {
                if (score >= rules.targetScore()) {
                    match.endCondition = "Raggiunti " + rules.targetScore() + " punti.";
                    match.endedAt = Instant.now();
                    return;
                }
            }
        }
        if (rules.shotsPerPlayer() != null && Arrays.stream(match.shots).allMatch(s -> s >= rules.shotsPerPlayer())) {
            match.endCondition = "Completati " + rules.shotsPerPlayer() + " tiri per giocatore.";
            match.endedAt = Instant.now();
        }
    }

    /** "1", "A", "PORTA_A" → 1; restituisce -1 se il valore non indica una postazione della partita. */
    static int station(String value, int contenders) {
        if (value == null || value.isBlank()) {
            return -1;
        }
        String v = value.trim().toUpperCase(Locale.ROOT);
        v = v.substring(v.lastIndexOf('_') + 1);
        int station;
        if (v.chars().allMatch(Character::isDigit)) {
            station = Integer.parseInt(v);
        } else if (v.length() == 1 && Character.isLetter(v.charAt(0))) {
            station = v.charAt(0) - 'A' + 1;
        } else {
            return -1;
        }
        return station >= 1 && station <= contenders ? station : -1;
    }

    // --- Risultato e viste -----------------------------------------------------------------------

    /** Esiti per postazione (VITTORIA/SCONFITTA/PAREGGIO) con la regola di spareggio del regolamento. */
    static String[] outcomes(Match m) {
        int n = m.scores.length;
        String[] outcomes = new String[n];
        int max = Arrays.stream(m.scores).max().orElse(0);
        List<Integer> best = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (m.scores[i] == max) {
                best.add(i);
            }
        }
        Integer winner = best.size() == 1 ? best.get(0) : null;
        if (winner == null && m.rules.tieBreak() != null) {
            List<Integer> tied = m.scorers.stream().filter(best::contains).toList();
            if (!tied.isEmpty()) {
                winner = "ULTIMO_A_SEGNARE".equals(m.rules.tieBreak()) ? tied.get(tied.size() - 1) : tied.get(0);
            }
        }
        for (int i = 0; i < n; i++) {
            if (winner != null) {
                outcomes[i] = i == winner ? "VITTORIA" : "SCONFITTA";
            } else {
                outcomes[i] = best.contains(i) ? "PAREGGIO" : "SCONFITTA";
            }
        }
        return outcomes;
    }

    /** Vero se i punteggi più alti sono pari e la vittoria è stata decisa dalla regola di spareggio. */
    static boolean tieBreakApplied(Match m) {
        int max = Arrays.stream(m.scores).max().orElse(0);
        return Arrays.stream(m.scores).filter(s -> s == max).count() > 1
                && Arrays.asList(outcomes(m)).contains("VITTORIA");
    }

    /** Messaggio {@code risultato} per il server (schema RisultatoPartita). */
    public ObjectNode resultMessage(Match m, long edgeId) {
        ObjectNode result = MAPPER.createObjectNode();
        result.put("idempotencyKey", edgeId + ":" + m.matchId + ":risultato");
        result.put("matchId", m.matchId);
        result.put("gameId", gameId);
        result.put("edgeId", edgeId);
        result.put("dataOra", m.startedAt.toString());
        result.put("durata", Duration.between(m.startedAt, m.endedAt).toSeconds());
        result.put("risultato", m.result());
        ArrayNode esiti = result.putArray("esiti");
        String[] outcomes = outcomes(m);
        for (int i = 0; i < m.contenders.size(); i++) {
            ObjectNode esito = esiti.addObject();
            Contender c = m.contenders.get(i);
            if (c.participantId() != null) {
                esito.put("participantId", c.participantId());
            } else {
                esito.put("participantId", String.valueOf(i + 1));
            }
            esito.put("punteggio", m.scores[i]);
            esito.put("esito", outcomes[i]);
            esito.put("posizione", position(m, i, outcomes));
        }
        result.put("spareggioApplicato", tieBreakApplied(m));
        result.put("chiusura", "AUTOMATICA");
        result.put("condizioneFine", m.endCondition);
        result.put("regolamentoVersione", m.regolamentoVersione);
        result.put("modalitaAutonoma", false);
        result.put("terminataIl", m.endedAt.toString());
        return result;
    }

    private static int position(Match m, int index, String[] outcomes) {
        int position = 1;
        for (int i = 0; i < m.scores.length; i++) {
            boolean better = m.scores[i] > m.scores[index]
                    || (m.scores[i] == m.scores[index] && "VITTORIA".equals(outcomes[i]) && i != index);
            if (better) {
                position++;
            }
        }
        return position;
    }

    /** Vista del display (asyncapi-edge-campo.yaml): TABELLONE, ESITO, AVVISO o ATTESA. */
    public ObjectNode displayView() {
        String now = Instant.now().toString();
        ObjectNode view = MAPPER.createObjectNode();
        if (match != null) {
            view.put("tipoVista", "TABELLONE");
            view.put("gameId", gameId);
            view.put("matchId", match.matchId);
            view.put("stato", match.suspended ? "SOSPESA" : "IN_CORSO");
            view.set("punteggi", scoreboard(match, null));
            ObjectNode clock = view.putObject("cronometro");
            clock.put("inCorso", !match.suspended && !match.ended());
            clock.put("tempoTrascorsoSecondi", Duration.between(match.startedAt, Instant.now()).toSeconds());
            clock.put("riferitoA", now);
            view.put("modalitaAutonoma", false);
        } else if (lastOutcome != null) {
            return lastOutcome.deepCopy().put("aggiornatoIl", now);
        } else if (!"DISPONIBILE".equals(state)) {
            view.put("tipoVista", "AVVISO");
            view.put("gameId", gameId);
            view.put("motivo", state);
        } else {
            view.put("tipoVista", "ATTESA");
            view.put("gameId", gameId);
            view.putArray("contenuti");
            view.put("modalitaAutonoma", false);
        }
        view.put("aggiornatoIl", now);
        return view;
    }

    private ObjectNode outcomeView(Match m) {
        ObjectNode view = MAPPER.createObjectNode();
        view.put("tipoVista", "ESITO");
        view.put("gameId", gameId);
        view.put("matchId", m.matchId);
        view.put("risultato", m.result());
        view.set("esiti", scoreboard(m, outcomes(m)));
        view.put("spareggioApplicato", tieBreakApplied(m));
        return view;
    }

    private static ArrayNode scoreboard(Match m, String[] outcomes) {
        ArrayNode rows = MAPPER.createArrayNode();
        for (int i = 0; i < m.contenders.size(); i++) {
            ObjectNode row = rows.addObject();
            row.put("postazione", String.valueOf((char) ('A' + i)));
            row.put("nome", m.contenders.get(i).displayName());
            row.put("punteggio", m.scores[i]);
            if (outcomes != null) {
                row.put("esito", outcomes[i]);
            }
        }
        return rows;
    }

    /**
     * Vista dell'interfaccia locale (schema VistaInterfaccia), con in più l'elenco dei sensori
     * ({@code sensori}) che l'emulatore dei dispositivi di campo usa per sapere cosa emulare.
     */
    public ObjectNode interfaceView() {
        ObjectNode view = MAPPER.createObjectNode();
        view.put("gameId", gameId);
        view.put("label", label);
        view.put("fase", match != null ? "PARTITA_IN_CORSO" : "DISPONIBILE".equals(state) ? "ATTESA" : "NON_DISPONIBILE");
        view.put("numeroContendenti", numeroContendenti);
        if (match != null) {
            view.put("matchId", match.matchId);
        }
        ArrayNode list = view.putArray("sensori");
        for (Sensor sensor : sensors) {
            list.addObject().put("idSensore", sensor.id()).put("tipo", sensor.tipo()).put("obbligatorio", sensor.obbligatorio());
        }
        view.put("aggiornatoIl", Instant.now().toString());
        return view;
    }

    // --- Accesso --------------------------------------------------------------------------------

    public long gameId() {
        return gameId;
    }

    public String label() {
        return label;
    }

    public String state() {
        return state;
    }

    public List<Long> displays() {
        return displays;
    }

    public Optional<Match> match() {
        return Optional.ofNullable(match);
    }

    private boolean isCurrent(long matchId) {
        return match != null && match.matchId == matchId;
    }

    /** Interpreta il regolamento (stringa JSON); le regole con {@code condizione} non sono interpretate, come nel Match Service. */
    static Rules parseRules(String content) {
        if (content == null || content.isBlank()) {
            return Rules.NONE;
        }
        try {
            JsonNode node = MAPPER.readTree(content);
            List<Rule> rules = new ArrayList<>();
            for (JsonNode rule : node.path("regole")) {
                if (rule.hasNonNull("condizione")) {
                    continue;
                }
                rules.add(new Rule(rule.path("evento").asText(), rule.path("delta").asInt(),
                        "AVVERSARIO".equals(rule.path("destinatario").asText("STESSO"))));
            }
            JsonNode end = node.path("fine");
            Integer target = end.hasNonNull("punteggio") ? end.get("punteggio").asInt() : null;
            Integer shots = end.hasNonNull("tiriPerGiocatore") ? end.get("tiriPerGiocatore").asInt() : null;
            String tieBreak = node.hasNonNull("spareggio") ? node.get("spareggio").asText() : null;
            return new Rules(node.path("punteggioIniziale").asInt(0), List.copyOf(rules), target, shots, tieBreak);
        } catch (JsonProcessingException e) {
            return Rules.NONE;
        }
    }
}
