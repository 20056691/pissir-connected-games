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

/**
 * Client delle API REST del Match Service (non presente nel diagramma, concordato): legge le
 * partite che realizzano gli incontri del torneo, con un token di servizio.
 */
public class MatchServiceClient {

    /** Risultato di un contendente nella partita. */
    public record ParticipantResult(Long participantId, Integer punteggio, String esito) {
    }

    /** Partita di un incontro; {@code stato} è un valore di MatchState. */
    public record MatchInfo(long idPartita, String stato, List<ParticipantResult> partecipanti) {
    }

    private static final String SERVICE_ISSUER = "connectedgames-service";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Duration SERVICE_TOKEN_TTL = Duration.ofMinutes(5);

    private final String baseUrl;
    private final Algorithm algorithm;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final ObjectMapper mapper = new ObjectMapper();

    public MatchServiceClient(String baseUrl, String jwtSecret) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.algorithm = Algorithm.HMAC256(jwtSecret);
    }

    /** Partite collegate all'incontro, dalla più recente. */
    public List<MatchInfo> getMatchesByIncontro(long incontroId) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/matches?incontroId=" + incontroId))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + serviceToken())
                .GET()
                .build();
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new BadGatewayResponse("Match Service non raggiungibile.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BadGatewayResponse("Match Service non raggiungibile.");
        }
        if (response.statusCode() != 200) {
            throw new BadGatewayResponse("Risposta inattesa dal Match Service (" + response.statusCode() + ").");
        }
        JsonNode json;
        try {
            json = mapper.readTree(response.body());
        } catch (JsonProcessingException e) {
            throw new BadGatewayResponse("Risposta del Match Service non valida.");
        }
        List<MatchInfo> matches = new ArrayList<>();
        for (JsonNode match : json) {
            List<ParticipantResult> participants = new ArrayList<>();
            for (JsonNode participant : match.path("partecipanti")) {
                participants.add(new ParticipantResult(
                        participant.hasNonNull("participantId") ? participant.get("participantId").asLong() : null,
                        participant.hasNonNull("punteggio") ? participant.get("punteggio").asInt() : null,
                        participant.hasNonNull("esito") ? participant.get("esito").asText() : null));
            }
            matches.add(new MatchInfo(match.path("idPartita").asLong(), match.path("stato").asText(), participants));
        }
        return matches;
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
