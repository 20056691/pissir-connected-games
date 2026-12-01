package it.uniupo.pissir.connectedgames.match.dto.match;

import it.uniupo.pissir.connectedgames.match.dto.event.CreateMatchEventRequest;
import it.uniupo.pissir.connectedgames.match.model.MatchMode;
import it.uniupo.pissir.connectedgames.match.model.MatchState;
import it.uniupo.pissir.connectedgames.match.model.PartecipantePartita;

import java.time.Instant;
import java.util.List;

/**
 * Partita giocata offline sull'edge (UC-38, UC-39), inviata dall'Edge Service alla
 * sincronizzazione. Non presente nel diagramma né in match-service.yaml (concordato).
 * {@code partecipanti}: contendenti nell'ordine delle postazioni, con la composizione congelata.
 */
public record ImportMatchRequest(Long gameId, Long incontroId, MatchMode modalita, Instant dataOra, Integer durata,
                                 MatchState stato, Integer regolamentoVersione, List<PartecipantePartita> partecipanti,
                                 List<CreateMatchEventRequest> events) {
}
