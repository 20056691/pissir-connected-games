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
import it.uniupo.pissir.connectedgames.match.dto.match.CorrectScoreRequest;
import it.uniupo.pissir.connectedgames.match.dto.match.CreateMatchRequest;
import it.uniupo.pissir.connectedgames.match.dto.match.ImportMatchRequest;
import it.uniupo.pissir.connectedgames.match.dto.match.MatchResponse;
import it.uniupo.pissir.connectedgames.match.model.EventoPartita;
import it.uniupo.pissir.connectedgames.match.model.MatchMode;
import it.uniupo.pissir.connectedgames.match.model.MatchState;
import it.uniupo.pissir.connectedgames.match.model.PartecipantePartita;
import it.uniupo.pissir.connectedgames.match.model.Partita;
import it.uniupo.pissir.connectedgames.match.service.GameServiceClient;
import it.uniupo.pissir.connectedgames.match.service.GameServiceClient.GameInfo;
import it.uniupo.pissir.connectedgames.match.service.GameServiceClient.LocaleInfo;
import it.uniupo.pissir.connectedgames.match.service.MatchService;
import it.uniupo.pissir.connectedgames.match.service.UserServiceClient;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Endpoint {@code /matches} (tag MatchController di match-service.yaml). Sospensione, ripresa,
 * annullamento e correzione sono riservati all'amministratore del locale del gioco; il termine
 * può arrivare anche dall'edge che coordina il gioco. Le partite dei locali privati sono visibili
 * solo all'amministratore di piattaforma, all'amministratore del locale e agli altri microservizi
 * (token di servizio, in sola lettura).
 */
public class MatchController {

    private static final String BEARER = "Bearer ";
    private static final List<String> FILTERS =
            List.of("playerId", "gameId", "incontroId", "stato", "modalita", "dataInizio", "dataFine");

    private final MatchService matchService;
    private final GameServiceClient gameServiceClient;
    private final UserServiceClient userServiceClient;
    private final JWTVerifier userVerifier;
    private final JWTVerifier edgeVerifier;
    /** Termine entro cui l'amministratore di locale può correggere una partita terminata (UC-24). */
    private final Duration correctionWindow;

    public MatchController(MatchService matchService, GameServiceClient gameServiceClient,
                           UserServiceClient userServiceClient, JWTVerifier userVerifier, JWTVerifier edgeVerifier,
                           Duration correctionWindow) {
        this.matchService = matchService;
        this.gameServiceClient = gameServiceClient;
        this.userServiceClient = userServiceClient;
        this.userVerifier = userVerifier;
        this.edgeVerifier = edgeVerifier;
        this.correctionWindow = correctionWindow;
    }

    /** POST /matches: le squadre vengono lette dallo User Service con il token dell'utente (UC-19, UC-29). */
    public void createMatch(Context ctx) throws SQLException {
        String token = bearerToken(ctx);
        DecodedJWT user = verifyUser(token);
        if (hasRole(user, "SERVIZIO")) {
            throw new ForbiddenResponse("I token di servizio hanno accesso in sola lettura.");
        }
        CreateMatchRequest request = ctx.bodyAsClass(CreateMatchRequest.class);
        if (request == null || request.gameId() == null || request.participantIds() == null) {
            throw new BadRequestResponse("gameId, modalita e participantIds sono obbligatori.");
        }
        GameInfo game = gameServiceClient.getGame(request.gameId())
                .orElseThrow(() -> new NotFoundResponse("Gioco " + request.gameId() + " inesistente."));
        if (!canSee(user, locale(game))) {
            throw new NotFoundResponse("Gioco " + request.gameId() + " inesistente.");
        }
        Partita match = new Partita();
        match.setGameId(request.gameId());
        match.setModalita(request.modalita());
        match.setIncontroId(request.incontroId());
        List<PartecipantePartita> participants = new ArrayList<>();
        for (Long participantId : request.participantIds()) {
            PartecipantePartita participant = new PartecipantePartita();
            participant.setParticipantId(participantId);
            if (request.modalita() == MatchMode.SQUADRE && participantId != null) {
                participant.setPlayerIds(userServiceClient.getTeam(participantId, token)
                        .orElseThrow(() -> new BadRequestResponse("Squadra " + participantId + " inesistente."))
                        .playerIds());
            }
            participants.add(participant);
        }
        match.setPartecipanti(participants);
        ctx.status(201).json(MatchResponse.from(matchService.createMatch(match)));
    }

    /** GET /matches/{id} (UC-23, UC-32). */
    public void getMatch(Context ctx) throws SQLException {
        DecodedJWT user = verifyUser(bearerToken(ctx));
        Partita match = matchService.getMatch(idParam(ctx));
        if (!canSee(user, locale(game(match)))) {
            throw new ForbiddenResponse("Partita di un locale privato non accessibile.");
        }
        ctx.json(MatchResponse.from(match));
    }

    /** GET /matches con i filtri facoltativi di match-service.yaml (UC-32, UC-23). */
    public void getMatches(Context ctx) throws SQLException {
        DecodedJWT user = verifyUser(bearerToken(ctx));
        Map<String, String> filters = new HashMap<>();
        for (String filter : FILTERS) {
            String value = ctx.queryParam(filter);
            if (value != null) {
                filters.put(filter, value);
            }
        }
        Map<Long, Boolean> visibleGames = new HashMap<>();
        List<MatchResponse> matches = new ArrayList<>();
        for (Partita match : matchService.getMatches(filters)) {
            Boolean visible = visibleGames.get(match.getGameId());
            if (visible == null) {
                visible = gameServiceClient.getGame(match.getGameId())
                        .map(game -> canSee(user, locale(game)))
                        .orElse(false);
                visibleGames.put(match.getGameId(), visible);
            }
            if (visible) {
                matches.add(MatchResponse.from(match));
            }
        }
        ctx.json(matches);
    }

    /** POST /matches/{id}/end: dall'edge del gioco oppure dall'amministratore del locale (UC-22). */
    public void endMatch(Context ctx) throws SQLException {
        String token = bearerToken(ctx);
        DecodedJWT edge = verifyOrNull(edgeVerifier, token);
        DecodedJWT user = edge == null ? verifyUser(token) : null;
        long id = idParam(ctx);
        GameInfo game = game(matchService.getMatch(id));
        if (edge != null) {
            requireGameEdge(edge, game);
        } else {
            requireLocaleAdmin(user, game);
        }
        ctx.json(MatchResponse.from(matchService.endMatch(id)));
    }

    /**
     * PUT /matches/{id}/score: amministratore del locale entro il termine consentito, oltre il
     * termine amministratore di piattaforma (UC-24).
     */
    public void correctScore(Context ctx) throws SQLException {
        DecodedJWT user = verifyUser(bearerToken(ctx));
        long id = idParam(ctx);
        Partita match = matchService.getMatch(id);
        boolean platformAdmin = hasRole(user, "PIATTAFORMA");
        if (!platformAdmin && !isLocaleAdmin(user, locale(game(match)))) {
            throw new ForbiddenResponse("Operazione riservata all'amministratore del locale.");
        }
        if (!platformAdmin && match.getStato() == MatchState.TERMINATA && match.getDurata() != null
                && Instant.now().isAfter(match.getDataOra().plusSeconds(match.getDurata()).plus(correctionWindow))) {
            throw new ForbiddenResponse("Richiesta oltre il termine consentito: serve l'amministratore di piattaforma.");
        }
        CorrectScoreRequest request = ctx.bodyAsClass(CorrectScoreRequest.class);
        ctx.json(MatchResponse.from(matchService.correctScore(id, request, userId(user))));
    }

    /** POST /matches/{id}/cancel (UC-24, UC-22, UC-25). */
    public void cancelMatch(Context ctx) throws SQLException {
        long id = authorizeLocaleAdmin(ctx);
        ctx.json(MatchResponse.from(matchService.cancelMatch(id)));
    }

    /** POST /matches/{id}/suspend (UC-25). */
    public void suspendMatch(Context ctx) throws SQLException {
        long id = authorizeLocaleAdmin(ctx);
        ctx.json(MatchResponse.from(matchService.suspendMatch(id)));
    }

    /** POST /matches/{id}/resume (UC-25). */
    public void resumeMatch(Context ctx) throws SQLException {
        long id = authorizeLocaleAdmin(ctx);
        ctx.json(MatchResponse.from(matchService.resumeMatch(id)));
    }

    /**
     * POST /matches/import: partita giocata offline, inviata dall'Edge Service a nome dell'edge del
     * gioco (UC-39). Endpoint non presente in match-service.yaml (concordato).
     */
    public void importMatch(Context ctx) throws SQLException {
        DecodedJWT edge = verifyOrNull(edgeVerifier, bearerToken(ctx));
        if (edge == null) {
            throw new UnauthorizedResponse("Credenziali del dispositivo edge assenti, non valide o scadute.");
        }
        ImportMatchRequest request = ctx.bodyAsClass(ImportMatchRequest.class);
        if (request == null || request.gameId() == null) {
            throw new BadRequestResponse("gameId è obbligatorio.");
        }
        GameInfo game = gameServiceClient.getGame(request.gameId())
                .orElseThrow(() -> new NotFoundResponse("Gioco " + request.gameId() + " inesistente."));
        requireGameEdge(edge, game);
        Partita match = new Partita();
        match.setGameId(request.gameId());
        match.setIncontroId(request.incontroId());
        match.setModalita(request.modalita());
        match.setDataOra(request.dataOra());
        match.setDurata(request.durata());
        match.setStato(request.stato());
        match.setRegolamentoVersione(request.regolamentoVersione());
        List<PartecipantePartita> participants = new ArrayList<>();
        if (request.partecipanti() != null) {
            for (PartecipantePartita received : request.partecipanti()) {
                PartecipantePartita participant = new PartecipantePartita();
                participant.setParticipantId(received.getParticipantId());
                participant.setPlayerIds(received.getPlayerIds() == null ? new ArrayList<>() : new ArrayList<>(received.getPlayerIds()));
                participants.add(participant);
            }
        }
        match.setPartecipanti(participants);
        List<EventoPartita> events = new ArrayList<>();
        if (request.events() != null) {
            for (CreateMatchEventRequest received : request.events()) {
                EventoPartita event = new EventoPartita();
                event.setTimestamp(received.timestamp());
                event.setSequenceNumber(received.sequenceNumber());
                event.setTipo(received.tipo() == null ? null : received.tipo().trim());
                event.setValore(received.valore());
                events.add(event);
            }
        }
        ctx.status(201).json(MatchResponse.from(matchService.importMatch(match, events)));
    }

    /** Verifica che chi chiama amministri il locale del gioco della partita; restituisce l'id della partita. */
    private long authorizeLocaleAdmin(Context ctx) throws SQLException {
        DecodedJWT user = verifyUser(bearerToken(ctx));
        long id = idParam(ctx);
        requireLocaleAdmin(user, game(matchService.getMatch(id)));
        return id;
    }

    private GameInfo game(Partita match) {
        return gameServiceClient.getGame(match.getGameId())
                .orElseThrow(() -> new NotFoundResponse("Gioco " + match.getGameId() + " non trovato."));
    }

    private LocaleInfo locale(GameInfo game) {
        return gameServiceClient.getLocale(game.localeId())
                .orElseThrow(() -> new NotFoundResponse("Locale " + game.localeId() + " non trovato."));
    }

    private void requireLocaleAdmin(DecodedJWT user, GameInfo game) {
        if (!isLocaleAdmin(user, locale(game))) {
            throw new ForbiddenResponse("Operazione riservata all'amministratore del locale.");
        }
    }

    private static void requireGameEdge(DecodedJWT edge, GameInfo game) {
        Long edgeId = edge.getClaim("edgeId").asLong();
        if (edgeId == null || edgeId != game.edgeId()) {
            throw new ForbiddenResponse("Il dispositivo edge non coordina il gioco della partita.");
        }
    }

    private static boolean canSee(DecodedJWT user, LocaleInfo locale) {
        return "PUBBLICO".equals(locale.tipo()) || hasRole(user, "PIATTAFORMA") || hasRole(user, "SERVIZIO")
                || isLocaleAdmin(user, locale);
    }

    private static boolean isLocaleAdmin(DecodedJWT user, LocaleInfo locale) {
        return hasRole(user, "LOCALE") && locale.adminId() == userId(user);
    }

    private static boolean hasRole(DecodedJWT user, String role) {
        return role.equals(user.getClaim("role").asString());
    }

    private static long userId(DecodedJWT user) {
        return Long.parseLong(user.getSubject());
    }

    private DecodedJWT verifyUser(String token) {
        DecodedJWT user = verifyOrNull(userVerifier, token);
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
