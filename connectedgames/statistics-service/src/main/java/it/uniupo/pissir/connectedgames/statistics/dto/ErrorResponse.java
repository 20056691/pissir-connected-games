package it.uniupo.pissir.connectedgames.statistics.dto;

import java.time.Instant;

/** Formato comune delle risposte di errore (schema {@code ErrorResponse} di statistics-service.yaml). */
public record ErrorResponse(Instant timestamp, int status, String error, String message, String path) {
}
