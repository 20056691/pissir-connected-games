package it.uniupo.pissir.connectedgames.edge.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.javalin.http.BadGatewayResponse;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;

/**
 * Client delle API REST del Match Service (non presente nel diagramma, concordato). Inoltra le
 * richieste a nome di un edge, con un JWT dell'edge a breve scadenza: il Match Service verifica che
 * l'edge coordini il gioco della partita.
 */
public class MatchServiceClient {

    /** Esito della chiamata: stato HTTP (sotto 500) e corpo della risposta, se presente. */
    public record Risposta(int status, JsonNode body) {

        public String message() {
            return body == null ? "" : body.path("message").asText("");
        }
    }

    private static final String EDGE_ISSUER = "connectedgames-edge-service";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Duration EDGE_TOKEN_TTL = Duration.ofMinutes(5);

    private final String baseUrl;
    private final Algorithm algorithm;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final ObjectMapper mapper = new ObjectMapper();

    public MatchServiceClient(String baseUrl, String jwtSecret) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.algorithm = Algorithm.HMAC256(jwtSecret);
    }

    /** POST /matches/{matchId}/events con timestamp, sequenceNumber, tipo e valore. */
    public Risposta createEvent(long matchId, long edgeId, ObjectNode event) {
        return post("/api/matches/" + matchId + "/events", edgeId, event.toString());
    }

    /** POST /matches/{matchId}/end: fine partita rilevata dall'edge. */
    public Risposta endMatch(long matchId, long edgeId) {
        return post("/api/matches/" + matchId + "/end", edgeId, "");
    }

    /** POST /matches/import: partita giocata offline, con partecipanti ed eventi (UC-39). */
    public Risposta importMatch(long edgeId, ObjectNode match) {
        return post("/api/matches/import", edgeId, match.toString());
    }

    private Risposta post(String path, long edgeId, String body) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + edgeToken(edgeId))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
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
        if (response.statusCode() >= 500) {
            throw new BadGatewayResponse("Risposta inattesa dal Match Service (" + response.statusCode() + ").");
        }
        JsonNode json = null;
        if (response.body() != null && !response.body().isBlank()) {
            try {
                json = mapper.readTree(response.body());
            } catch (JsonProcessingException e) {
                json = null;
            }
        }
        return new Risposta(response.statusCode(), json);
    }

    private String edgeToken(long edgeId) {
        Instant now = Instant.now();
        return JWT.create()
                .withIssuer(EDGE_ISSUER)
                .withSubject("edge-" + edgeId)
                .withClaim("edgeId", edgeId)
                .withIssuedAt(now)
                .withExpiresAt(now.plus(EDGE_TOKEN_TTL))
                .sign(algorithm);
    }
}
