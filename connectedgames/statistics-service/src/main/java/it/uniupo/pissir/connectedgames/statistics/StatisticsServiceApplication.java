package it.uniupo.pissir.connectedgames.statistics;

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
import it.uniupo.pissir.connectedgames.statistics.controller.StatisticsController;
import it.uniupo.pissir.connectedgames.statistics.dao.StatisticsDAO;
import it.uniupo.pissir.connectedgames.statistics.dto.ErrorResponse;
import it.uniupo.pissir.connectedgames.statistics.model.StatisticType;
import it.uniupo.pissir.connectedgames.statistics.service.EdgeServiceClient;
import it.uniupo.pissir.connectedgames.statistics.service.GameServiceClient;
import it.uniupo.pissir.connectedgames.statistics.service.MatchServiceClient;
import it.uniupo.pissir.connectedgames.statistics.service.StatisticsCalculator;
import it.uniupo.pissir.connectedgames.statistics.service.StatisticsService;
import it.uniupo.pissir.connectedgames.statistics.service.UserServiceClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Avvio dello Statistics Service: legge la configurazione dalle variabili d'ambiente, crea i
 * componenti, registra le rotte di statistics-service.yaml, avvia il server HTTP e il ricalcolo
 * periodico degli aggregati (subito all'avvio, poi ogni {@code RECALCULATION_MINUTES}).
 *
 * <p>Accetta i JWT degli utenti rilasciati dallo User Service, verificati con {@code JWT_SECRET}.
 */
public final class StatisticsServiceApplication {

    private static final Logger LOG = LoggerFactory.getLogger(StatisticsServiceApplication.class);
    private static final String USER_ISSUER = "connectedgames-user-service";
    private static final int JWT_SECRET_MIN_LENGTH = 32;

    private StatisticsServiceApplication() {
    }

    public static void main(String[] args) {
        String jwtSecret = System.getenv("JWT_SECRET");
        if (jwtSecret == null || jwtSecret.length() < JWT_SECRET_MIN_LENGTH) {
            throw new IllegalStateException("Imposta la variabile d'ambiente JWT_SECRET, la stessa degli altri servizi.");
        }
        JWTVerifier verifier = JWT.require(Algorithm.HMAC256(jwtSecret)).withIssuer(USER_ISSUER).build();
        DBManager db = new DBManager(
                env("DB_URL", "jdbc:postgresql://localhost:5432/statistics_service"),
                env("DB_USER", "pissir"),
                env("DB_PASSWORD", "pissir"));

        StatisticType leaderboardIndex = StatisticType.valueOf(env("LEADERBOARD_INDEX", "PERCENTUALE_VITTORIE"));
        if (leaderboardIndex == StatisticType.UTILIZZO_GIOCO) {
            throw new IllegalStateException("LEADERBOARD_INDEX: UTILIZZO_GIOCO è un indicatore dei giochi, non dei giocatori.");
        }
        GameServiceClient gameServiceClient = new GameServiceClient(env("GAME_SERVICE_URL", "http://localhost:8082"), jwtSecret);
        StatisticsService statisticsService = new StatisticsService(db, new StatisticsDAO(db), new StatisticsCalculator(),
                new MatchServiceClient(env("MATCH_SERVICE_URL", "http://localhost:8083"), jwtSecret),
                gameServiceClient,
                new UserServiceClient(env("USER_SERVICE_URL", "http://localhost:8081")),
                new EdgeServiceClient(env("EDGE_SERVICE_URL", "http://localhost:8086")),
                ZoneId.of(env("STATISTICS_ZONE", "Europe/Rome")),
                leaderboardIndex,
                Integer.parseInt(env("LEADERBOARD_MIN_MATCHES", "5")),
                Integer.parseInt(env("LEADERBOARD_SIZE", "10")),
                Duration.ofDays(Long.parseLong(env("EDGE_RETENTION_DAYS", "30"))));
        StatisticsController statisticsController = new StatisticsController(statisticsService, gameServiceClient, verifier);

        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .setSerializationInclusion(JsonInclude.Include.NON_NULL);
        Javalin app = Javalin.create(config -> config.jsonMapper(new JavalinJackson(mapper, false)));

        app.get("/api/statistics/players/{playerId}", statisticsController::getPlayerStats);
        app.get("/api/statistics/locales/{localeId}", statisticsController::getLocalStats);
        app.get("/api/statistics/global", statisticsController::getGlobalStats);
        app.get("/api/statistics/leaderboard", statisticsController::getLeaderboard);
        app.post("/api/statistics/recalculate", statisticsController::recalculate);

        app.exception(HttpResponseException.class, (e, ctx) -> error(ctx, e.getStatus(), e.getMessage()));
        app.exception(JsonProcessingException.class, (e, ctx) -> error(ctx, 400, "Corpo della richiesta non valido."));
        app.exception(Exception.class, (e, ctx) -> {
            LOG.error("Errore non gestito su {} {}", ctx.method(), ctx.path(), e);
            error(ctx, 500, "Errore interno del server.");
        });
        // Ogni richiesta usa una connessione del pool: la si restituisce sempre, anche dopo un errore.
        app.after(ctx -> db.closeConnection());

        app.start(Integer.parseInt(env("PORT", "8085")));

        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        scheduler.scheduleWithFixedDelay(() -> recalculate(statisticsService, db), 0,
                Long.parseLong(env("RECALCULATION_MINUTES", "60")), TimeUnit.MINUTES);
    }

    /** Ricalcolo periodico: un errore (es. Match Service non raggiungibile) lascia gli aggregati precedenti. */
    private static void recalculate(StatisticsService statisticsService, DBManager db) {
        try {
            statisticsService.recalculate();
        } catch (SQLException | RuntimeException e) {
            LOG.warn("Ricalcolo delle statistiche non riuscito: {}", e.getMessage());
        } finally {
            db.closeConnection();
        }
    }

    /** Risposta di errore nel formato {@code ErrorResponse} di statistics-service.yaml. */
    private static void error(Context ctx, int status, String message) {
        String reason = HttpStatus.forStatus(status).getMessage();
        ctx.status(status).json(new ErrorResponse(Instant.now(), status, reason, message, ctx.path()));
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
