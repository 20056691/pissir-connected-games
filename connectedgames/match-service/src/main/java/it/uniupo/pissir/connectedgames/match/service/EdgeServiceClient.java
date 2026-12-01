package it.uniupo.pissir.connectedgames.match.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;

/**
 * Client dell'Edge Service (non presente nel diagramma, concordato): invia i comandi all'edge che
 * coordina il gioco. È "best effort": un errore viene solo registrato nel log e non annulla
 * l'operazione sulla partita.
 */
public class EdgeServiceClient {

    private static final Logger LOG = LoggerFactory.getLogger(EdgeServiceClient.class);
    private static final String SERVICE_ISSUER = "connectedgames-service";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Duration SERVICE_TOKEN_TTL = Duration.ofMinutes(5);

    private final String baseUrl;
    private final Algorithm algorithm;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    public EdgeServiceClient(String baseUrl, String jwtSecret) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.algorithm = Algorithm.HMAC256(jwtSecret);
    }

    /** Invia un comando (schemi Comando* di asyncapi-server-edge.yaml) all'edge del gioco. */
    public void sendCommand(long gameId, ObjectNode command) {
        Instant now = Instant.now();
        String token = JWT.create()
                .withIssuer(SERVICE_ISSUER)
                .withSubject("match-service")
                .withClaim("role", "SERVIZIO")
                .withIssuedAt(now)
                .withExpiresAt(now.plus(SERVICE_TOKEN_TTL))
                .sign(algorithm);
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/games/" + gameId + "/commands"))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(command.toString()))
                .build();
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 202) {
                LOG.warn("Comando {} per il gioco {} rifiutato dall'Edge Service ({})",
                        command.path("tipo").asText(), gameId, response.statusCode());
            }
        } catch (IOException e) {
            LOG.warn("Edge Service non raggiungibile: comando {} per il gioco {} non inviato",
                    command.path("tipo").asText(), gameId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
