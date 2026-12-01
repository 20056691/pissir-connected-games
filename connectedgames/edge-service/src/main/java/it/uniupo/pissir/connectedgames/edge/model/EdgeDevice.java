package it.uniupo.pissir.connectedgames.edge.model;

import java.time.Instant;

/**
 * Dispositivo edge di un locale (UC-07). {@code stato}: ONLINE, OFFLINE, DEGRADATO, GUASTO oppure
 * REVOCATO (credenziali revocate, aggiunto rispetto al diagramma). {@code configurationVersion} è
 * l'ultima versione di configurazione confermata dall'edge.
 */
public class EdgeDevice {

    private Long idEdge;
    private Long localeId;
    private String stato;
    private Boolean modalitaOffline;
    private Instant ultimaConnessione;
    private String configurationVersion;

    public Long getIdEdge() {
        return idEdge;
    }

    public void setIdEdge(Long idEdge) {
        this.idEdge = idEdge;
    }

    public Long getLocaleId() {
        return localeId;
    }

    public void setLocaleId(Long localeId) {
        this.localeId = localeId;
    }

    public String getStato() {
        return stato;
    }

    public void setStato(String stato) {
        this.stato = stato;
    }

    public Boolean getModalitaOffline() {
        return modalitaOffline;
    }

    public void setModalitaOffline(Boolean modalitaOffline) {
        this.modalitaOffline = modalitaOffline;
    }

    public Instant getUltimaConnessione() {
        return ultimaConnessione;
    }

    public void setUltimaConnessione(Instant ultimaConnessione) {
        this.ultimaConnessione = ultimaConnessione;
    }

    public String getConfigurationVersion() {
        return configurationVersion;
    }

    public void setConfigurationVersion(String configurationVersion) {
        this.configurationVersion = configurationVersion;
    }
}
