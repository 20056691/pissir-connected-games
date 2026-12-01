package it.uniupo.pissir.connectedgames.game.model;

import java.util.List;

/**
 * Tipologia di gioco del catalogo (UC-08). {@code regolamento} è la versione corrente.
 * {@code versioneRegolamento}, {@code sensori} e {@code attuatori} sono aggiunti rispetto al
 * diagramma: le versioni precedenti del regolamento restano memorizzate e immutabili.
 */
public class TipoGioco {

    private Long idTipoGioco;
    private String nome;
    private String descrizione;
    private Integer numeroContendenti;
    private String regolamento;
    private Integer versioneRegolamento;
    private List<Sensore> sensori;
    private List<Attuatore> attuatori;

    public Long getIdTipoGioco() {
        return idTipoGioco;
    }

    public void setIdTipoGioco(Long idTipoGioco) {
        this.idTipoGioco = idTipoGioco;
    }

    public String getNome() {
        return nome;
    }

    public void setNome(String nome) {
        this.nome = nome;
    }

    public String getDescrizione() {
        return descrizione;
    }

    public void setDescrizione(String descrizione) {
        this.descrizione = descrizione;
    }

    public Integer getNumeroContendenti() {
        return numeroContendenti;
    }

    public void setNumeroContendenti(Integer numeroContendenti) {
        this.numeroContendenti = numeroContendenti;
    }

    public String getRegolamento() {
        return regolamento;
    }

    public void setRegolamento(String regolamento) {
        this.regolamento = regolamento;
    }

    public Integer getVersioneRegolamento() {
        return versioneRegolamento;
    }

    public void setVersioneRegolamento(Integer versioneRegolamento) {
        this.versioneRegolamento = versioneRegolamento;
    }

    public List<Sensore> getSensori() {
        return sensori;
    }

    public void setSensori(List<Sensore> sensori) {
        this.sensori = sensori;
    }

    public List<Attuatore> getAttuatori() {
        return attuatori;
    }

    public void setAttuatori(List<Attuatore> attuatori) {
        this.attuatori = attuatori;
    }
}
