package it.uniupo.pissir.connectedgames.match.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.javalin.http.BadGatewayResponse;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Client delle API REST del Game Service (non presente nel diagramma, concordato). Si autentica
 * con un token di servizio firmato con la chiave condivisa (ruolo {@code SERVIZIO}), che vede
 * anche i locali privati.
 */
public class GameServiceClient {

    /** Dati del gioco installato usati dal Match Service. */
    public record GameInfo(long gameId, long gameTypeId, long localeId, long edgeId, String stato) {
    }

    /** Dati della tipologia di gioco usati dal Match Service. */
    public record GameTypeInfo(long gameTypeId, int numeroContendenti, String regolamento,
                               Integer versioneRegolamento) {
    }

    /** Dati del locale usati per i permessi e la visibilità. */
    public record LocaleInfo(long localeId, String tipo, long adminId) {
    }

    private static final String SERVICE_ISSUER = "connectedgames-service";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Duration SERVICE_TOKEN_TTL = Duration.ofMinutes(5);

    private final String baseUrl;
    private final Algorithm algorithm;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final ObjectMapper mapper = new ObjectMapper();

    public GameServiceClient(String baseUrl, String jwtSecret) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.algorithm = Algorithm.HMAC256(jwtSecret);
    }

    public Optional<GameInfo> getGame(long id) {
        return get("/api/games/" + id).map(json -> new GameInfo(
                json.path("gameId").asLong(),
                json.path("gameTypeId").asLong(),
                json.path("localeId").asLong(),
                json.path("edgeId").asLong(),
                json.path("stato").asText()));
    }

    public Optional<GameTypeInfo> getGameType(long id) {
        return get("/api/game-types/" + id).map(json -> new GameTypeInfo(
                json.path("gameTypeId").asLong(),
                json.path("numeroContendenti").asInt(),
                json.hasNonNull("regolamento") ? json.get("regolamento").asText() : null,
                json.hasNonNull("versioneRegolamento") ? json.get("versioneRegolamento").asInt() : null));
    }

    /** Contenuto di una versione pubblicata del regolamento (per le partite di torneo). */
    public Optional<String> getRegulation(long gameTypeId, int versione) {
        return get("/api/game-types/" + gameTypeId + "/regulations/" + versione)
                .map(json -> json.path("regolamento").asText());
    }

    public Optional<LocaleInfo> getLocale(long id) {
        return get("/api/locales/" + id).map(json -> new LocaleInfo(
                json.path("localeId").asLong(),
                json.path("tipo").asText(),
                json.path("adminId").asLong()));
    }

    /** Esegue una GET; 404 diventa {@code Optional.empty()}, gli altri errori 502. */
    private Optional<JsonNode> get(String path) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + serviceToken())
                .GET()
                .build();
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new BadGatewayResponse("Game Service non raggiungibile.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BadGatewayResponse("Game Service non raggiungibile.");
        }
        if (response.statusCode() == 404) {
            return Optional.empty();
        }
        if (response.statusCode() != 200) {
            throw new BadGatewayResponse("Risposta inattesa dal Game Service (" + response.statusCode() + ").");
        }
        try {
            return Optional.of(mapper.readTree(response.body()));
        } catch (JsonProcessingException e) {
            throw new BadGatewayResponse("Risposta del Game Service non valida.");
        }
    }

    private String serviceToken() {
        Instant now = Instant.now();
        return JWT.create()
                .withIssuer(SERVICE_ISSUER)
                .withSubject("match-service")
                .withClaim("role", "SERVIZIO")
                .withIssuedAt(now)
                .withExpiresAt(now.plus(SERVICE_TOKEN_TTL))
                .sign(algorithm);
    }
}
