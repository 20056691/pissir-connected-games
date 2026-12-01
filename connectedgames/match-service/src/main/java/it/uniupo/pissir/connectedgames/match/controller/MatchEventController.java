package it.uniupo.pissir.connectedgames.match.controller;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.auth0.jwt.interfaces.JWTVerifier;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.NotFoundResponse;
import io.javalin.http.UnauthorizedResponse;
import it.uniupo.pissir.connectedgames.match.dto.event.CreateMatchEventRequest;
import it.uniupo.pissir.connectedgames.match.dto.event.MatchEventResponse;
import it.uniupo.pissir.connectedgames.match.model.EventoPartita;
import it.uniupo.pissir.connectedgames.match.model.Partita;
import it.uniupo.pissir.connectedgames.match.service.GameServiceClient;
import it.uniupo.pissir.connectedgames.match.service.GameServiceClient.GameInfo;
import it.uniupo.pissir.connectedgames.match.service.GameServiceClient.LocaleInfo;
import it.uniupo.pissir.connectedgames.match.service.MatchEventService;
import it.uniupo.pissir.connectedgames.match.service.MatchService;

import java.sql.SQLException;

/**
 * Endpoint degli eventi (tag MatchEventController di match-service.yaml). Gli eventi li invia
 * solo l'edge che coordina il gioco; la consultazione segue la visibilità del locale.
 */
public class MatchEventController {

    private static final String BEARER = "Bearer ";

    private final MatchEventService matchEventService;
    private final MatchService matchService;
    private final GameServiceClient gameServiceClient;
    private final JWTVerifier userVerifier;
    private final JWTVerifier edgeVerifier;

    public MatchEventController(MatchEventService matchEventService, MatchService matchService,
                                GameServiceClient gameServiceClient, JWTVerifier userVerifier,
                                JWTVerifier edgeVerifier) {
        this.matchEventService = matchEventService;
        this.matchService = matchService;
        this.gameServiceClient = gameServiceClient;
        this.userVerifier = userVerifier;
        this.edgeVerifier = edgeVerifier;
    }

    /** POST /matches/{matchId}/events: invocato dall'edge del gioco (UC-20, UC-37). */
    public void createEvent(Context ctx) throws SQLException {
        DecodedJWT edge = verifyOrNull(edgeVerifier, bearerToken(ctx));
        if (edge == null) {
            throw new UnauthorizedResponse("Credenziali del dispositivo edge assenti, non valide o scadute.");
        }
        long matchId = longPathParam(ctx, "matchId");
        GameInfo game = game(matchService.getMatch(matchId));
        Long edgeId = edge.getClaim("edgeId").asLong();
        if (edgeId == null || edgeId != game.edgeId()) {
            throw new ForbiddenResponse("Il dispositivo edge non coordina il gioco della partita.");
        }
        CreateMatchEventRequest request = ctx.bodyAsClass(CreateMatchEventRequest.class);
        if (request == null) {
            throw new BadRequestResponse("Dati dell'evento mancanti.");
        }
        EventoPartita event = new EventoPartita();
        event.setEdgeId(edgeId);
        event.setTimestamp(request.timestamp());
        event.setSequenceNumber(request.sequenceNumber());
        event.setTipo(request.tipo());
        event.setValore(request.valore());
        ctx.status(201).json(MatchEventResponse.from(matchEventService.createEvent(matchId, event)));
    }

    /** GET /matches/{matchId}/events (UC-23, UC-24, UC-32). */
    public void getEvents(Context ctx) throws SQLException {
        DecodedJWT user = verifyUser(ctx);
        long matchId = longPathParam(ctx, "matchId");
        requireVisible(user, matchService.getMatch(matchId));
        ctx.json(matchEventService.getEvents(matchId).stream().map(MatchEventResponse::from).toList());
    }

    /** GET /events/{id} (UC-32). */
    public void getEvent(Context ctx) throws SQLException {
        DecodedJWT user = verifyUser(ctx);
        long id = longPathParam(ctx, "id");
        EventoPartita event = matchEventService.getEvent(id);
        requireVisible(user, matchService.getMatch(event.getMatchId()));
        ctx.json(MatchEventResponse.from(event));
    }

    /** Gli eventi delle partite di un locale privato non visibile risultano inesistenti. */
    private void requireVisible(DecodedJWT user, Partita match) {
        LocaleInfo locale = gameServiceClient.getLocale(game(match).localeId())
                .orElseThrow(() -> new NotFoundResponse("Locale del gioco non trovato."));
        String role = user.getClaim("role").asString();
        boolean visible = "PUBBLICO".equals(locale.tipo()) || "PIATTAFORMA".equals(role) || "SERVIZIO".equals(role)
                || ("LOCALE".equals(role) && locale.adminId() == Long.parseLong(user.getSubject()));
        if (!visible) {
            throw new NotFoundResponse("Partita " + match.getIdPartita() + " inesistente.");
        }
    }

    private GameInfo game(Partita match) {
        return gameServiceClient.getGame(match.getGameId())
                .orElseThrow(() -> new NotFoundResponse("Gioco " + match.getGameId() + " non trovato."));
    }

    private DecodedJWT verifyUser(Context ctx) {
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

    private static long longPathParam(Context ctx, String name) {
        try {
            return Long.parseLong(ctx.pathParam(name));
        } catch (NumberFormatException e) {
            throw new BadRequestResponse("Identificativo non valido.");
        }
    }
}
