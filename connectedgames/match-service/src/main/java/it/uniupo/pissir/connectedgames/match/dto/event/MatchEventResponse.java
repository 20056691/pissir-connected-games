package it.uniupo.pissir.connectedgames.match.dto.event;

import it.uniupo.pissir.connectedgames.match.model.EventoPartita;

import java.time.Instant;

public record MatchEventResponse(Long idEvento, Long matchId, Instant timestamp, Integer sequenceNumber,
                                 String tipo, String valore) {

    public static MatchEventResponse from(EventoPartita event) {
        return new MatchEventResponse(event.getIdEvento(), event.getMatchId(), event.getTimestamp(),
                event.getSequenceNumber(), event.getTipo(), event.getValore());
    }
}
