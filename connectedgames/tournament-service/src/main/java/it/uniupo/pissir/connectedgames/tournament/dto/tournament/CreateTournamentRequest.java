package it.uniupo.pissir.connectedgames.tournament.dto.tournament;

import it.uniupo.pissir.connectedgames.tournament.model.TournamentMode;

import java.time.Instant;
import java.util.List;

/**
 * {@code maxPartecipanti} e {@code regolamentoVersione} (se assente, la versione corrente della
 * tipologia) sono aggiunti rispetto a tournament-service.yaml.
 */
public record CreateTournamentRequest(String nome, Long gameTypeId, String format, TournamentMode mode,
                                      List<Long> localeIds, Instant registrationStart, Instant registrationEnd,
                                      Instant startDate, Instant endDate, String scoringCriteria,
                                      String tiebreakCriteria, Integer maxPartecipanti, Integer regolamentoVersione) {
}
