package it.uniupo.pissir.connectedgames.edge.dto.synchronization;

import java.time.Instant;
import java.util.List;

/**
 * Dati raccolti dall'edge durante l'assenza di connettività (UC-38, UC-39). Gli eventi con
 * {@code matchId} uguale all'{@code idPartita} di una partita dell'elenco appartengono a quella
 * partita offline; gli altri a partite già note al server.
 */
public record SynchronizationRequest(String configurationVersion, List<Partita> matches, List<EventoPartita> events) {

    /**
     * Partita giocata offline: {@code idPartita} è l'identificativo locale assegnato dall'edge.
     * {@code regolamentoVersione} e {@code partecipanti} sono aggiunti rispetto a edge-service.yaml
     * (UC-38: la versione usata è indicata nella partita).
     */
    public record Partita(Long idPartita, Long gameId, Long incontroId, String modalita, Instant dataOra,
                          Integer durata, String risultato, String stato, Integer regolamentoVersione,
                          List<Partecipante> partecipanti) {
    }

    /** Contendente nell'ordine delle postazioni; {@code participantId} assente per un ospite. */
    public record Partecipante(Long participantId, List<Long> playerIds) {
    }

    public record EventoPartita(Long idEvento, Long matchId, Long edgeId, Instant timestamp, Integer sequenceNumber,
                                String tipo, String valore) {
    }
}
