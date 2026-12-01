package it.uniupo.pissir.connectedgames.statistics.dto.statistics;

import java.time.Instant;
import java.util.Map;

public record GlobalStatsResponse(Long gameTypeId, String period, String area, Map<String, Double> metrics,
                                  Instant lastCalculatedAt) {
}
