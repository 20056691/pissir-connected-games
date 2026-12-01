package it.uniupo.pissir.connectedgames.edge.controller;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.auth0.jwt.interfaces.JWTVerifier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.NotFoundResponse;
import io.javalin.http.UnauthorizedResponse;
import it.uniupo.pissir.connectedgames.edge.dto.edge.EdgeStatusResponse;
import it.uniupo.pissir.connectedgames.edge.dto.edge.RegisterEdgeRequest;
import it.uniupo.pissir.connectedgames.edge.dto.synchronization.SynchronizationRequest;
import it.uniupo.pissir.connectedgames.edge.model.EdgeDevice;
import it.uniupo.pissir.connectedgames.edge.service.GameServiceClient;
import it.uniupo.pissir.connectedgames.edge.service.SynchronizationManager;

import java.sql.SQLException;
import java.util.Map;

/**
 * Endpoint {@code /edges} (tag EdgeController di edge-service.yaml), più la gestione delle
 * credenziali e l'inoltro dei comandi ai giochi, non presenti nelle API.
 */
public class EdgeController {

    private static final String BEARER = "Bearer ";

    private final SynchronizationManager synchronizationManager;
    private final GameServiceClient gameServiceClient;
    private final JWTVerifier userVerifier;
    private final JWTVerifier edgeVerifier;

    public EdgeController(SynchronizationManager synchronizationManager, GameServiceClient gameServiceClient,
                          JWTVerifier userVerifier, JWTVerifier edgeVerifier) {
        this.synchronizationManager = synchronizationManager;
        this.gameServiceClient = gameServiceClient;
        this.userVerifier = userVerifier;
        this.edgeVerifier = edgeVerifier;
    }

    /** POST /edges: registrazione e prima credenziale, riservate all'amministratore di piattaforma (UC-07). */
    public void registerEdge(Context ctx) throws SQLException {
        requireRole(ctx, "PIATTAFORMA");
        RegisterEdgeRequest request = ctx.bodyAsClass(RegisterEdgeRequest.class);
        if (request == null) {
            throw new BadRequestResponse("edgeId e localeId sono obbligatori.");
        }
        EdgeDevice edge = new EdgeDevice();
        edge.setIdEdge(request.edgeId());
        edge.setLocaleId(request.localeId());
        ctx.status(201).json(synchronizationManager.registerEdge(edge));
    }

    /** GET /edges/{id}/status: amministratore di piattaforma o del locale del dispositivo (UC-40, UC-13). */
    public void getEdgeStatus(Context ctx) throws SQLException {
        DecodedJWT user = authenticate(ctx);
        EdgeDevice edge = synchronizationManager.getEdgeStatus(idParam(ctx));
        String role = user.getClaim("role").asString();
        if (!"PIATTAFORMA".equals(role)) {
            long adminId = gameServiceClient.getLocale(edge.getLocaleId())
                    .orElseThrow(() -> new NotFoundResponse("Locale " + edge.getLocaleId() + " non trovato."))
                    .adminId();
            if (!"LOCALE".equals(role) || adminId != Long.parseLong(user.getSubject())) {
                throw new ForbiddenResponse("Operazione riservata all'amministratore del locale del dispositivo.");
            }
        }
        ctx.json(EdgeStatusResponse.from(edge));
    }

    /** POST /edges/{id}/sync: invocato dal dispositivo edge con le proprie credenziali (UC-39). */
    public void synchronize(Context ctx) throws SQLException {
        DecodedJWT edge = verifyOrNull(edgeVerifier, bearerToken(ctx));
        if (edge == null) {
            throw new UnauthorizedResponse("Credenziali del dispositivo assenti, scadute o non valide.");
        }
        long id = idParam(ctx);
        Long edgeId = edge.getClaim("edgeId").asLong();
        if (edgeId == null || edgeId != id) {
            throw new ForbiddenResponse("Il dispositivo autenticato non corrisponde all'edge indicato nel percorso.");
        }
        SynchronizationRequest request = ctx.bodyAsClass(SynchronizationRequest.class);
        if (request == null) {
            throw new BadRequestResponse("Dati di sincronizzazione mancanti.");
        }
        ctx.json(synchronizationManager.synchronize(id, request.configurationVersion(), request.matches(),
                request.events()));
    }

    /** POST /edges/{id}/credentials: nuova credenziale (non presente in edge-service.yaml, UC-07). */
    public void regenerateCredentials(Context ctx) throws SQLException {
        requireRole(ctx, "PIATTAFORMA");
        ctx.json(synchronizationManager.regenerateCredentials(idParam(ctx)));
    }

    /** DELETE /edges/{id}/credentials?motivo=...: revoca (non presente in edge-service.yaml, UC-07). */
    public void revokeCredentials(Context ctx) throws SQLException {
        requireRole(ctx, "PIATTAFORMA");
        EdgeDevice edge = synchronizationManager.revokeCredentials(idParam(ctx), ctx.queryParam("motivo"));
        ctx.json(EdgeStatusResponse.from(edge));
    }

    /**
     * POST /games/{gameId}/commands: comando per l'edge del gioco, inviato dal Match o dal Game
     * Service con un token di servizio (non presente in edge-service.yaml).
     */
    public void sendCommand(Context ctx) throws SQLException {
        requireRole(ctx, "SERVIZIO");
        long gameId;
        try {
            gameId = Long.parseLong(ctx.pathParam("gameId"));
        } catch (NumberFormatException e) {
            throw new BadRequestResponse("Identificativo non valido.");
        }
        JsonNode body = ctx.bodyAsClass(JsonNode.class);
        if (!(body instanceof ObjectNode command)) {
            throw new BadRequestResponse("Il comando deve essere un oggetto JSON.");
        }
        ctx.status(202).json(Map.of("commandId", synchronizationManager.sendCommand(gameId, command)));
    }

    private void requireRole(Context ctx, String role) {
        if (!role.equals(authenticate(ctx).getClaim("role").asString())) {
            throw new ForbiddenResponse("Operazione non consentita con il ruolo dell'utente.");
        }
    }

    /** Utente o microservizio autenticato; 401 se il token manca o non è valido. */
    private DecodedJWT authenticate(Context ctx) {
        DecodedJWT user = verifyOrNull(userVerifier, bearerToken(ctx));
        if (user == null) {
            throw new UnauthorizedResponse("Token assente, non valido o scaduto.");
        }
        return user;
    }

    private static DecodedJWT verifyOrNull(JWTVerifier verifier, String token) {
        if (token == null) {
            return null;
        }
        try {
            return verifier.verify(token);
        } catch (JWTVerificationException e) {
            return null;
        }
    }

    private static String bearerToken(Context ctx) {
        String header = ctx.header("Authorization");
        if (header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return null;
        }
        return header.substring(BEARER.length()).trim();
    }

    private static long idParam(Context ctx) {
        try {
            return Long.parseLong(ctx.pathParam("id"));
        } catch (NumberFormatException e) {
            throw new BadRequestResponse("Identificativo non valido.");
        }
    }
}
