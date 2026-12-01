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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Client delle API REST del Tournament Service (non presente nel diagramma, concordato), con un
 * token di servizio: legge incontri e tornei per le partite di torneo e chiede l'aggiornamento
 * della classifica.
 */
public class TournamentServiceClient {

    public record ScheduledMatchInfo(long idIncontro, long tournamentId, List<Long> contenderIds, long localeId,
                                     String stato) {
    }

    public record TournamentInfo(long tournamentId, long gameTypeId, String mode, Instant startDate, Instant endDate,
                                 String state, Integer regolamentoVersione) {
    }

    private static final String SERVICE_ISSUER = "connectedgames-service";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Duration SERVICE_TOKEN_TTL = Duration.ofMinutes(5);

    private final String baseUrl;
    private final Algorithm algorithm;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final ObjectMapper mapper = new ObjectMapper();

    public TournamentServiceClient(String baseUrl, String jwtSecret) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.algorithm = Algorithm.HMAC256(jwtSecret);
    }

    public Optional<ScheduledMatchInfo> getScheduledMatch(long id) {
        return send(request("/api/scheduled-matches/" + id).GET().build()).map(json -> {
            List<Long> contenderIds = new ArrayList<>();
            for (JsonNode contender : json.path("contenderIds")) {
                contenderIds.add(contender.asLong());
            }
            return new ScheduledMatchInfo(json.path("idIncontro").asLong(), json.path("tournamentId").asLong(),
                    contenderIds, json.path("localeId").asLong(), json.path("stato").asText());
        });
    }

    public Optional<TournamentInfo> getTournament(long id) {
        return send(request("/api/tournaments/" + id).GET().build()).map(json -> new TournamentInfo(
                json.path("tournamentId").asLong(),
                json.path("gameTypeId").asLong(),
                json.path("mode").asText(),
                Instant.parse(json.path("startDate").asText()),
                Instant.parse(json.path("endDate").asText()),
                json.path("state").asText(),
                json.hasNonNull("regolamentoVersione") ? json.get("regolamentoVersione").asInt() : null));
    }

    /** Chiede il ricalcolo della classifica del torneo (UC-30). */
    public void updateRanking(long tournamentId) {
        send(request("/api/tournaments/" + tournamentId + "/ranking").PUT(HttpRequest.BodyPublishers.noBody()).build());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + serviceToken());
    }

    /** Invia la richiesta; 404 diventa {@code Optional.empty()}, gli altri errori 502. */
    private Optional<JsonNode> send(HttpRequest request) {
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new BadGatewayResponse("Tournament Service non raggiungibile.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BadGatewayResponse("Tournament Service non raggiungibile.");
        }
        if (response.statusCode() == 404) {
            return Optional.empty();
        }
        if (response.statusCode() != 200) {
            throw new BadGatewayResponse("Risposta inattesa dal Tournament Service (" + response.statusCode() + ").");
        }
        try {
            return Optional.of(mapper.readTree(response.body()));
        } catch (JsonProcessingException e) {
            throw new BadGatewayResponse("Risposta del Tournament Service non valida.");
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
