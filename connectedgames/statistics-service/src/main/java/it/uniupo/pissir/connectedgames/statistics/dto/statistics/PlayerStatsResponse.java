package it.uniupo.pissir.connectedgames.statistics.dto.statistics;

public record PlayerStatsResponse(Long playerId, Long gameTypeId, String period, Integer totalMatches, Integer wins,
                                  Double winRate, Double averageScore) {
}
