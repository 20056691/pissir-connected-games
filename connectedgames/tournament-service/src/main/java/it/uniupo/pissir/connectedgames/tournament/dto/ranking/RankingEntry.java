package it.uniupo.pissir.connectedgames.tournament.dto.ranking;

/** Riga della classifica; contendenti a pari merito hanno la stessa {@code position}. */
public record RankingEntry(Integer position, Long participantId, String participantName, Double points) {
}
