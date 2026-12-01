package it.uniupo.pissir.connectedgames.user.controller;

import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.ForbiddenResponse;
import it.uniupo.pissir.connectedgames.user.dto.team.CreateTeamRequest;
import it.uniupo.pissir.connectedgames.user.dto.team.TeamResponse;
import it.uniupo.pissir.connectedgames.user.dto.team.UpdateTeamRequest;
import it.uniupo.pissir.connectedgames.user.model.Player;
import it.uniupo.pissir.connectedgames.user.model.Squadra;
import it.uniupo.pissir.connectedgames.user.model.User;
import it.uniupo.pissir.connectedgames.user.service.AuthenticationService;
import it.uniupo.pissir.connectedgames.user.service.TeamService;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Endpoint {@code /teams} (tag TeamController di user-service.yaml, UC-17). Il capitano è il
 * giocatore che crea la squadra ed è sempre il primo elemento di {@code playerIds}.
 */
public class TeamController {

    private static final String BEARER = "Bearer ";

    private final TeamService teamService;
    private final AuthenticationService authenticationService;

    public TeamController(TeamService teamService, AuthenticationService authenticationService) {
        this.teamService = teamService;
        this.authenticationService = authenticationService;
    }

    /** POST /teams: riservato ai giocatori. */
    public void createTeam(Context ctx) throws SQLException {
        User richiedente = currentUser(ctx);
        if (!(richiedente instanceof Player)) {
            throw new ForbiddenResponse("Solo un giocatore può creare una squadra.");
        }
        CreateTeamRequest request = ctx.bodyAsClass(CreateTeamRequest.class);
        if (request == null) {
            throw new BadRequestResponse("Dati della squadra mancanti.");
        }
        Squadra team = new Squadra();
        team.setNome(request.nome());
        team.setPlayerIds(withCaptain(richiedente.getId(), request.playerIds()));
        ctx.status(201).json(TeamResponse.from(teamService.createTeam(team)));
    }

    /** GET /teams/{id}. */
    public void getTeam(Context ctx) throws SQLException {
        currentUser(ctx);
        ctx.json(TeamResponse.from(teamService.getTeam(idParam(ctx))));
    }

    /** PUT /teams/{id}: consentito al capitano; i campi assenti restano invariati. */
    public void updateTeam(Context ctx) throws SQLException {
        User richiedente = currentUser(ctx);
        long id = idParam(ctx);
        requireCaptain(teamService.getTeam(id), richiedente);
        UpdateTeamRequest request = ctx.bodyAsClass(UpdateTeamRequest.class);
        if (request == null) {
            throw new BadRequestResponse("Dati della squadra mancanti.");
        }
        Squadra changes = new Squadra();
        changes.setNome(request.nome());
        changes.setPlayerIds(request.playerIds() == null ? null : withCaptain(richiedente.getId(), request.playerIds()));
        ctx.json(TeamResponse.from(teamService.updateTeam(id, changes)));
    }

    /** DELETE /teams/{id}: consentito al capitano. */
    public void deleteTeam(Context ctx) throws SQLException {
        User richiedente = currentUser(ctx);
        long id = idParam(ctx);
        requireCaptain(teamService.getTeam(id), richiedente);
        teamService.deleteTeam(id);
        ctx.status(204);
    }

    private static List<Long> withCaptain(Long captainId, List<Long> playerIds) {
        List<Long> members = new ArrayList<>();
        members.add(captainId);
        if (playerIds != null) {
            playerIds.stream().filter(playerId -> !captainId.equals(playerId)).forEach(members::add);
        }
        return members;
    }

    private static void requireCaptain(Squadra team, User richiedente) {
        List<Long> playerIds = team.getPlayerIds();
        if (playerIds.isEmpty() || !playerIds.get(0).equals(richiedente.getId())) {
            throw new ForbiddenResponse("Operazione consentita solo al capitano della squadra.");
        }
    }

    private User currentUser(Context ctx) throws SQLException {
        String header = ctx.header("Authorization");
        boolean bearer = header != null && header.regionMatches(true, 0, BEARER, 0, BEARER.length());
        return authenticationService.validateToken(bearer ? header.substring(BEARER.length()).trim() : null);
    }

    private static long idParam(Context ctx) {
        try {
            return Long.parseLong(ctx.pathParam("id"));
        } catch (NumberFormatException e) {
            throw new BadRequestResponse("Identificativo non valido.");
        }
    }
}
