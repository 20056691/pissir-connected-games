package it.uniupo.pissir.connectedgames.user.dto.team;

import java.util.List;

public record CreateTeamRequest(String nome, List<Long> playerIds) {
}
