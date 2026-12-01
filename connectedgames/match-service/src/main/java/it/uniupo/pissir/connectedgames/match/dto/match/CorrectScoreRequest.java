package it.uniupo.pissir.connectedgames.match.dto.match;

/** {@code risultato}: punteggi corretti nell'ordine delle postazioni, separati da "-" (es. "10-8"). */
public record CorrectScoreRequest(String risultato, String motivo) {
}
