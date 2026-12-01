package it.uniupo.pissir.connectedgames.statistics.service;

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
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * Client delle API REST del Match Service (non presente nel diagramma, concordato): legge le
 * partite terminate, base del ricalcolo degli aggregati, con un token di servizio.
 */
public class MatchServiceClient {

    /** Contendente con la composizione congelata; {@code participantId} assente per un ospite. */
    public record ParticipantResult(Long participantId, List<Long> playerIds, Integer punteggio, String esito) {
    }

    /** Partita terminata; {@code durata} in secondi, {@code modalita} INDIVIDUALE o SQUADRE. */
    public record MatchInfo(long idPartita, long gameId, Instant dataOra, Integer durata, String modalita,
                            List<ParticipantResult> partecipanti) {
    }

    private static final String SERVICE_ISSUER = "connectedgames-service";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    /** L'elenco di tutte le partite terminate può richiedere più tempo di una lettura puntuale. */
    private static final Duration LIST_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration SERVICE_TOKEN_TTL = Duration.ofMinutes(5);

    private final String baseUrl;
    private final Algorithm algorithm;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final ObjectMapper mapper = new ObjectMapper();

    public MatchServiceClient(String baseUrl, String jwtSecret) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.algorithm = Algorithm.HMAC256(jwtSecret);
    }

    /** Partite valide: quelle nello stato TERMINATA (le annullate sono escluse). */
    public List<MatchInfo> getTerminatedMatches() {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/matches?stato=TERMINATA"))
                .timeout(LIST_TIMEOUT)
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
                List<Long> playerIds = new ArrayList<>();
                for (JsonNode playerId : participant.path("playerIds")) {
                    playerIds.add(playerId.asLong());
                }
                participants.add(new ParticipantResult(
                        participant.hasNonNull("participantId") ? participant.get("participantId").asLong() : null,
                        playerIds,
                        participant.hasNonNull("punteggio") ? participant.get("punteggio").asInt() : null,
                        participant.hasNonNull("esito") ? participant.get("esito").asText() : null));
            }
            matches.add(new MatchInfo(match.path("idPartita").asLong(), match.path("gameId").asLong(),
                    instant(match.path("dataOra").asText(null)),
                    match.hasNonNull("durata") ? match.get("durata").asInt() : null,
                    match.path("modalita").asText(), participants));
        }
        return matches;
    }

    private static Instant instant(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            throw new BadGatewayResponse("Data di una partita non valida nella risposta del Match Service.");
        }
    }

    private String serviceToken() {
        Instant now = Instant.now();
        return JWT.create()
                .withIssuer(SERVICE_ISSUER)
                .withSubject("statistics-service")
                .withClaim("role", "SERVIZIO")
                .withIssuedAt(now)
                .withExpiresAt(now.plus(SERVICE_TOKEN_TTL))
                .sign(algorithm);
    }
}
