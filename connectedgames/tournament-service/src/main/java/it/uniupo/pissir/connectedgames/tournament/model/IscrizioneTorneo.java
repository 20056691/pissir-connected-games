package it.uniupo.pissir.connectedgames.tournament.model;

import java.time.Instant;

/**
 * Iscrizione di un giocatore o di una squadra a un torneo (UC-27). {@code tournamentId} e
 * {@code participantName} (nickname o nome della squadra, salvato all'iscrizione per la
 * classifica) sono aggiunti rispetto al diagramma.
 */
public class IscrizioneTorneo {

    private Long idIscrizione;
    private Long tournamentId;
    private Long participantId;
    private String participantName;
    private RegistrationType tipo;
    private RegistrationState stato;
    private Instant dataIscrizione;

    public Long getIdIscrizione() {
        return idIscrizione;
    }

    public void setIdIscrizione(Long idIscrizione) {
        this.idIscrizione = idIscrizione;
    }

    public Long getTournamentId() {
        return tournamentId;
    }

    public void setTournamentId(Long tournamentId) {
        this.tournamentId = tournamentId;
    }

    public Long getParticipantId() {
        return participantId;
    }

    public void setParticipantId(Long participantId) {
        this.participantId = participantId;
    }

    public String getParticipantName() {
        return participantName;
    }

    public void setParticipantName(String participantName) {
        this.participantName = participantName;
    }

    public RegistrationType getTipo() {
        return tipo;
    }

    public void setTipo(RegistrationType tipo) {
        this.tipo = tipo;
    }

    public RegistrationState getStato() {
        return stato;
    }

    public void setStato(RegistrationState stato) {
        this.stato = stato;
    }

    public Instant getDataIscrizione() {
        return dataIscrizione;
    }

    public void setDataIscrizione(Instant dataIscrizione) {
        this.dataIscrizione = dataIscrizione;
    }
}
