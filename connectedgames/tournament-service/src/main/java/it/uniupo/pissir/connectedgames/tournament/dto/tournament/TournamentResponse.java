package it.uniupo.pissir.connectedgames.tournament.dto.tournament;

import it.uniupo.pissir.connectedgames.tournament.model.Torneo;
import it.uniupo.pissir.connectedgames.tournament.model.TournamentMode;
import it.uniupo.pissir.connectedgames.tournament.model.TournamentState;

import java.time.Instant;
import java.util.List;

/** {@code maxPartecipanti} e {@code regolamentoVersione} sono aggiunti rispetto a tournament-service.yaml. */
public record TournamentResponse(Long tournamentId, String name, Long gameTypeId, String format, TournamentMode mode,
                                 List<Long> localeIds, Instant registrationStart, Instant registrationEnd,
                                 Instant startDate, Instant endDate, String scoringCriteria, String tiebreakCriteria,
                                 TournamentState state, Integer maxPartecipanti, Integer regolamentoVersione) {

    public static TournamentResponse from(Torneo tournament) {
        return new TournamentResponse(tournament.getIdTorneo(), tournament.getNome(), tournament.getGameTypeId(),
                tournament.getFormat(), tournament.getModalita(), tournament.getLocaleIds(),
                tournament.getRegistrationStart(), tournament.getRegistrationEnd(), tournament.getDataInizio(),
                tournament.getDataFine(), tournament.getScoringCriteria(), tournament.getTiebreakCriteria(),
                tournament.getStato(), tournament.getMaxPartecipanti(), tournament.getRegolamentoVersione());
    }
}
