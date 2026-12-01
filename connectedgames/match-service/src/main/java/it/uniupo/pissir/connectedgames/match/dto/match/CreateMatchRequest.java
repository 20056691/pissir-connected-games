package it.uniupo.pissir.connectedgames.match.dto.match;

import it.uniupo.pissir.connectedgames.match.model.MatchMode;

import java.util.List;

/**
 * {@code participantIds}: giocatori o squadre secondo la modalità, nell'ordine delle postazioni;
 * un valore {@code null} è un ospite. {@code incontroId} è aggiunto rispetto a match-service.yaml.
 */
public record CreateMatchRequest(Long gameId, MatchMode modalita, List<Long> participantIds, Long incontroId) {
}
