package it.uniupo.pissir.connectedgames.tournament.dto.registration;

import it.uniupo.pissir.connectedgames.tournament.model.IscrizioneTorneo;
import it.uniupo.pissir.connectedgames.tournament.model.RegistrationState;
import it.uniupo.pissir.connectedgames.tournament.model.RegistrationType;

import java.time.Instant;

public record RegistrationResponse(Long registrationId, Long tournamentId, Long participantId, RegistrationType tipo,
                                   RegistrationState stato, Instant dataIscrizione) {

    public static RegistrationResponse from(IscrizioneTorneo registration) {
        return new RegistrationResponse(registration.getIdIscrizione(), registration.getTournamentId(),
                registration.getParticipantId(), registration.getTipo(), registration.getStato(),
                registration.getDataIscrizione());
    }
}
