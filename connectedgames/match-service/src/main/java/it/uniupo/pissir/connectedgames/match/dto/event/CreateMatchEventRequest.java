package it.uniupo.pissir.connectedgames.match.dto.event;

import java.time.Instant;

/** Evento di gioco inviato dall'edge; {@code valore} indica la postazione del contendente interessato. */
public record CreateMatchEventRequest(Instant timestamp, Integer sequenceNumber, String tipo, String valore) {
}
