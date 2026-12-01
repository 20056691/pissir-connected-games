package it.uniupo.pissir.connectedgames.match;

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
import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.match.controller.MatchController;
import it.uniupo.pissir.connectedgames.match.controller.MatchEventController;
import it.uniupo.pissir.connectedgames.match.dao.EventDAO;
import it.uniupo.pissir.connectedgames.match.dao.MatchDAO;
import it.uniupo.pissir.connectedgames.match.dto.ErrorResponse;
import it.uniupo.pissir.connectedgames.match.service.EdgeServiceClient;
import it.uniupo.pissir.connectedgames.match.service.GameServiceClient;
import it.uniupo.pissir.connectedgames.match.service.MatchEventService;
import it.uniupo.pissir.connectedgames.match.service.MatchService;
import it.uniupo.pissir.connectedgames.match.service.TournamentServiceClient;
import it.uniupo.pissir.connectedgames.match.service.UserServiceClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;

/**
 * Avvio del Match Service: legge la configurazione dalle variabili d'ambiente, crea i
 * componenti, registra le rotte di match-service.yaml e avvia il server HTTP.
 *
 * <p>Verifica due tipi di JWT con la chiave condivisa {@code JWT_SECRET}: quelli degli utenti
 * (rilasciati dallo User Service) e quelli dei dispositivi edge (claim {@code edgeId}, che
 * rilascerà l'Edge Service in fase di provisioning, UC-07).
 */
public final class MatchServiceApplication {

    private static final Logger LOG = LoggerFactory.getLogger(MatchServiceApplication.class);
    private static final String USER_ISSUER = "connectedgames-user-service";
    /** Emittente dei token di servizio degli altri microservizi (ruolo SERVIZIO, sola lettura). */
    private static final String SERVICE_ISSUER = "connectedgames-service";
    private static final String EDGE_ISSUER = "connectedgames-edge-service";
    private static final int JWT_SECRET_MIN_LENGTH = 32;

    private MatchServiceApplication() {
    }

    public static void main(String[] args) {
        String jwtSecret = System.getenv("JWT_SECRET");
        if (jwtSecret == null || jwtSecret.length() < JWT_SECRET_MIN_LENGTH) {
            throw new IllegalStateException("Imposta la variabile d'ambiente JWT_SECRET, la stessa degli altri servizi.");
        }
        Algorithm algorithm = Algorithm.HMAC256(jwtSecret);
        JWTVerifier userVerifier = JWT.require(algorithm).withIssuer(USER_ISSUER, SERVICE_ISSUER).build();
        JWTVerifier edgeVerifier = JWT.require(algorithm).withIssuer(EDGE_ISSUER).build();
        DBManager db = new DBManager(
                env("DB_URL", "jdbc:postgresql://localhost:5432/match_service"),
                env("DB_USER", "pissir"),
                env("DB_PASSWORD", "pissir"));

        GameServiceClient gameServiceClient = new GameServiceClient(env("GAME_SERVICE_URL", "http://localhost:8082"), jwtSecret);
        UserServiceClient userServiceClient = new UserServiceClient(env("USER_SERVICE_URL", "http://localhost:8081"));
        TournamentServiceClient tournamentServiceClient =
                new TournamentServiceClient(env("TOURNAMENT_SERVICE_URL", "http://localhost:8084"), jwtSecret);
        EdgeServiceClient edgeServiceClient = new EdgeServiceClient(env("EDGE_SERVICE_URL", "http://localhost:8086"), jwtSecret);
        MatchDAO matchDAO = new MatchDAO(db);
        EventDAO eventDAO = new EventDAO(db);

        MatchService matchService = new MatchService(db, matchDAO, eventDAO, gameServiceClient, tournamentServiceClient,
                edgeServiceClient, Duration.ofMinutes(Long.parseLong(env("SUSPENSION_MAX_MINUTES", "15"))));
        MatchEventService matchEventService = new MatchEventService(eventDAO, matchDAO);

        MatchController matchController = new MatchController(matchService, gameServiceClient, userServiceClient,
                userVerifier, edgeVerifier, Duration.ofHours(Long.parseLong(env("CORRECTION_WINDOW_HOURS", "24"))));
        MatchEventController matchEventController = new MatchEventController(matchEventService, matchService,
                gameServiceClient, userVerifier, edgeVerifier);

        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .setSerializationInclusion(JsonInclude.Include.NON_NULL);
        Javalin app = Javalin.create(config -> config.jsonMapper(new JavalinJackson(mapper, false)));

        app.post("/api/matches", matchController::createMatch);
        app.post("/api/matches/import", matchController::importMatch);
        app.get("/api/matches", matchController::getMatches);
        app.get("/api/matches/{id}", matchController::getMatch);
        app.post("/api/matches/{id}/end", matchController::endMatch);
        app.put("/api/matches/{id}/score", matchController::correctScore);
        app.post("/api/matches/{id}/cancel", matchController::cancelMatch);
        app.post("/api/matches/{id}/suspend", matchController::suspendMatch);
        app.post("/api/matches/{id}/resume", matchController::resumeMatch);

        app.post("/api/matches/{matchId}/events", matchEventController::createEvent);
        app.get("/api/matches/{matchId}/events", matchEventController::getEvents);
        app.get("/api/events/{id}", matchEventController::getEvent);

        app.exception(HttpResponseException.class, (e, ctx) -> error(ctx, e.getStatus(), e.getMessage()));
        app.exception(JsonProcessingException.class, (e, ctx) -> error(ctx, 400, "Corpo della richiesta non valido."));
        app.exception(Exception.class, (e, ctx) -> {
            LOG.error("Errore non gestito su {} {}", ctx.method(), ctx.path(), e);
            error(ctx, 500, "Errore interno del server.");
        });
        // Ogni richiesta usa una connessione del pool: la si restituisce sempre, anche dopo un errore.
        app.after(ctx -> db.closeConnection());

        app.start(Integer.parseInt(env("PORT", "8083")));
    }

    /** Risposta di errore nel formato {@code ErrorResponse} di match-service.yaml. */
    private static void error(Context ctx, int status, String message) {
        String reason = HttpStatus.forStatus(status).getMessage();
        ctx.status(status).json(new ErrorResponse(Instant.now(), status, reason, message, ctx.path()));
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
