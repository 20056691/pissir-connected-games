package it.uniupo.pissir.connectedgames.tournament.service;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Client delle API REST del Game Service (non presente nel diagramma, concordato), autenticato
 * con un token di servizio (ruolo {@code SERVIZIO}).
 */
public class GameServiceClient {

    /** Tipologia di gioco: pubblicata se ha un regolamento e almeno un sensore obbligatorio. */
    public record GameTypeInfo(long gameTypeId, int numeroContendenti, Integer versioneRegolamento,
                               boolean pubblicata) {
    }

    public record LocaleInfo(long localeId, String stato) {
    }

    public record GameInfo(long gameId, long localeId, long edgeId, long gameTypeId, String stato) {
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

    public Optional<GameTypeInfo> getGameType(long id) {
        return get("/api/game-types/" + id).map(json -> {
            boolean mandatorySensor = false;
            for (JsonNode sensor : json.path("sensors")) {
                mandatorySensor |= sensor.path("obbligatorio").asBoolean();
            }
            Integer version = json.hasNonNull("versioneRegolamento") ? json.get("versioneRegolamento").asInt() : null;
            return new GameTypeInfo(json.path("gameTypeId").asLong(), json.path("numeroContendenti").asInt(),
                    version, version != null && mandatorySensor);
        });
    }

    /** Vero se la versione del regolamento esiste fra quelle pubblicate della tipologia. */
    public boolean regulationExists(long gameTypeId, int versione) {
        return get("/api/game-types/" + gameTypeId + "/regulations/" + versione).isPresent();
    }

    public Optional<LocaleInfo> getLocale(long id) {
        return get("/api/locales/" + id)
                .map(json -> new LocaleInfo(json.path("localeId").asLong(), json.path("stato").asText()));
    }

    /** Giochi non dismessi del locale, facoltativamente di una sola tipologia. */
    public List<GameInfo> getGames(long localeId, Long gameTypeId) {
        String query = "?localeId=" + localeId + (gameTypeId == null ? "" : "&gameTypeId=" + gameTypeId);
        List<GameInfo> games = new ArrayList<>();
        get("/api/games" + query).ifPresent(json -> {
            for (JsonNode game : json) {
                games.add(new GameInfo(game.path("gameId").asLong(), game.path("localeId").asLong(),
                        game.path("edgeId").asLong(), game.path("gameTypeId").asLong(), game.path("stato").asText()));
            }
        });
        return games;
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
                .withSubject("tournament-service")
                .withClaim("role", "SERVIZIO")
                .withIssuedAt(now)
                .withExpiresAt(now.plus(SERVICE_TOKEN_TTL))
                .sign(algorithm);
    }
}
