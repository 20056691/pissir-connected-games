package it.uniupo.pissir.connectedgames.statistics.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.javalin.http.BadGatewayResponse;
import io.javalin.http.UnauthorizedResponse;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Client delle API REST dello User Service (non presente nel diagramma, concordato). Legge
 * utenti e squadre con il token dell'utente che fa la richiesta.
 */
public class UserServiceClient {

    /** Nickname e preferenza di visibilità delle statistiche (UC-33, UC-36). */
    public record UserInfo(long id, String username, boolean statisticheVisibili) {
    }

    public record TeamInfo(long teamId, List<Long> playerIds) {
    }

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final String baseUrl;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final ObjectMapper mapper = new ObjectMapper();

    public UserServiceClient(String baseUrl) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
    }

    public Optional<UserInfo> getUser(long id, String userToken) {
        return get("/api/users/" + id, userToken).map(json -> new UserInfo(json.path("id").asLong(),
                json.path("username").asText(), json.path("statisticheVisibili").asBoolean(true)));
    }

    public Optional<TeamInfo> getTeam(long teamId, String userToken) {
        return get("/api/teams/" + teamId, userToken).map(json -> {
            List<Long> playerIds = new ArrayList<>();
            for (JsonNode playerId : json.path("playerIds")) {
                playerIds.add(playerId.asLong());
            }
            return new TeamInfo(json.path("teamId").asLong(), playerIds);
        });
    }

    /** Esegue una GET; 404 diventa {@code Optional.empty()}, 401 resta 401, gli altri errori 502. */
    private Optional<JsonNode> get(String path, String userToken) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + userToken)
                .GET()
                .build();
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new BadGatewayResponse("User Service non raggiungibile.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BadGatewayResponse("User Service non raggiungibile.");
        }
        if (response.statusCode() == 404) {
            return Optional.empty();
        }
        if (response.statusCode() == 401) {
            throw new UnauthorizedResponse("Sessione non valida presso lo User Service.");
        }
        if (response.statusCode() != 200) {
            throw new BadGatewayResponse("Risposta inattesa dallo User Service (" + response.statusCode() + ").");
        }
        try {
            return Optional.of(mapper.readTree(response.body()));
        } catch (JsonProcessingException e) {
            throw new BadGatewayResponse("Risposta dello User Service non valida.");
        }
    }
}
