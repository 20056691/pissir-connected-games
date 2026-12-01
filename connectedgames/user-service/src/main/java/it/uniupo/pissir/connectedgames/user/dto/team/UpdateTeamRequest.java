package it.uniupo.pissir.connectedgames.user.dto.team;

import java.util.List;

public record UpdateTeamRequest(String nome, List<Long> playerIds) {
}
