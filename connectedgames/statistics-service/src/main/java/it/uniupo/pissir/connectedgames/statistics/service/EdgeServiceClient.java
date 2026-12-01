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
import java.util.Optional;

/**
 * Client delle API REST dell'Edge Service (non presente nel diagramma, concordato): legge lo stato
 * dei dispositivi del locale con il token dell'amministratore che consulta le statistiche (UC-34).
 */
public class EdgeServiceClient {

    public record EdgeInfo(long edgeId, String stato, boolean modalitaOffline) {
    }

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final String baseUrl;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final ObjectMapper mapper = new ObjectMapper();

    public EdgeServiceClient(String baseUrl) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
    }

    /** Stato attuale del dispositivo; vuoto se non è registrato o non appartiene al locale dell'utente. */
    public Optional<EdgeInfo> getEdgeStatus(long edgeId, String userToken) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/edges/" + edgeId + "/status"))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + userToken)
                .GET()
                .build();
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new BadGatewayResponse("Edge Service non raggiungibile.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BadGatewayResponse("Edge Service non raggiungibile.");
        }
        if (response.statusCode() == 404 || response.statusCode() == 403) {
            return Optional.empty();
        }
        if (response.statusCode() == 401) {
            throw new UnauthorizedResponse("Token non accettato dall'Edge Service.");
        }
        if (response.statusCode() != 200) {
            throw new BadGatewayResponse("Risposta inattesa dall'Edge Service (" + response.statusCode() + ").");
        }
        JsonNode json;
        try {
            json = mapper.readTree(response.body());
        } catch (JsonProcessingException e) {
            throw new BadGatewayResponse("Risposta dell'Edge Service non valida.");
        }
        return Optional.of(new EdgeInfo(json.path("edgeId").asLong(), json.path("stato").asText(),
                json.path("modalitaOffline").asBoolean()));
    }
}
