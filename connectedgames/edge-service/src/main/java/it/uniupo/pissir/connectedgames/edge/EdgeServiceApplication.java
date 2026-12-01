package it.uniupo.pissir.connectedgames.edge;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.JWTVerifier;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpResponseException;
import io.javalin.http.HttpStatus;
import io.javalin.json.JavalinJackson;
import it.uniupo.pissir.connectedgames.edge.controller.EdgeController;
import it.uniupo.pissir.connectedgames.edge.dao.EdgeDAO;
import it.uniupo.pissir.connectedgames.edge.dto.ErrorResponse;
import it.uniupo.pissir.connectedgames.edge.mqtt.MQTTPublisher;
import it.uniupo.pissir.connectedgames.edge.mqtt.MQTTSubscriber;
import it.uniupo.pissir.connectedgames.edge.service.GameServiceClient;
import it.uniupo.pissir.connectedgames.edge.service.MatchServiceClient;
import it.uniupo.pissir.connectedgames.edge.service.SynchronizationManager;
import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.infrastructure.mqtt.MQTTConfig;
import org.eclipse.paho.mqttv5.client.MqttClient;
import org.eclipse.paho.mqttv5.client.MqttConnectionOptions;
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Avvio dell'Edge Service: si collega al database e al broker MQTT centrale, sottoscrive i topic
 * degli edge (asyncapi-server-edge.yaml), registra le rotte di edge-service.yaml e avvia il server
 * HTTP.
 */
public final class EdgeServiceApplication {

    private static final Logger LOG = LoggerFactory.getLogger(EdgeServiceApplication.class);
    private static final String USER_ISSUER = "connectedgames-user-service";
    private static final String SERVICE_ISSUER = "connectedgames-service";
    private static final String EDGE_ISSUER = "connectedgames-edge-service";
    private static final int JWT_SECRET_MIN_LENGTH = 32;

    /** Topic pubblicati dagli edge e sottoscritti dal server. */
    private static final List<String> TOPICS = List.of(
            "connectedgames/locali/+/edge/+/presenza",
            "connectedgames/locali/+/edge/+/heartbeat",
            "connectedgames/locali/+/edge/+/guasti",
            "connectedgames/locali/+/edge/+/configurazione/conferma",
            "connectedgames/locali/+/giochi/+/stato",
            "connectedgames/locali/+/giochi/+/comandi/esito",
            "connectedgames/locali/+/giochi/+/partite/+/eventi",
            "connectedgames/locali/+/giochi/+/partite/+/stato",
            "connectedgames/locali/+/giochi/+/partite/+/risultato");

    private EdgeServiceApplication() {
    }

    public static void main(String[] args) throws MqttException {
        String jwtSecret = System.getenv("JWT_SECRET");
        if (jwtSecret == null || jwtSecret.length() < JWT_SECRET_MIN_LENGTH) {
            throw new IllegalStateException("Imposta la variabile d'ambiente JWT_SECRET, la stessa degli altri servizi.");
        }
        Algorithm algorithm = Algorithm.HMAC256(jwtSecret);
        JWTVerifier userVerifier = JWT.require(algorithm).withIssuer(USER_ISSUER, SERVICE_ISSUER).build();
        JWTVerifier edgeVerifier = JWT.require(algorithm).withIssuer(EDGE_ISSUER).build();
        DBManager db = new DBManager(
                env("DB_URL", "jdbc:postgresql://localhost:5432/edge_service"),
                env("DB_USER", "pissir"),
                env("DB_PASSWORD", "pissir"));

        MQTTConfig mqttConfig = new MQTTConfig(env("MQTT_BROKER_URL", "tcp://localhost:1883"),
                env("MQTT_CLIENT_ID", "edge-service"), Integer.parseInt(env("MQTT_QOS", "1")), TOPICS);
        MqttClient mqttClient = new MqttClient(mqttConfig.getBrokerUrl(), mqttConfig.getClientId(), new MemoryPersistence());

        GameServiceClient gameServiceClient = new GameServiceClient(env("GAME_SERVICE_URL", "http://localhost:8082"), jwtSecret);
        MatchServiceClient matchServiceClient = new MatchServiceClient(env("MATCH_SERVICE_URL", "http://localhost:8083"), jwtSecret);
        MQTTPublisher publisher = new MQTTPublisher(mqttClient, mqttConfig);
        SynchronizationManager synchronizationManager = new SynchronizationManager(db, new EdgeDAO(db), publisher,
                gameServiceClient, matchServiceClient, jwtSecret,
                Duration.ofDays(Long.parseLong(env("EDGE_CREDENTIAL_DAYS", "90"))),
                Duration.ofSeconds(Long.parseLong(env("HEARTBEAT_TIMEOUT_SECONDS", "90"))),
                Duration.ofSeconds(Long.parseLong(env("CONFIG_REFRESH_SECONDS", "60"))));
        MQTTSubscriber subscriber = new MQTTSubscriber(mqttClient, mqttConfig, synchronizationManager);

        // Sessione persistente: il broker conserva sottoscrizioni e messaggi QoS 1 durante le disconnessioni.
        MqttConnectionOptions options = new MqttConnectionOptions();
        options.setCleanStart(false);
        options.setSessionExpiryInterval(3600L);
        options.setAutomaticReconnect(true);
        mqttClient.setCallback(subscriber);
        mqttClient.connect(options);
        mqttConfig.getTopics().forEach(subscriber::subscribe);
        synchronizationManager.receiveEvents();

        EdgeController edgeController = new EdgeController(synchronizationManager, gameServiceClient, userVerifier, edgeVerifier);
        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .setSerializationInclusion(JsonInclude.Include.NON_NULL);
        Javalin app = Javalin.create(config -> config.jsonMapper(new JavalinJackson(mapper, false)));

        app.post("/api/edges", edgeController::registerEdge);
        app.get("/api/edges/{id}/status", edgeController::getEdgeStatus);
        app.post("/api/edges/{id}/sync", edgeController::synchronize);
        app.post("/api/edges/{id}/credentials", edgeController::regenerateCredentials);
        app.delete("/api/edges/{id}/credentials", edgeController::revokeCredentials);
        app.post("/api/games/{gameId}/commands", edgeController::sendCommand);

        app.exception(HttpResponseException.class, (e, ctx) -> error(ctx, e.getStatus(), e.getMessage()));
        app.exception(JsonProcessingException.class, (e, ctx) -> error(ctx, 400, "Corpo della richiesta non valido."));
        app.exception(Exception.class, (e, ctx) -> {
            LOG.error("Errore non gestito su {} {}", ctx.method(), ctx.path(), e);
            error(ctx, 500, "Errore interno del server.");
        });
        // Ogni richiesta usa una connessione del pool: la si restituisce sempre, anche dopo un errore.
        app.after(ctx -> db.closeConnection());

        app.start(Integer.parseInt(env("PORT", "8086")));
    }

    /** Risposta di errore nel formato {@code ErrorResponse} di edge-service.yaml. */
    private static void error(Context ctx, int status, String message) {
        String reason = HttpStatus.forStatus(status).getMessage();
        ctx.status(status).json(new ErrorResponse(Instant.now(), status, reason, message, ctx.path()));
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
