package it.uniupo.pissir.connectedgames.tournament;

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
import it.uniupo.pissir.connectedgames.tournament.controller.TournamentController;
import it.uniupo.pissir.connectedgames.tournament.dao.RegistrationDAO;
import it.uniupo.pissir.connectedgames.tournament.dao.TournamentDAO;
import it.uniupo.pissir.connectedgames.tournament.dto.ErrorResponse;
import it.uniupo.pissir.connectedgames.tournament.service.GameServiceClient;
import it.uniupo.pissir.connectedgames.tournament.service.MatchServiceClient;
import it.uniupo.pissir.connectedgames.tournament.service.TournamentService;
import it.uniupo.pissir.connectedgames.tournament.service.UserServiceClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;

/**
 * Avvio del Tournament Service: legge la configurazione dalle variabili d'ambiente, crea i
 * componenti, registra le rotte di tournament-service.yaml e avvia il server HTTP.
 *
 * <p>Accetta con la chiave condivisa {@code JWT_SECRET} i token degli utenti, i token di servizio
 * degli altri microservizi (ruolo {@code SERVIZIO}) e quelli dei dispositivi edge.
 */
public final class TournamentServiceApplication {

    private static final Logger LOG = LoggerFactory.getLogger(TournamentServiceApplication.class);
    private static final String USER_ISSUER = "connectedgames-user-service";
    private static final String SERVICE_ISSUER = "connectedgames-service";
    private static final String EDGE_ISSUER = "connectedgames-edge-service";
    private static final int JWT_SECRET_MIN_LENGTH = 32;

    private TournamentServiceApplication() {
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
                env("DB_URL", "jdbc:postgresql://localhost:5432/tournament_service"),
                env("DB_USER", "pissir"),
                env("DB_PASSWORD", "pissir"));

        GameServiceClient gameServiceClient = new GameServiceClient(env("GAME_SERVICE_URL", "http://localhost:8082"), jwtSecret);
        MatchServiceClient matchServiceClient = new MatchServiceClient(env("MATCH_SERVICE_URL", "http://localhost:8083"), jwtSecret);
        UserServiceClient userServiceClient = new UserServiceClient(env("USER_SERVICE_URL", "http://localhost:8081"));
        TournamentService tournamentService = new TournamentService(db, new TournamentDAO(db), new RegistrationDAO(db),
                gameServiceClient, matchServiceClient, userServiceClient);
        TournamentController tournamentController = new TournamentController(tournamentService, userServiceClient,
                gameServiceClient, userVerifier, edgeVerifier);

        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .setSerializationInclusion(JsonInclude.Include.NON_NULL);
        Javalin app = Javalin.create(config -> config.jsonMapper(new JavalinJackson(mapper, false)));

        app.post("/api/tournaments", tournamentController::createTournament);
        app.get("/api/tournaments", tournamentController::getTournaments);
        app.get("/api/tournaments/{id}", tournamentController::getTournament);
        app.post("/api/tournaments/{tournamentId}/registrations", tournamentController::registerParticipant);
        app.delete("/api/tournaments/{tournamentId}/registrations/{registrationId}",
                tournamentController::withdrawRegistration);
        app.post("/api/tournaments/{id}/schedule", tournamentController::generateSchedule);
        app.get("/api/tournaments/{id}/ranking", tournamentController::getRanking);
        app.put("/api/tournaments/{id}/ranking", tournamentController::updateRanking);
        app.post("/api/tournaments/{id}/close", tournamentController::closeTournament);
        app.get("/api/scheduled-matches/{id}", tournamentController::getScheduledMatch);

        app.exception(HttpResponseException.class, (e, ctx) -> error(ctx, e.getStatus(), e.getMessage()));
        app.exception(JsonProcessingException.class, (e, ctx) -> error(ctx, 400, "Corpo della richiesta non valido."));
        app.exception(Exception.class, (e, ctx) -> {
            LOG.error("Errore non gestito su {} {}", ctx.method(), ctx.path(), e);
            error(ctx, 500, "Errore interno del server.");
        });
        // Ogni richiesta usa una connessione del pool: la si restituisce sempre, anche dopo un errore.
        app.after(ctx -> db.closeConnection());

        app.start(Integer.parseInt(env("PORT", "8084")));
    }

    /** Risposta di errore nel formato {@code ErrorResponse} di tournament-service.yaml. */
    private static void error(Context ctx, int status, String message) {
        String reason = HttpStatus.forStatus(status).getMessage();
        ctx.status(status).json(new ErrorResponse(Instant.now(), status, reason, message, ctx.path()));
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
