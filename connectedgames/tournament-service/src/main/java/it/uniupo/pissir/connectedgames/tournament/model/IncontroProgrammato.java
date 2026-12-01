package it.uniupo.pissir.connectedgames.tournament.model;

import java.time.Instant;
import java.util.List;

/**
 * Incontro del calendario del torneo (UC-28). {@code contenderIds} sono i due contendenti
 * (giocatori o squadre); la partita che lo realizza ha {@code incontroId} uguale a
 * {@code idIncontro}. {@code tournamentId} è aggiunto rispetto al diagramma.
 */
public class IncontroProgrammato {

    private Long idIncontro;
    private Long tournamentId;
    private List<Long> contenderIds;
    private Long localeId;
    private Instant dataOra;
    private MatchScheduleState stato;

    public Long getIdIncontro() {
        return idIncontro;
    }

    public void setIdIncontro(Long idIncontro) {
        this.idIncontro = idIncontro;
    }

    public Long getTournamentId() {
        return tournamentId;
    }

    public void setTournamentId(Long tournamentId) {
        this.tournamentId = tournamentId;
    }

    public List<Long> getContenderIds() {
        return contenderIds;
    }

    public void setContenderIds(List<Long> contenderIds) {
        this.contenderIds = contenderIds;
    }

    public Long getLocaleId() {
        return localeId;
    }

    public void setLocaleId(Long localeId) {
        this.localeId = localeId;
    }

    public Instant getDataOra() {
        return dataOra;
    }

    public void setDataOra(Instant dataOra) {
        this.dataOra = dataOra;
    }

    public MatchScheduleState getStato() {
        return stato;
    }

    public void setStato(MatchScheduleState stato) {
        this.stato = stato;
    }
}
