package it.uniupo.pissir.connectedgames.statistics.dto.statistics;

/** {@code playerId} è assente se il giocatore ha disattivato la visibilità delle statistiche. */
public record LeaderboardEntry(Integer position, Long playerId, String playerName, Double score) {
}
