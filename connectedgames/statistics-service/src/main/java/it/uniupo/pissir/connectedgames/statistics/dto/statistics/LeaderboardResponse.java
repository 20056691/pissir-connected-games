package it.uniupo.pissir.connectedgames.statistics.dto.statistics;

import java.util.List;

public record LeaderboardResponse(List<LeaderboardEntry> entries) {
}
