package it.uniupo.pissir.connectedgames.match.model;

import java.time.Instant;

/**
 * Evento di una partita (UC-20). Gli eventi di gioco arrivano dall'edge con numero di sequenza e
 * istante di rilevazione; per convenzione {@code valore} indica la postazione (1, 2, ...) del
 * contendente a cui l'evento si riferisce. Gli eventi registrati dal server (sospensione,
 * ripresa, correzione, termine, annullamento) non hanno {@code edgeId} né {@code sequenceNumber}.
 */
public class EventoPartita {

    private Long idEvento;
    private Long matchId;
    private Long edgeId;
    private Instant timestamp;
    private Integer sequenceNumber;
    private String tipo;
    private String valore;

    public Long getIdEvento() {
        return idEvento;
    }

    public void setIdEvento(Long idEvento) {
        this.idEvento = idEvento;
    }

    public Long getMatchId() {
        return matchId;
    }

    public void setMatchId(Long matchId) {
        this.matchId = matchId;
    }

    public Long getEdgeId() {
        return edgeId;
    }

    public void setEdgeId(Long edgeId) {
        this.edgeId = edgeId;
    }

    public Instant getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(Instant timestamp) {
        this.timestamp = timestamp;
    }

    public Integer getSequenceNumber() {
        return sequenceNumber;
    }

    public void setSequenceNumber(Integer sequenceNumber) {
        this.sequenceNumber = sequenceNumber;
    }

    public String getTipo() {
        return tipo;
    }

    public void setTipo(String tipo) {
        this.tipo = tipo;
    }

    public String getValore() {
        return valore;
    }

    public void setValore(String valore) {
        this.valore = valore;
    }
}
