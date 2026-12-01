package it.uniupo.pissir.connectedgames.tournament.controller;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.auth0.jwt.interfaces.JWTVerifier;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.UnauthorizedResponse;
import it.uniupo.pissir.connectedgames.tournament.dto.registration.CreateRegistrationRequest;
import it.uniupo.pissir.connectedgames.tournament.dto.registration.RegistrationResponse;
import it.uniupo.pissir.connectedgames.tournament.dto.tournament.CreateTournamentRequest;
import it.uniupo.pissir.connectedgames.tournament.dto.tournament.TournamentResponse;
import it.uniupo.pissir.connectedgames.tournament.model.IscrizioneTorneo;
import it.uniupo.pissir.connectedgames.tournament.model.RegistrationState;
import it.uniupo.pissir.connectedgames.tournament.model.RegistrationType;
import it.uniupo.pissir.connectedgames.tournament.model.Torneo;
import it.uniupo.pissir.connectedgames.tournament.model.TournamentState;
import it.uniupo.pissir.connectedgames.tournament.service.GameServiceClient;
import it.uniupo.pissir.connectedgames.tournament.service.TournamentService;
import it.uniupo.pissir.connectedgames.tournament.service.UserServiceClient;
import it.uniupo.pissir.connectedgames.tournament.service.UserServiceClient.TeamInfo;

import java.sql.SQLException;
import java.util.List;

/**
 * Endpoint {@code /tournaments} (tag TournamentController di tournament-service.yaml). Creazione,
 * calendario e chiusura sono riservati all'amministratore di piattaforma; le iscrizioni ai
 * giocatori; l'aggiornamento della classifica anche agli altri microservizi e agli edge dei locali
 * del torneo.
 */
public class TournamentController {

    private static final String BEARER = "Bearer ";

    private final TournamentService tournamentService;
    private final UserServiceClient userServiceClient;
    private final GameServiceClient gameServiceClient;
    private final JWTVerifier userVerifier;
    private final JWTVerifier edgeVerifier;

    public TournamentController(TournamentService tournamentService, UserServiceClient userServiceClient,
                                GameServiceClient gameServiceClient, JWTVerifier userVerifier,
                                JWTVerifier edgeVerifier) {
        this.tournamentService = tournamentService;
        this.userServiceClient = userServiceClient;
        this.gameServiceClient = gameServiceClient;
        this.userVerifier = userVerifier;
        this.edgeVerifier = edgeVerifier;
    }

    /** POST /tournaments (UC-26). */
    public void createTournament(Context ctx) throws SQLException {
        requireRole(authenticate(ctx), "PIATTAFORMA");
        CreateTournamentRequest request = ctx.bodyAsClass(CreateTournamentRequest.class);
        if (request == null) {
            throw new BadRequestResponse("Dati del torneo mancanti.");
        }
        Torneo tournament = new Torneo();
        tournament.setNome(request.nome());
        tournament.setGameTypeId(request.gameTypeId());
        tournament.setFormat(request.format());
        tournament.setModalita(request.mode());
        tournament.setLocaleIds(request.localeIds());
        tournament.setRegistrationStart(request.registrationStart());
        tournament.setRegistrationEnd(request.registrationEnd());
        tournament.setDataInizio(request.startDate());
        tournament.setDataFine(request.endDate());
        tournament.setScoringCriteria(request.scoringCriteria());
        tournament.setTiebreakCriteria(request.tiebreakCriteria());
        tournament.setMaxPartecipanti(request.maxPartecipanti());
        tournament.setRegolamentoVersione(request.regolamentoVersione());
        ctx.status(201).json(TournamentResponse.from(tournamentService.createTournament(tournament)));
    }

    /** GET /tournaments, filtro facoltativo stato (UC-27, UC-45). */
    public void getTournaments(Context ctx) throws SQLException {
        authenticate(ctx);
        String stato = ctx.queryParam("stato");
        TournamentState filter;
        try {
            filter = stato == null || stato.isBlank() ? null : TournamentState.valueOf(stato);
        } catch (IllegalArgumentException e) {
            throw new BadRequestResponse("Stato non valido: " + stato + ".");
        }
        List<TournamentResponse> tournaments = tournamentService.getTournaments().stream()
                .filter(t -> filter == null || t.getStato() == filter)
                .map(TournamentResponse::from)
                .toList();
        ctx.json(tournaments);
    }

    /** GET /tournaments/{id}. */
    public void getTournament(Context ctx) throws SQLException {
        authenticate(ctx);
        ctx.json(TournamentResponse.from(tournamentService.getTournament(longPathParam(ctx, "id"))));
    }

    /**
     * POST /tournaments/{tournamentId}/registrations (UC-27): un giocatore iscrive sé stesso, oppure
     * il capitano iscrive la propria squadra; il nome viene salvato per la classifica.
     */
    public void registerParticipant(Context ctx) throws SQLException {
        String token = bearerToken(ctx);
        DecodedJWT user = authenticate(ctx);
        if (user.getClaim("role").asString() != null) {
            throw new ForbiddenResponse("Iscrizione riservata ai giocatori.");
        }
        long tournamentId = longPathParam(ctx, "tournamentId");
        CreateRegistrationRequest request = ctx.bodyAsClass(CreateRegistrationRequest.class);
        if (request == null || request.participantId() == null || request.tipo() == null) {
            throw new BadRequestResponse("participantId e tipo sono obbligatori.");
        }
        IscrizioneTorneo registration = new IscrizioneTorneo();
        registration.setParticipantId(request.participantId());
        registration.setTipo(request.tipo());
        long userId = Long.parseLong(user.getSubject());
        if (request.tipo() == RegistrationType.INDIVIDUALE) {
            if (request.participantId() != userId) {
                throw new ForbiddenResponse("Un giocatore può iscrivere solo sé stesso.");
            }
            registration.setParticipantName(user.getClaim("username").asString());
        } else {
            TeamInfo team = userServiceClient.getTeam(request.participantId(), token)
                    .orElseThrow(() -> new BadRequestResponse("Squadra " + request.participantId() + " inesistente."));
            if (team.playerIds().isEmpty() || team.playerIds().get(0) != userId) {
                throw new ForbiddenResponse("Solo il capitano può iscrivere la squadra.");
            }
            registration.setParticipantName(team.nome());
            if (team.playerIds().size() < 2) {
                registration.setStato(RegistrationState.IN_ATTESA_COMPLETAMENTO);
            }
        }
        ctx.status(201).json(RegistrationResponse.from(tournamentService.registerParticipant(tournamentId, registration)));
    }

    /** DELETE /tournaments/{tournamentId}/registrations/{registrationId} (UC-27, UC-28). */
    public void withdrawRegistration(Context ctx) throws SQLException {
        String token = bearerToken(ctx);
        DecodedJWT user = authenticate(ctx);
        if (user.getClaim("role").asString() != null) {
            throw new ForbiddenResponse("Operazione riservata al titolare dell'iscrizione.");
        }
        IscrizioneTorneo registration = tournamentService.withdrawRegistration(longPathParam(ctx, "tournamentId"),
                longPathParam(ctx, "registrationId"), Long.parseLong(user.getSubject()), token);
        ctx.json(RegistrationResponse.from(registration));
    }

    /** POST /tournaments/{id}/schedule (UC-28). */
    public void generateSchedule(Context ctx) throws SQLException {
        requireRole(authenticate(ctx), "PIATTAFORMA");
        ctx.status(201).json(tournamentService.generateSchedule(longPathParam(ctx, "id")));
    }

    /** GET /tournaments/{id}/ranking (UC-30, UC-31). */
    public void getRanking(Context ctx) throws SQLException {
        authenticate(ctx);
        ctx.json(tournamentService.getRanking(longPathParam(ctx, "id")));
    }

    /**
     * PUT /tournaments/{id}/ranking (UC-30, UC-39): amministratore di piattaforma, altro
     * microservizio (token di servizio) oppure edge che coordina un gioco di un locale del torneo.
     */
    public void updateRanking(Context ctx) throws SQLException {
        long id = longPathParam(ctx, "id");
        DecodedJWT edge = verifyOrNull(edgeVerifier, bearerToken(ctx));
        if (edge != null) {
            Long edgeId = edge.getClaim("edgeId").asLong();
            boolean inTournament = edgeId != null && tournamentService.getTournament(id).getLocaleIds().stream()
                    .anyMatch(localeId -> gameServiceClient.getGames(localeId, null).stream()
                            .anyMatch(game -> game.edgeId() == edgeId));
            if (!inTournament) {
                throw new ForbiddenResponse("Il dispositivo edge non appartiene a un locale del torneo.");
            }
        } else {
            String role = authenticate(ctx).getClaim("role").asString();
            if (!"PIATTAFORMA".equals(role) && !"SERVIZIO".equals(role)) {
                throw new ForbiddenResponse("Operazione riservata all'amministratore di piattaforma.");
            }
        }
        ctx.json(tournamentService.updateRanking(id));
    }

    /** POST /tournaments/{id}/close (UC-31). */
    public void closeTournament(Context ctx) throws SQLException {
        requireRole(authenticate(ctx), "PIATTAFORMA");
        ctx.json(TournamentResponse.from(tournamentService.closeTournament(longPathParam(ctx, "id"))));
    }

    /** GET /scheduled-matches/{id}: endpoint non presente in tournament-service.yaml, usato dal Match Service. */
    public void getScheduledMatch(Context ctx) throws SQLException {
        authenticate(ctx);
        ctx.json(tournamentService.getScheduledMatch(longPathParam(ctx, "id")));
    }

    private static void requireRole(DecodedJWT user, String role) {
        if (!role.equals(user.getClaim("role").asString())) {
            throw new ForbiddenResponse("Operazione riservata all'amministratore di piattaforma.");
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

    private static long longPathParam(Context ctx, String name) {
        try {
            return Long.parseLong(ctx.pathParam(name));
        } catch (NumberFormatException e) {
            throw new BadRequestResponse("Identificativo non valido.");
        }
    }
}
