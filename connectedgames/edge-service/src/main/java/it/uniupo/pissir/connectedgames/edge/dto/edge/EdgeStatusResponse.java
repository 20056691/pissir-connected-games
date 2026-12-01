package it.uniupo.pissir.connectedgames.edge.dto.edge;

import it.uniupo.pissir.connectedgames.edge.model.EdgeDevice;

import java.time.Instant;

/**
 * {@code credenziale} (JWT del dispositivo) e {@code scadenzaCredenziale} sono aggiunti rispetto a
 * edge-service.yaml: presenti solo quando la credenziale viene generata (UC-07).
 */
public record EdgeStatusResponse(Long edgeId, String stato, Boolean modalitaOffline, String credenziale,
                                 Instant scadenzaCredenziale) {

    public static EdgeStatusResponse from(EdgeDevice edge) {
        return new EdgeStatusResponse(edge.getIdEdge(), edge.getStato(), edge.getModalitaOffline(), null, null);
    }

    public static EdgeStatusResponse withCredential(EdgeDevice edge, String credenziale, Instant scadenza) {
        return new EdgeStatusResponse(edge.getIdEdge(), edge.getStato(), edge.getModalitaOffline(), credenziale, scadenza);
    }
}
