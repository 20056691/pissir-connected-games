package it.uniupo.pissir.connectedgames.tournament.dto.ranking;

import java.time.Instant;
import java.util.List;

public record RankingResponse(Long tournamentId, Instant lastUpdatedAt, List<RankingEntry> entries) {
}
