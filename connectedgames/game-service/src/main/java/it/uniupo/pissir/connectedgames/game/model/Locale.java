package it.uniupo.pissir.connectedgames.game.model;

/**
 * Locale registrato sulla piattaforma (UC-06). {@code stato} ({@code ATTIVO} o {@code DISMESSO})
 * e {@code adminId} (amministratore di locale) sono aggiunti rispetto al diagramma, come
 * {@code area} (città o regione, facoltativa), che filtra le statistiche globali e la leaderboard
 * (UC-35, UC-36).
 */
public class Locale {

    private Long idLocale;
    private String nome;
    private String indirizzo;
    private LocaleType tipo;
    private String stato;
    private Long adminId;
    private String area;

    public Long getIdLocale() {
        return idLocale;
    }

    public void setIdLocale(Long idLocale) {
        this.idLocale = idLocale;
    }

    public String getNome() {
        return nome;
    }

    public void setNome(String nome) {
        this.nome = nome;
    }

    public String getIndirizzo() {
        return indirizzo;
    }

    public void setIndirizzo(String indirizzo) {
        this.indirizzo = indirizzo;
    }

    public LocaleType getTipo() {
        return tipo;
    }

    public void setTipo(LocaleType tipo) {
        this.tipo = tipo;
    }

    public String getStato() {
        return stato;
    }

    public void setStato(String stato) {
        this.stato = stato;
    }

    public Long getAdminId() {
        return adminId;
    }

    public void setAdminId(Long adminId) {
        this.adminId = adminId;
    }

    public String getArea() {
        return area;
    }

    public void setArea(String area) {
        this.area = area;
    }
}
