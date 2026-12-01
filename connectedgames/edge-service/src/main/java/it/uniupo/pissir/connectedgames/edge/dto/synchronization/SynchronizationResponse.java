package it.uniupo.pissir.connectedgames.edge.dto.synchronization;

public record SynchronizationResponse(Boolean success, Integer synchronizedCount, Integer duplicateCount,
                                      Integer rejectedCount, String message) {
}
