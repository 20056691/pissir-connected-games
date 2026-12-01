package it.uniupo.pissir.connectedgames.game.model;

/** Attuatore o display previsto da una tipologia di gioco (UC-09). */
public class Attuatore {

    private Long idAttuatore;
    private String tipo;
    private String stato;
    private String descrizione;
    private Boolean emulato;

    public Long getIdAttuatore() {
        return idAttuatore;
    }

    public void setIdAttuatore(Long idAttuatore) {
        this.idAttuatore = idAttuatore;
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
}
