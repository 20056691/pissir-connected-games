package it.uniupo.pissir.connectedgames.user.dto.team;

import it.uniupo.pissir.connectedgames.user.model.Squadra;

import java.util.List;

public record TeamResponse(Long teamId, String nome, List<Long> playerIds) {

    public static TeamResponse from(Squadra team) {
        return new TeamResponse(team.getIdSquadra(), team.getNome(), team.getPlayerIds());
    }
}
