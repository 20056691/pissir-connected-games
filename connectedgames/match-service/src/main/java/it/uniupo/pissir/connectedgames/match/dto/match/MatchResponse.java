package it.uniupo.pissir.connectedgames.match.dto.match;

import it.uniupo.pissir.connectedgames.match.model.MatchMode;
import it.uniupo.pissir.connectedgames.match.model.MatchState;
import it.uniupo.pissir.connectedgames.match.model.PartecipantePartita;
import it.uniupo.pissir.connectedgames.match.model.Partita;

import java.time.Instant;
import java.util.List;

/** {@code incontroId} e {@code partecipanti} sono aggiunti rispetto a match-service.yaml. */
public record MatchResponse(Long idPartita, Long gameId, Instant dataOra, Integer durata, String risultato,
                            MatchMode modalita, MatchState stato, Long incontroId,
                            List<PartecipantePartita> partecipanti) {

    public static MatchResponse from(Partita match) {
        return new MatchResponse(match.getIdPartita(), match.getGameId(), match.getDataOra(), match.getDurata(),
                match.getRisultato(), match.getModalita(), match.getStato(), match.getIncontroId(),
                match.getPartecipanti());
    }
}
