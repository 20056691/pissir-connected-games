package it.uniupo.pissir.connectedgames.match.model;

import java.time.Instant;
import java.util.List;

/**
 * Partita giocata su un gioco installato (UC-19). {@code durata} sono i secondi fra avvio e
 * termine; {@code risultato} sono i punteggi dei partecipanti separati da "-" (es. "10-7").
 * {@code regolamentoVersione} e {@code regolamento} (copia congelata all'avvio) sono aggiunti
 * rispetto al diagramma; {@code partecipanti} realizza l'associazione con PartecipantePartita.
 */
public class Partita {

    private Long idPartita;
    private Long gameId;
    private Long incontroId;
    private MatchMode modalita;
    private Instant dataOra;
    private Integer durata;
    private String risultato;
    private MatchState stato;
    private Integer regolamentoVersione;
    private String regolamento;
    private List<PartecipantePartita> partecipanti;

    public Long getIdPartita() {
        return idPartita;
    }

    public void setIdPartita(Long idPartita) {
        this.idPartita = idPartita;
    }

    public Long getGameId() {
        return gameId;
    }

    public void setGameId(Long gameId) {
        this.gameId = gameId;
    }

    public Long getIncontroId() {
        return incontroId;
    }

    public void setIncontroId(Long incontroId) {
        this.incontroId = incontroId;
    }

    public MatchMode getModalita() {
        return modalita;
    }

    public void setModalita(MatchMode modalita) {
        this.modalita = modalita;
    }

    public Instant getDataOra() {
        return dataOra;
    }

    public void setDataOra(Instant dataOra) {
        this.dataOra = dataOra;
    }

    public Integer getDurata() {
        return durata;
    }

    public void setDurata(Integer durata) {
        this.durata = durata;
    }

    public String getRisultato() {
        return risultato;
    }

    public void setRisultato(String risultato) {
        this.risultato = risultato;
    }

    public MatchState getStato() {
        return stato;
    }

    public void setStato(MatchState stato) {
        this.stato = stato;
    }

    public Integer getRegolamentoVersione() {
        return regolamentoVersione;
    }

    public void setRegolamentoVersione(Integer regolamentoVersione) {
        this.regolamentoVersione = regolamentoVersione;
    }

    public String getRegolamento() {
        return regolamento;
    }

    public void setRegolamento(String regolamento) {
        this.regolamento = regolamento;
    }

    public List<PartecipantePartita> getPartecipanti() {
        return partecipanti;
    }

    public void setPartecipanti(List<PartecipantePartita> partecipanti) {
        this.partecipanti = partecipanti;
    }
}
