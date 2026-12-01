package it.uniupo.pissir.connectedgames.edge.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.javalin.http.BadGatewayResponse;
import io.javalin.http.BadRequestResponse;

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

    public record LocaleInfo(long localeId, String stato, long adminId) {
    }

    public record GameInfo(long gameId, long gameTypeId, long localeId, long edgeId, String nome, String codice,
                           String label, String stato, String configuration, String content) {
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

    public Optional<LocaleInfo> getLocale(long id) {
        return get("/api/locales/" + id).map(json -> new LocaleInfo(
                json.path("localeId").asLong(), json.path("stato").asText(), json.path("adminId").asLong()));
    }

    public Optional<GameInfo> getGame(long id) {
        return get("/api/games/" + id).map(GameServiceClient::game);
    }

    /** Giochi non dismessi del locale. */
    public List<GameInfo> getGames(long localeId) {
        List<GameInfo> games = new ArrayList<>();
        get("/api/games?localeId=" + localeId).ifPresent(json -> {
            for (JsonNode game : json) {
                games.add(game(game));
            }
        });
        return games;
    }

    /** Tipologia di gioco come restituita dal Game Service (sensori, attuatori, regolamento corrente). */
    public Optional<JsonNode> getGameType(long id) {
        return get("/api/game-types/" + id);
    }

    public Optional<String> getRegulation(long gameTypeId, int versione) {
        return get("/api/game-types/" + gameTypeId + "/regulations/" + versione)
                .map(json -> json.path("regolamento").asText());
    }

    /** Aggiorna lo stato del gioco con quello applicato dall'edge (anche OCCUPATO). */
    public void changeGameState(long gameId, String stato) {
        String body = mapper.createObjectNode().put("stato", stato).toString();
        HttpRequest request = request("/api/games/" + gameId + "/state")
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = send(request);
        if (response.statusCode() >= 500) {
            throw new BadGatewayResponse("Risposta inattesa dal Game Service (" + response.statusCode() + ").");
        }
        if (response.statusCode() != 200 && response.statusCode() != 202) {
            throw new BadRequestResponse("Stato " + stato + " rifiutato dal Game Service per il gioco " + gameId
                    + " (" + response.statusCode() + ").");
        }
    }

    private Optional<JsonNode> get(String path) {
        HttpResponse<String> response = send(request(path).GET().build());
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

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + serviceToken());
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new BadGatewayResponse("Game Service non raggiungibile.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BadGatewayResponse("Game Service non raggiungibile.");
        }
    }

    private static GameInfo game(JsonNode json) {
        return new GameInfo(json.path("gameId").asLong(), json.path("gameTypeId").asLong(),
                json.path("localeId").asLong(), json.path("edgeId").asLong(), json.path("nome").asText(),
                json.path("codice").asText(), json.path("label").asText(), json.path("stato").asText(),
                json.hasNonNull("configuration") ? json.get("configuration").asText() : null,
                json.hasNonNull("content") ? json.get("content").asText() : null);
    }

    private String serviceToken() {
        Instant now = Instant.now();
        return JWT.create()
                .withIssuer(SERVICE_ISSUER)
                .withSubject("edge-service")
                .withClaim("role", "SERVIZIO")
                .withIssuedAt(now)
                .withExpiresAt(now.plus(SERVICE_TOKEN_TTL))
                .sign(algorithm);
    }
}
