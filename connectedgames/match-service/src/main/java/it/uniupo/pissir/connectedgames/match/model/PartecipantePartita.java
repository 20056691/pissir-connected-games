package it.uniupo.pissir.connectedgames.match.model;

import java.util.List;

/**
 * Contendente di una partita: un giocatore, una squadra oppure un ospite ({@code participantId}
 * assente). {@code playerIds} è la composizione congelata all'avvio. La posizione nella lista dei
 * partecipanti della partita è la postazione (1, 2, ...).
 * {@code punteggio} ed {@code esito} sono aggiunti rispetto al diagramma.
 */
public class PartecipantePartita {

    private Long idPartecipante;
    private Long participantId;
    private List<Long> playerIds;
    private Integer punteggio;
    private String esito;

    public Long getIdPartecipante() {
        return idPartecipante;
    }

    public void setIdPartecipante(Long idPartecipante) {
        this.idPartecipante = idPartecipante;
    }

    public Long getParticipantId() {
        return participantId;
    }

    public void setParticipantId(Long participantId) {
        this.participantId = participantId;
    }

    public List<Long> getPlayerIds() {
        return playerIds;
    }

    public void setPlayerIds(List<Long> playerIds) {
        this.playerIds = playerIds;
    }

    public Integer getPunteggio() {
        return punteggio;
    }

    public void setPunteggio(Integer punteggio) {
        this.punteggio = punteggio;
    }

    public String getEsito() {
        return esito;
    }

    public void setEsito(String esito) {
        this.esito = esito;
    }
}
