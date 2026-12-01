package it.uniupo.pissir.connectedgames.game.controller;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.auth0.jwt.interfaces.JWTVerifier;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.NotFoundResponse;
import io.javalin.http.UnauthorizedResponse;
import it.uniupo.pissir.connectedgames.game.dto.game.ChangeGameStateRequest;
import it.uniupo.pissir.connectedgames.game.dto.game.GameResponse;
import it.uniupo.pissir.connectedgames.game.dto.game.InstallGameRequest;
import it.uniupo.pissir.connectedgames.game.dto.game.PublishContentRequest;
import it.uniupo.pissir.connectedgames.game.dto.game.UpdateGameRequest;
import it.uniupo.pissir.connectedgames.game.model.GiocoInstallato;
import it.uniupo.pissir.connectedgames.game.model.Locale;
import it.uniupo.pissir.connectedgames.game.model.LocaleType;
import it.uniupo.pissir.connectedgames.game.service.EdgeServiceClient;
import it.uniupo.pissir.connectedgames.game.service.GameService;
import it.uniupo.pissir.connectedgames.game.service.LocaleService;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Endpoint {@code /games} (tag GameController di game-service.yaml). Le operazioni di gestione
 * sono riservate all'amministratore del locale del gioco. I giochi dei locali privati sono
 * visibili solo all'amministratore di piattaforma, all'amministratore del locale e agli altri
 * microservizi (token di servizio).
 */
public class GameController {

    private static final String BEARER = "Bearer ";
    private static final String OCCUPATO = "OCCUPATO";

    private final GameService gameService;
    private final LocaleService localeService;
    private final EdgeServiceClient edgeServiceClient;
    private final JWTVerifier verifier;
    private final ObjectMapper mapper = new ObjectMapper();

    public GameController(GameService gameService, LocaleService localeService, EdgeServiceClient edgeServiceClient,
                          JWTVerifier verifier) {
        this.gameService = gameService;
        this.localeService = localeService;
        this.edgeServiceClient = edgeServiceClient;
        this.verifier = verifier;
    }

    /** POST /games (UC-11). */
    public void installGame(Context ctx) throws SQLException {
        DecodedJWT user = authenticate(ctx);
        InstallGameRequest request = ctx.bodyAsClass(InstallGameRequest.class);
        if (request == null || request.localeId() == null) {
            throw new BadRequestResponse("Il campo localeId è obbligatorio.");
        }
        requireLocaleAdmin(user, localeService.getLocale(request.localeId()));
        GiocoInstallato game = new GiocoInstallato();
        game.setGameTypeId(request.gameTypeId());
        game.setLocaleId(request.localeId());
        game.setEdgeId(request.edgeId());
        game.setCodice(request.code());
        game.setLabel(request.label());
        ctx.status(201).json(GameResponse.from(gameService.installGame(game)));
    }

    /** GET /games/{id}: accesso pubblico; anche i giochi dismessi restano consultabili (UC-16, UC-12). */
    public void getGame(Context ctx) throws SQLException {
        DecodedJWT user = optionalAuthentication(ctx);
        long id = idParam(ctx);
        GiocoInstallato game = gameService.getGame(id);
        if (!canSee(user, localeService.getLocale(game.getLocaleId()))) {
            throw new NotFoundResponse("Gioco " + id + " non trovato.");
        }
        ctx.json(GameResponse.from(game));
    }

    /** GET /games: accesso pubblico, filtri facoltativi localeId e gameTypeId (UC-16). */
    public void getAvailableGames(Context ctx) throws SQLException {
        DecodedJWT user = optionalAuthentication(ctx);
        Long localeId = longQueryParam(ctx, "localeId");
        Long gameTypeId = longQueryParam(ctx, "gameTypeId");
        Map<Long, Boolean> visibleLocales = new HashMap<>();
        List<GameResponse> games = new ArrayList<>();
        for (GiocoInstallato game : gameService.getAvailableGames()) {
            if ((localeId != null && !localeId.equals(game.getLocaleId()))
                    || (gameTypeId != null && !gameTypeId.equals(game.getGameTypeId()))) {
                continue;
            }
            Boolean visible = visibleLocales.get(game.getLocaleId());
            if (visible == null) {
                Locale locale = localeService.getLocale(game.getLocaleId());
                visible = "ATTIVO".equals(locale.getStato()) && canSee(user, locale);
                visibleLocales.put(game.getLocaleId(), visible);
            }
            if (visible) {
                games.add(GameResponse.from(game));
            }
        }
        ctx.json(games);
    }

    /** PUT /games/{id}: per spostare il gioco serve essere amministratori anche del locale di destinazione (UC-12). */
    public void updateGame(Context ctx) throws SQLException {
        DecodedJWT user = authenticate(ctx);
        long id = idParam(ctx);
        GiocoInstallato current = gameService.getGame(id);
        requireLocaleAdmin(user, localeService.getLocale(current.getLocaleId()));
        UpdateGameRequest request = ctx.bodyAsClass(UpdateGameRequest.class);
        if (request == null) {
            throw new BadRequestResponse("Dati del gioco mancanti.");
        }
        if (request.localeId() != null && !request.localeId().equals(current.getLocaleId())) {
            requireLocaleAdmin(user, localeService.getLocale(request.localeId()));
        }
        GiocoInstallato changes = new GiocoInstallato();
        changes.setLocaleId(request.localeId());
        changes.setLabel(request.label());
        changes.setConfigurazione(request.configuration());
        ctx.json(GameResponse.from(gameService.updateGame(id, changes)));
    }

    /** DELETE /games/{id}: 202 se una partita è in corso e la dismissione è differita (UC-12). */
    public void uninstallGame(Context ctx) throws SQLException {
        DecodedJWT user = authenticate(ctx);
        long id = idParam(ctx);
        GiocoInstallato current = gameService.getGame(id);
        requireLocaleAdmin(user, localeService.getLocale(current.getLocaleId()));
        gameService.uninstallGame(id);
        ctx.status(OCCUPATO.equals(current.getStato()) ? 202 : 204);
    }

    /**
     * PATCH /games/{id}/state (UC-14). Dall'amministratore del locale: DISPONIBILE, MANUTENZIONE o
     * FUORI_SERVIZIO, inoltrato all'edge come comando CAMBIA_STATO; 202 se una partita è in corso e
     * la transizione è differita. Dall'Edge Service (token di servizio): lo stato applicato
     * dall'edge, compreso OCCUPATO.
     */
    public void changeGameState(Context ctx) throws SQLException {
        DecodedJWT user = authenticate(ctx);
        long id = idParam(ctx);
        GiocoInstallato current = gameService.getGame(id);
        boolean fromEdge = "SERVIZIO".equals(user.getClaim("role").asString());
        if (!fromEdge) {
            requireLocaleAdmin(user, localeService.getLocale(current.getLocaleId()));
        }
        ChangeGameStateRequest request = ctx.bodyAsClass(ChangeGameStateRequest.class);
        if (request == null) {
            throw new BadRequestResponse("Il campo stato è obbligatorio.");
        }
        if (!fromEdge && OCCUPATO.equals(request.stato())) {
            throw new BadRequestResponse("Lo stato OCCUPATO è impostato dal dispositivo edge.");
        }
        GiocoInstallato updated = gameService.changeGameState(id, request.stato());
        if (fromEdge) {
            ctx.json(GameResponse.from(updated));
            return;
        }
        edgeServiceClient.sendCommand(id, mapper.createObjectNode()
                .put("tipo", "CAMBIA_STATO")
                .put("stato", request.stato())
                .put("motivo", "Cambio di stato richiesto dall'amministratore del locale."));
        ctx.status(OCCUPATO.equals(current.getStato()) ? 202 : 200).json(GameResponse.from(updated));
    }

    /** POST /games/{id}/contents: contenuto accettato e reso disponibile agli edge (UC-15). */
    public void publishLocalContent(Context ctx) throws SQLException {
        DecodedJWT user = authenticate(ctx);
        long id = idParam(ctx);
        requireLocaleAdmin(user, localeService.getLocale(gameService.getGame(id).getLocaleId()));
        PublishContentRequest request = ctx.bodyAsClass(PublishContentRequest.class);
        if (request == null) {
            throw new BadRequestResponse("Il contenuto è obbligatorio.");
        }
        gameService.publishLocalContent(id, request.content());
        ctx.status(202);
    }

    private static void requireLocaleAdmin(DecodedJWT user, Locale locale) {
        if (!"LOCALE".equals(user.getClaim("role").asString()) || !locale.getAdminId().equals(userId(user))) {
            throw new ForbiddenResponse("Operazione riservata all'amministratore del locale " + locale.getIdLocale() + ".");
        }
    }

    private static boolean canSee(DecodedJWT user, Locale locale) {
        if (locale.getTipo() == LocaleType.PUBBLICO) {
            return true;
        }
        if (user == null) {
            return false;
        }
        String role = user.getClaim("role").asString();
        return "PIATTAFORMA".equals(role) || "SERVIZIO".equals(role)
                || ("LOCALE".equals(role) && locale.getAdminId().equals(userId(user)));
    }

    /** Utente del JWT della piattaforma; 401 se il token manca o non è valido. */
    private DecodedJWT authenticate(Context ctx) {
        DecodedJWT user = optionalAuthentication(ctx);
        if (user == null) {
            throw new UnauthorizedResponse("Token assente, non valido o scaduto.");
        }
        return user;
    }

    /** Utente del JWT, oppure {@code null} se la richiesta è anonima o il token non è valido. */
    private DecodedJWT optionalAuthentication(Context ctx) {
        String header = ctx.header("Authorization");
        if (header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return null;
        }
        try {
            return verifier.verify(header.substring(BEARER.length()).trim());
        } catch (JWTVerificationException e) {
            return null;
        }
    }

    private static Long userId(DecodedJWT user) {
        return Long.valueOf(user.getSubject());
    }

    private static long idParam(Context ctx) {
        try {
            return Long.parseLong(ctx.pathParam("id"));
        } catch (NumberFormatException e) {
            throw new BadRequestResponse("Identificativo non valido.");
        }
    }

    private static Long longQueryParam(Context ctx, String name) {
        String value = ctx.queryParam(name);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException e) {
            throw new BadRequestResponse("Parametro " + name + " non valido.");
        }
    }
}
