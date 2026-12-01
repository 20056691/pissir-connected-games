package it.uniupo.pissir.connectedgames.tournament.dto.registration;

import it.uniupo.pissir.connectedgames.tournament.model.RegistrationType;

/** {@code participantId}: il giocatore che si iscrive oppure la squadra, secondo {@code tipo}. */
public record CreateRegistrationRequest(Long participantId, RegistrationType tipo) {
}
