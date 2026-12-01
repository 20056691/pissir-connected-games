package it.uniupo.pissir.connectedgames.user;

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
import it.uniupo.pissir.connectedgames.user.controller.AuthenticationController;
import it.uniupo.pissir.connectedgames.user.controller.TeamController;
import it.uniupo.pissir.connectedgames.user.controller.UserController;
import it.uniupo.pissir.connectedgames.user.dao.ExternalIdentityDAO;
import it.uniupo.pissir.connectedgames.user.dao.SessionDAO;
import it.uniupo.pissir.connectedgames.user.dao.TeamDAO;
import it.uniupo.pissir.connectedgames.user.dao.UserDAO;
import it.uniupo.pissir.connectedgames.user.dto.ErrorResponse;
import it.uniupo.pissir.connectedgames.user.dto.auth.ProviderResponse;
import it.uniupo.pissir.connectedgames.user.service.AuthenticationService;
import it.uniupo.pissir.connectedgames.user.service.IdentityProviderClient;
import it.uniupo.pissir.connectedgames.user.service.IdentityProviderClient.ProviderConfig;
import it.uniupo.pissir.connectedgames.user.service.TeamService;
import it.uniupo.pissir.connectedgames.user.service.UserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Avvio dello User Service: legge la configurazione dalle variabili d'ambiente, crea i
 * componenti, registra le rotte di user-service.yaml e avvia il server HTTP.
 */
public final class UserServiceApplication {

    private static final Logger LOG = LoggerFactory.getLogger(UserServiceApplication.class);
    private static final int JWT_SECRET_MIN_LENGTH = 32;

    private UserServiceApplication() {
    }

    public static void main(String[] args) {
        String jwtSecret = System.getenv("JWT_SECRET");
        if (jwtSecret == null || jwtSecret.length() < JWT_SECRET_MIN_LENGTH) {
            throw new IllegalStateException(
                    "Imposta la variabile d'ambiente JWT_SECRET con almeno " + JWT_SECRET_MIN_LENGTH + " caratteri.");
        }
        DBManager db = new DBManager(
                env("DB_URL", "jdbc:postgresql://localhost:5432/user_service"),
                env("DB_USER", "pissir"),
                env("DB_PASSWORD", "pissir"));
        List<ProviderConfig> identityProviders = identityProviders();

        UserDAO userDAO = new UserDAO(db);
        SessionDAO sessionDAO = new SessionDAO(db);
        ExternalIdentityDAO externalIdentityDAO = new ExternalIdentityDAO(db);
        TeamDAO teamDAO = new TeamDAO(db);

        UserService userService = new UserService(userDAO);
        AuthenticationService authenticationService = new AuthenticationService(
                db, userDAO, sessionDAO, externalIdentityDAO,
                new IdentityProviderClient(identityProviders),
                identityProviders.stream().map(p -> new ProviderResponse(p.providerId(), p.nome())).toList(),
                jwtSecret,
                Duration.ofMinutes(Long.parseLong(env("JWT_TTL_MINUTES", "120"))));
        TeamService teamService = new TeamService(db, teamDAO);

        UserController userController = new UserController(userService, authenticationService);
        AuthenticationController authenticationController = new AuthenticationController(authenticationService);
        TeamController teamController = new TeamController(teamService, authenticationService);

        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .setSerializationInclusion(JsonInclude.Include.NON_NULL);
        Javalin app = Javalin.create(config -> config.jsonMapper(new JavalinJackson(mapper, false)));

        app.post("/api/users", userController::registerUser);
        app.get("/api/users", userController::getUsers);
        app.get("/api/users/{id}", userController::getUser);
        app.put("/api/users/{id}", userController::updateUser);
        app.put("/api/users/{id}/status", userController::changeStatus);
        app.put("/api/users/{id}/role", userController::manageRole);

        app.post("/api/auth/login", authenticationController::login);
        app.post("/api/auth/logout", authenticationController::logout);
        app.get("/api/auth/validate", authenticationController::validateToken);
        app.post("/api/auth/refresh", authenticationController::refresh);
        app.get("/api/auth/providers", authenticationController::getProviders);
        app.get("/api/auth/oauth2/{provider}/authorize", authenticationController::authorize);
        app.post("/api/auth/oauth2/{provider}/callback", authenticationController::handleCallback);
        app.post("/api/auth/oauth2/link", authenticationController::confirmLink);
        app.post("/api/auth/oauth2/register", authenticationController::completeRegistration);

        app.post("/api/teams", teamController::createTeam);
        app.get("/api/teams/{id}", teamController::getTeam);
        app.put("/api/teams/{id}", teamController::updateTeam);
        app.delete("/api/teams/{id}", teamController::deleteTeam);

        app.exception(HttpResponseException.class, (e, ctx) -> error(ctx, e.getStatus(), e.getMessage()));
        app.exception(JsonProcessingException.class, (e, ctx) -> error(ctx, 400, "Corpo della richiesta non valido."));
        app.exception(Exception.class, (e, ctx) -> {
            LOG.error("Errore non gestito su {} {}", ctx.method(), ctx.path(), e);
            error(ctx, 500, "Errore interno del server.");
        });
        // Ogni richiesta usa una connessione del pool: la si restituisce sempre, anche dopo un errore.
        app.after(ctx -> db.closeConnection());

        app.start(Integer.parseInt(env("PORT", "8081")));
    }

    /** Risposta di errore nel formato {@code ErrorResponse} di user-service.yaml. */
    private static void error(Context ctx, int status, String message) {
        String reason = HttpStatus.forStatus(status).getMessage();
        ctx.status(status).json(new ErrorResponse(Instant.now(), status, reason, message, ctx.path()));
    }

    /**
     * Provider OpenID Connect elencati in {@code OIDC_PROVIDERS} (es. {@code google}); per ognuno
     * servono {@code OIDC_<ID>_ISSUER}, {@code _CLIENT_ID}, {@code _CLIENT_SECRET},
     * {@code _REDIRECT_URI} e, facoltativo, {@code _NAME}. Senza provider l'accesso federato non è attivo.
     */
    private static List<ProviderConfig> identityProviders() {
        List<ProviderConfig> providers = new ArrayList<>();
        for (String id : env("OIDC_PROVIDERS", "").split(",")) {
            String providerId = id.trim().toLowerCase(Locale.ROOT);
            if (providerId.isEmpty()) {
                continue;
            }
            String prefix = "OIDC_" + providerId.toUpperCase(Locale.ROOT) + "_";
            providers.add(new ProviderConfig(
                    providerId,
                    env(prefix + "NAME", providerId),
                    requiredEnv(prefix + "ISSUER"),
                    requiredEnv(prefix + "CLIENT_ID"),
                    requiredEnv(prefix + "CLIENT_SECRET"),
                    requiredEnv(prefix + "REDIRECT_URI")));
        }
        return providers;
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }

    private static String requiredEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Variabile d'ambiente mancante: " + name);
        }
        return value;
    }
}
