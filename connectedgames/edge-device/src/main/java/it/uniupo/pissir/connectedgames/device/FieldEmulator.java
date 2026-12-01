package it.uniupo.pissir.connectedgames.device;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.eclipse.paho.mqttv5.common.MqttException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Emulatore software dei dispositivi di campo di un gioco (UC-09), da console, sul broker locale
 * dell'edge (asyncapi-edge-campo.yaml):
 * <ul>
 *   <li><b>sensori</b>: da tastiera pubblica le rilevazioni su {@code sensori/{sensorId}/eventi} con
 *       {@code emulato: true} e un {@code contatore} crescente, e lo stato su {@code sensori/{sensorId}/stato};</li>
 *   <li><b>display</b>: sottoscrive {@code attuatori/+/vista} e stampa tabellone ed esito.</li>
 * </ul>
 * I giochi e i loro sensori li legge dalla vista retained {@code interfaccia/vista} pubblicata dall'edge.
 *
 * <p>Variabili d'ambiente: {@code LOCAL_BROKER_URL} (predefinito {@code tcp://localhost:1884}),
 * {@code GAME_ID} (facoltativo: gioco da emulare, altrimenti il primo ricevuto).
 */
public final class FieldEmulator {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern VIEW_TOPIC =
            Pattern.compile("^connectedgames/giochi/(\\d+)/(interfaccia/vista|attuatori/\\d+/vista)$");
    private static final String HELP = """
            Comandi:
              a | b         rilevazione del primo sensore per la postazione A o B
                            (biliardino: goal nella porta A o B, il punto va all'avversario)
              <n> a|b       rilevazione del sensore n dell'elenco (es. "2 a" per il secondo sensore)
              g <gameId>    emula i sensori di un altro gioco
              l             elenco dei giochi e dei sensori
              q             esci""";

    private final Map<Long, JsonNode> interfaces = new TreeMap<>();
    private final MqttLink link;
    private Long selected;
    private long counter = System.currentTimeMillis();

    private FieldEmulator(String brokerUrl, Long gameId, ExecutorService executor) throws MqttException {
        this.selected = gameId;
        this.link = new MqttLink("locale", brokerUrl, "emulatore-campo-" + UUID.randomUUID().toString().substring(0, 8),
                executor, this::onMessage, null);
    }

    public static void main(String[] args) throws MqttException, IOException {
        System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
        String brokerUrl = System.getenv().getOrDefault("LOCAL_BROKER_URL", "tcp://localhost:1884");
        String game = System.getenv("GAME_ID");
        Long gameId = game == null || game.isBlank() ? null : Long.valueOf(game.trim());

        ExecutorService executor = Executors.newSingleThreadExecutor();
        FieldEmulator emulator = new FieldEmulator(brokerUrl, gameId, executor);
        emulator.link.connect(null, null, null,
                List.of("connectedgames/giochi/+/interfaccia/vista", "connectedgames/giochi/+/attuatori/+/vista"));
        System.out.println("Emulatore dei dispositivi di campo collegato a " + brokerUrl + ".");
        System.out.println("In attesa dei giochi pubblicati dall'edge (deve essere avviato e configurato).");
        System.out.println(HELP);

        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = in.readLine()) != null) {
            String command = line.trim().toLowerCase(Locale.ROOT);
            if (command.equals("q")) {
                break;
            }
            executor.execute(() -> emulator.handle(command));
        }
        executor.execute(() -> emulator.setSensors(emulator.selected, "OFFLINE"));
        executor.shutdown();
        try {
            executor.awaitTermination(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        emulator.link.close();
    }

    // --- Viste pubblicate dall'edge ---------------------------------------------------------------

    private void onMessage(String topic, String payload) {
        Matcher matcher = VIEW_TOPIC.matcher(topic);
        if (!matcher.matches() || payload.isBlank()) {
            return;
        }
        JsonNode view;
        try {
            view = MAPPER.readTree(payload);
        } catch (JsonProcessingException e) {
            return;
        }
        long gameId = Long.parseLong(matcher.group(1));
        if (matcher.group(2).startsWith("interfaccia")) {
            boolean known = interfaces.containsKey(gameId);
            interfaces.put(gameId, view);
            if (!known) {
                System.out.println("Gioco " + gameId + " \"" + view.path("label").asText() + "\": sensori " + sensorsOf(gameId));
            }
            if (selected == null) {
                select(gameId);
            } else if (selected == gameId && !known) {
                setSensors(gameId, "ONLINE");
            }
        } else if (selected != null && selected == gameId) {
            System.out.println(render(view));
        }
    }

    private static String render(JsonNode view) {
        String game = "[gioco " + view.path("gameId").asText();
        switch (view.path("tipoVista").asText()) {
            case "TABELLONE" -> {
                return game + " · partita " + view.path("matchId").asText() + " · " + view.path("stato").asText() + "]  "
                        + rows(view.path("punteggi"));
            }
            case "ESITO" -> {
                return game + " · partita " + view.path("matchId").asText() + " · FINITA " + view.path("risultato").asText()
                        + "]  " + rows(view.path("esiti"));
            }
            case "AVVISO" -> {
                return game + "]  gioco non disponibile: " + view.path("motivo").asText();
            }
            default -> {
                return game + "]  in attesa di una partita (avviala dalla web-app)";
            }
        }
    }

    private static String rows(JsonNode rows) {
        List<String> parts = new ArrayList<>();
        for (JsonNode row : rows) {
            parts.add(row.path("postazione").asText() + " " + row.path("nome").asText() + ": " + row.path("punteggio").asInt()
                    + (row.hasNonNull("esito") ? " " + row.get("esito").asText() : ""));
        }
        return String.join("  |  ", parts);
    }

    // --- Comandi da tastiera ----------------------------------------------------------------------

    private void handle(String command) {
        if (command.isEmpty()) {
            return;
        }
        if (command.equals("l") || command.equals("?")) {
            interfaces.keySet().forEach(id -> System.out.println("Gioco " + id + " \"" + interfaces.get(id).path("label").asText()
                    + "\"" + (id.equals(selected) ? " (selezionato)" : "") + ": sensori " + sensorsOf(id)));
            System.out.println(HELP);
            return;
        }
        if (command.startsWith("g ")) {
            String id = command.substring(2).trim();
            if (id.matches("\\d+") && interfaces.containsKey(Long.valueOf(id))) {
                setSensors(selected, "OFFLINE");
                select(Long.parseLong(id));
            } else {
                System.out.println("Gioco " + id + " non pubblicato dall'edge.");
            }
            return;
        }
        Matcher matcher = Pattern.compile("^(?:(\\d+)\\s+)?([a-z])$").matcher(command);
        if (!matcher.matches()) {
            System.out.println("Comando non riconosciuto. " + HELP);
            return;
        }
        List<JsonNode> sensors = sensors(selected);
        int index = matcher.group(1) == null ? 1 : Integer.parseInt(matcher.group(1));
        if (sensors.isEmpty() || index < 1 || index > sensors.size()) {
            System.out.println("Sensore " + index + " inesistente per il gioco " + selected + ".");
            return;
        }
        JsonNode sensor = sensors.get(index - 1);
        String station = matcher.group(2).toUpperCase(Locale.ROOT);
        String tipo = sensor.path("tipo").asText();
        ObjectNode reading = MAPPER.createObjectNode()
                .put("sensorId", sensor.path("idSensore").asLong())
                .put("gameId", selected)
                .put("tipo", tipo)
                .put("valore", "GOAL".equals(tipo) ? "PORTA_" + station : station)
                .put("rilevatoIl", Instant.now().toString())
                .put("contatore", ++counter)
                .put("emulato", true);
        link.publish("connectedgames/giochi/" + selected + "/sensori/" + sensor.path("idSensore").asLong() + "/eventi",
                reading.toString(), false);
        System.out.println("-> sensore " + sensor.path("idSensore").asLong() + " " + tipo + " " + reading.path("valore").asText());
    }

    private void select(long gameId) {
        selected = gameId;
        System.out.println("Emulo i dispositivi del gioco " + gameId + " \"" + interfaces.get(gameId).path("label").asText() + "\".");
        setSensors(gameId, "ONLINE");
    }

    /** Stato dei sensori emulati (retained); OFFLINE all'uscita o al cambio di gioco. */
    private void setSensors(Long gameId, String stato) {
        if (gameId == null) {
            return;
        }
        for (JsonNode sensor : sensors(gameId)) {
            long id = sensor.path("idSensore").asLong();
            ObjectNode state = MAPPER.createObjectNode()
                    .put("dispositivoId", id)
                    .put("tipoDispositivo", "SENSORE")
                    .put("gameId", gameId)
                    .put("stato", stato)
                    .put("emulato", true)
                    .put("timestamp", Instant.now().toString());
            link.publish("connectedgames/giochi/" + gameId + "/sensori/" + id + "/stato", state.toString(), true);
        }
    }

    private List<JsonNode> sensors(Long gameId) {
        List<JsonNode> list = new ArrayList<>();
        JsonNode view = gameId == null ? null : interfaces.get(gameId);
        if (view != null) {
            view.path("sensori").forEach(list::add);
        }
        return list;
    }

    private String sensorsOf(long gameId) {
        List<String> parts = new ArrayList<>();
        List<JsonNode> list = sensors(gameId);
        for (int i = 0; i < list.size(); i++) {
            parts.add((i + 1) + ") " + list.get(i).path("tipo").asText() + " (id " + list.get(i).path("idSensore").asText() + ")");
        }
        return parts.isEmpty() ? "nessuno" : String.join(", ", parts);
    }
}
