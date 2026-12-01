package it.uniupo.pissir.connectedgames.statistics.dto.statistics;

import java.util.List;
import java.util.Map;

public record LocalStatsResponse(Long localeId, String period, List<Long> gameIds, Map<String, Double> metrics,
                                 Map<String, Double> previousPeriodComparison, String dataStatus) {
}
