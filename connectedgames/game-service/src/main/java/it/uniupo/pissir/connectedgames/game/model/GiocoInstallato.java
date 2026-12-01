package it.uniupo.pissir.connectedgames.game.model;

/**
 * Esemplare fisico di una tipologia di gioco installato in un locale (UC-11).
 * {@code stato}: {@code DISPONIBILE}, {@code OCCUPATO}, {@code MANUTENZIONE},
 * {@code FUORI_SERVIZIO} o {@code DISMESSO}. {@code configurazione} e
 * {@code contenutoDisplay} sono aggiunti rispetto al diagramma.
 */
public class GiocoInstallato {

    private Long idGioco;
    private String nome;
    private String codice;
    private String label;
    private String stato;
    private Long gameTypeId;
    private Long localeId;
    private Long edgeId;
    private String configurazione;
    private String contenutoDisplay;

    public Long getIdGioco() {
        return idGioco;
    }

    public void setIdGioco(Long idGioco) {
        this.idGioco = idGioco;
    }

    public String getNome() {
        return nome;
    }

    public void setNome(String nome) {
        this.nome = nome;
    }

    public String getCodice() {
        return codice;
    }

    public void setCodice(String codice) {
        this.codice = codice;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    public String getStato() {
        return stato;
    }

    public void setStato(String stato) {
        this.stato = stato;
    }

    public Long getGameTypeId() {
        return gameTypeId;
    }

    public void setGameTypeId(Long gameTypeId) {
        this.gameTypeId = gameTypeId;
    }

    public Long getLocaleId() {
        return localeId;
    }

    public void setLocaleId(Long localeId) {
        this.localeId = localeId;
    }

    public Long getEdgeId() {
        return edgeId;
    }

    public void setEdgeId(Long edgeId) {
        this.edgeId = edgeId;
    }

    public String getConfigurazione() {
        return configurazione;
    }

    public void setConfigurazione(String configurazione) {
        this.configurazione = configurazione;
    }

    public String getContenutoDisplay() {
        return contenutoDisplay;
    }

    public void setContenutoDisplay(String contenutoDisplay) {
        this.contenutoDisplay = contenutoDisplay;
    }
}
