package it.uniupo.pissir.connectedgames.game;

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
import it.uniupo.pissir.connectedgames.game.controller.GameController;
import it.uniupo.pissir.connectedgames.game.controller.GameTypeController;
import it.uniupo.pissir.connectedgames.game.controller.LocaleController;
import it.uniupo.pissir.connectedgames.game.dao.GameDAO;
import it.uniupo.pissir.connectedgames.game.dao.GameTypeDAO;
import it.uniupo.pissir.connectedgames.game.dao.LocaleDAO;
import it.uniupo.pissir.connectedgames.game.dto.ErrorResponse;
import it.uniupo.pissir.connectedgames.game.service.EdgeServiceClient;
import it.uniupo.pissir.connectedgames.game.service.GameConfigurationService;
import it.uniupo.pissir.connectedgames.game.service.GameService;
import it.uniupo.pissir.connectedgames.game.service.LocaleService;
import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;

/**
 * Avvio del Game Service: legge la configurazione dalle variabili d'ambiente, crea i
 * componenti, registra le rotte di game-service.yaml e avvia il server HTTP.
 *
 * <p>I JWT sono rilasciati dallo User Service e verificati qui con la stessa chiave
 * ({@code JWT_SECRET}); il ruolo dell'utente è nel claim {@code role}. Gli altri microservizi
 * usano token di servizio con ruolo {@code SERVIZIO}, che vedono anche i locali privati.
 */
public final class GameServiceApplication {

    private static final Logger LOG = LoggerFactory.getLogger(GameServiceApplication.class);
    private static final String JWT_ISSUER = "connectedgames-user-service";
    /** Emittente dei token di servizio degli altri microservizi (ruolo SERVIZIO, sola lettura). */
    private static final String SERVICE_ISSUER = "connectedgames-service";
    private static final int JWT_SECRET_MIN_LENGTH = 32;

    private GameServiceApplication() {
    }

    public static void main(String[] args) {
        String jwtSecret = System.getenv("JWT_SECRET");
        if (jwtSecret == null || jwtSecret.length() < JWT_SECRET_MIN_LENGTH) {
            throw new IllegalStateException("Imposta la variabile d'ambiente JWT_SECRET, la stessa dello User Service.");
        }
        JWTVerifier verifier = JWT.require(Algorithm.HMAC256(jwtSecret)).withIssuer(JWT_ISSUER, SERVICE_ISSUER).build();
        DBManager db = new DBManager(
                env("DB_URL", "jdbc:postgresql://localhost:5432/game_service"),
                env("DB_USER", "pissir"),
                env("DB_PASSWORD", "pissir"));

        GameDAO gameDAO = new GameDAO(db);
        GameTypeDAO gameTypeDAO = new GameTypeDAO(db);
        LocaleDAO localeDAO = new LocaleDAO(db);

        GameService gameService = new GameService(gameDAO, gameTypeDAO, localeDAO);
        GameConfigurationService gameConfigurationService = new GameConfigurationService(db, gameTypeDAO, gameDAO);
        LocaleService localeService = new LocaleService(localeDAO);

        EdgeServiceClient edgeServiceClient = new EdgeServiceClient(env("EDGE_SERVICE_URL", "http://localhost:8086"), jwtSecret);
        GameController gameController = new GameController(gameService, localeService, edgeServiceClient, verifier);
        GameTypeController gameTypeController = new GameTypeController(gameConfigurationService, verifier);
        LocaleController localeController = new LocaleController(localeService, verifier);

        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .setSerializationInclusion(JsonInclude.Include.NON_NULL);
        Javalin app = Javalin.create(config -> config.jsonMapper(new JavalinJackson(mapper, false)));

        app.post("/api/games", gameController::installGame);
        app.get("/api/games", gameController::getAvailableGames);
        app.get("/api/games/{id}", gameController::getGame);
        app.put("/api/games/{id}", gameController::updateGame);
        app.delete("/api/games/{id}", gameController::uninstallGame);
        app.patch("/api/games/{id}/state", gameController::changeGameState);
        app.post("/api/games/{id}/contents", gameController::publishLocalContent);

        app.post("/api/game-types", gameTypeController::createGameType);
        app.get("/api/game-types", gameTypeController::getGameTypes);
        app.get("/api/game-types/{id}", gameTypeController::getGameType);
        app.get("/api/game-types/{id}/regulations/{versione}", gameTypeController::getRegulation);
        // Registrate prima di /{id}, che altrimenti catturerebbe "components" e "regulation".
        app.put("/api/game-types/components", gameTypeController::configureComponents);
        app.put("/api/game-types/regulation", gameTypeController::configureRegulation);
        app.put("/api/game-types/{id}", gameTypeController::updateGameType);

        app.post("/api/locales", localeController::createLocale);
        app.get("/api/locales", localeController::getLocales);
        app.get("/api/locales/{id}", localeController::getLocale);
        app.put("/api/locales/{id}", localeController::updateLocale);

        app.exception(HttpResponseException.class, (e, ctx) -> error(ctx, e.getStatus(), e.getMessage()));
        app.exception(JsonProcessingException.class, (e, ctx) -> error(ctx, 400, "Corpo della richiesta non valido."));
        app.exception(Exception.class, (e, ctx) -> {
            LOG.error("Errore non gestito su {} {}", ctx.method(), ctx.path(), e);
            error(ctx, 500, "Errore interno del server.");
        });
        // Ogni richiesta usa una connessione del pool: la si restituisce sempre, anche dopo un errore.
        app.after(ctx -> db.closeConnection());

        app.start(Integer.parseInt(env("PORT", "8082")));
    }

    /** Risposta di errore nel formato {@code ErrorResponse} di game-service.yaml. */
    private static void error(Context ctx, int status, String message) {
        String reason = HttpStatus.forStatus(status).getMessage();
        ctx.status(status).json(new ErrorResponse(Instant.now(), status, reason, message, ctx.path()));
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
