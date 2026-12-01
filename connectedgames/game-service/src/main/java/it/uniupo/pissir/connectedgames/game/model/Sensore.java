package it.uniupo.pissir.connectedgames.game.model;

/**
 * Sensore previsto da una tipologia di gioco (UC-09); {@code tipo} è il tipo di evento prodotto.
 * {@code obbligatorio} è aggiunto rispetto al diagramma.
 */
public class Sensore {

    private Long idSensore;
    private String tipo;
    private String stato;
    private String descrizione;
    private Boolean emulato;
    private Boolean obbligatorio;

    public Long getIdSensore() {
        return idSensore;
    }

    public void setIdSensore(Long idSensore) {
        this.idSensore = idSensore;
    }

    public String getTipo() {
        return tipo;
    }

    public void setTipo(String tipo) {
        this.tipo = tipo;
    }

    public String getStato() {
        return stato;
    }

    public void setStato(String stato) {
        this.stato = stato;
    }

    public String getDescrizione() {
        return descrizione;
    }

    public void setDescrizione(String descrizione) {
        this.descrizione = descrizione;
    }

    public Boolean getEmulato() {
        return emulato;
    }

    public void setEmulato(Boolean emulato) {
        this.emulato = emulato;
    }

    public Boolean getObbligatorio() {
        return obbligatorio;
    }

    public void setObbligatorio(Boolean obbligatorio) {
        this.obbligatorio = obbligatorio;
    }
}
