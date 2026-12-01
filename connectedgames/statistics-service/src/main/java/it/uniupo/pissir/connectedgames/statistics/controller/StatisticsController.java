package it.uniupo.pissir.connectedgames.statistics.controller;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.auth0.jwt.interfaces.JWTVerifier;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.NotFoundResponse;
import io.javalin.http.UnauthorizedResponse;
import it.uniupo.pissir.connectedgames.statistics.service.GameServiceClient;
import it.uniupo.pissir.connectedgames.statistics.service.GameServiceClient.LocaleInfo;
import it.uniupo.pissir.connectedgames.statistics.service.StatisticsService;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Endpoint {@code /statistics} (tag StatisticsController di statistics-service.yaml), tutti con
 * utente autenticato. {@code recalculate} è aggiunto rispetto al diagramma (UC-35, concordato).
 */
public class StatisticsController {

    private static final String BEARER = "Bearer ";

    private final StatisticsService statisticsService;
    private final GameServiceClient gameServiceClient;
    private final JWTVerifier verifier;

    public StatisticsController(StatisticsService statisticsService, GameServiceClient gameServiceClient,
                                JWTVerifier verifier) {
        this.statisticsService = statisticsService;
        this.gameServiceClient = gameServiceClient;
        this.verifier = verifier;
    }

    /**
     * GET /statistics/players/{playerId} (UC-33). Il parametro {@code teamId}, aggiunto rispetto a
     * statistics-service.yaml, restituisce le statistiche di una squadra di cui il giocatore è membro.
     */
    public void getPlayerStats(Context ctx) throws SQLException {
        String token = bearerToken(ctx);
        DecodedJWT user = authenticate(token);
        ctx.json(statisticsService.getPlayerStats(longPathParam(ctx, "playerId"), longQueryParam(ctx, "gameTypeId"),
                ctx.queryParam("period"), longQueryParam(ctx, "teamId"), userId(user), token));
    }

    /** GET /statistics/locales/{localeId}: riservato all'amministratore del locale (UC-34). */
    public void getLocalStats(Context ctx) throws SQLException {
        String token = bearerToken(ctx);
        DecodedJWT user = authenticate(token);
        long localeId = longPathParam(ctx, "localeId");
        LocaleInfo locale = gameServiceClient.getLocale(localeId)
                .orElseThrow(() -> new NotFoundResponse("Locale " + localeId + " non trovato."));
        if (!"LOCALE".equals(role(user)) || locale.adminId() != userId(user)) {
            throw new ForbiddenResponse("Operazione riservata all'amministratore del locale " + localeId + ".");
        }
        ctx.json(statisticsService.getLocalStats(localeId, ctx.queryParam("period"), gameIds(ctx), token));
    }

    /** GET /statistics/global: riservato all'amministratore di piattaforma (UC-35). */
    public void getGlobalStats(Context ctx) throws SQLException {
        requirePlatformAdmin(authenticate(bearerToken(ctx)));
        ctx.json(statisticsService.getGlobalStats(longQueryParam(ctx, "gameTypeId"), ctx.queryParam("period"),
                ctx.queryParam("area")));
    }

    /** GET /statistics/leaderboard: consentito a ogni utente autenticato (UC-36). */
    public void getLeaderboard(Context ctx) throws SQLException {
        String token = bearerToken(ctx);
        DecodedJWT user = authenticate(token);
        ctx.json(statisticsService.getLeaderboard(longQueryParam(ctx, "gameTypeId"), ctx.queryParam("period"),
                ctx.queryParam("area"), userId(user), token));
    }

    /** POST /statistics/recalculate: ricalcolo degli aggregati non aggiornati (UC-35). */
    public void recalculate(Context ctx) throws SQLException {
        requirePlatformAdmin(authenticate(bearerToken(ctx)));
        statisticsService.recalculate();
        ctx.status(204);
    }

    private static void requirePlatformAdmin(DecodedJWT user) {
        if (!"PIATTAFORMA".equals(role(user))) {
            throw new ForbiddenResponse("Operazione riservata all'amministratore di piattaforma.");
        }
    }

    /** Utente del JWT della piattaforma; 401 se il token manca o non è valido. */
    private DecodedJWT authenticate(String token) {
        if (token == null) {
            throw new UnauthorizedResponse("Token assente, non valido o scaduto.");
        }
        try {
            return verifier.verify(token);
        } catch (JWTVerificationException e) {
            throw new UnauthorizedResponse("Token assente, non valido o scaduto.");
        }
    }

    private static String role(DecodedJWT user) {
        return user.getClaim("role").asString();
    }

    private static long userId(DecodedJWT user) {
        return Long.parseLong(user.getSubject());
    }

    private static String bearerToken(Context ctx) {
        String header = ctx.header("Authorization");
        if (header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return null;
        }
        return header.substring(BEARER.length()).trim();
    }

    /** {@code gameIds} come lista separata da virgole ({@code ?gameIds=101,102}) o parametro ripetuto. */
    private static List<Long> gameIds(Context ctx) {
        List<Long> gameIds = new ArrayList<>();
        for (String value : ctx.queryParams("gameIds")) {
            for (String part : value.split(",")) {
                if (part.isBlank()) {
                    continue;
                }
                try {
                    gameIds.add(Long.valueOf(part.trim()));
                } catch (NumberFormatException e) {
                    throw new BadRequestResponse("Parametro gameIds non valido.");
                }
            }
        }
        return gameIds;
    }

    private static long longPathParam(Context ctx, String name) {
        try {
            return Long.parseLong(ctx.pathParam(name));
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
