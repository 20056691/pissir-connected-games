package it.uniupo.pissir.connectedgames.tournament.model;

import java.time.Instant;
import java.util.List;

/**
 * Torneo su una tipologia di gioco (UC-26). Formato supportato: {@code ROUND_ROBIN} (girone
 * all'italiana). {@code scoringCriteria}: punti per esito, es. {@code VITTORIA=3;PAREGGIO=1;SCONFITTA=0};
 * {@code tiebreakCriteria}: criteri di spareggio in ordine, fra SCONTRO_DIRETTO, DIFFERENZA_RETI e
 * PUNTI_FATTI.
 *
 * <p>Aggiunti rispetto al diagramma: {@code maxPartecipanti} (posti disponibili, nessun limite se
 * assente), {@code regolamentoVersione} (versione del regolamento imposta alle partite del torneo),
 * {@code classifica} (classifica corrente in JSON, congelata alla chiusura) e
 * {@code classificaAggiornataIl}.
 */
public class Torneo {

    private Long idTorneo;
    private String nome;
    private Long gameTypeId;
    private TournamentMode modalita;
    private String format;
    private List<Long> localeIds;
    private Instant registrationStart;
    private Instant registrationEnd;
    private Instant dataInizio;
    private Instant dataFine;
    private String scoringCriteria;
    private String tiebreakCriteria;
    private TournamentState stato;
    private Integer maxPartecipanti;
    private Integer regolamentoVersione;
    private String classifica;
    private Instant classificaAggiornataIl;

    public Long getIdTorneo() {
        return idTorneo;
    }

    public void setIdTorneo(Long idTorneo) {
        this.idTorneo = idTorneo;
    }

    public String getNome() {
        return nome;
    }

    public void setNome(String nome) {
        this.nome = nome;
    }

    public Long getGameTypeId() {
        return gameTypeId;
    }

    public void setGameTypeId(Long gameTypeId) {
        this.gameTypeId = gameTypeId;
    }

    public TournamentMode getModalita() {
        return modalita;
    }

    public void setModalita(TournamentMode modalita) {
        this.modalita = modalita;
    }

    public String getFormat() {
        return format;
    }

    public void setFormat(String format) {
        this.format = format;
    }

    public List<Long> getLocaleIds() {
        return localeIds;
    }

    public void setLocaleIds(List<Long> localeIds) {
        this.localeIds = localeIds;
    }

    public Instant getRegistrationStart() {
        return registrationStart;
    }

    public void setRegistrationStart(Instant registrationStart) {
        this.registrationStart = registrationStart;
    }

    public Instant getRegistrationEnd() {
        return registrationEnd;
    }

    public void setRegistrationEnd(Instant registrationEnd) {
        this.registrationEnd = registrationEnd;
    }

    public Instant getDataInizio() {
        return dataInizio;
    }

    public void setDataInizio(Instant dataInizio) {
        this.dataInizio = dataInizio;
    }

    public Instant getDataFine() {
        return dataFine;
    }

    public void setDataFine(Instant dataFine) {
        this.dataFine = dataFine;
    }

    public String getScoringCriteria() {
        return scoringCriteria;
    }

    public void setScoringCriteria(String scoringCriteria) {
        this.scoringCriteria = scoringCriteria;
    }

    public String getTiebreakCriteria() {
        return tiebreakCriteria;
    }

    public void setTiebreakCriteria(String tiebreakCriteria) {
        this.tiebreakCriteria = tiebreakCriteria;
    }

    public TournamentState getStato() {
        return stato;
    }

    public void setStato(TournamentState stato) {
        this.stato = stato;
    }

    public Integer getMaxPartecipanti() {
        return maxPartecipanti;
    }

    public void setMaxPartecipanti(Integer maxPartecipanti) {
        this.maxPartecipanti = maxPartecipanti;
    }

    public Integer getRegolamentoVersione() {
        return regolamentoVersione;
    }

    public void setRegolamentoVersione(Integer regolamentoVersione) {
        this.regolamentoVersione = regolamentoVersione;
    }

    public String getClassifica() {
        return classifica;
    }

    public void setClassifica(String classifica) {
        this.classifica = classifica;
    }

    public Instant getClassificaAggiornataIl() {
        return classificaAggiornataIl;
    }

    public void setClassificaAggiornataIl(Instant classificaAggiornataIl) {
        this.classificaAggiornataIl = classificaAggiornataIl;
    }
}
