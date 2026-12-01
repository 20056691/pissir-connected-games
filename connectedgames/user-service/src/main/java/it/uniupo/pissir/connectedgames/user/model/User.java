package it.uniupo.pissir.connectedgames.user.model;

/**
 * Utente della piattaforma; i sottotipi sono {@link Player} e {@link Admin}.
 * {@code passwordHash} è assente per gli account creati tramite provider esterno.
 * {@code statisticheVisibili} è aggiunto rispetto al diagramma: preferenza di visibilità delle
 * statistiche agli altri utenti (UC-33, UC-36); se non impostato vale {@code true}.
 */
public class User {

    private Long id;
    private String username;
    private String email;
    private String passwordHash;
    private String nome;
    private String bio;
    private String fotoProfilo;
    private UserStatus stato;
    private Boolean statisticheVisibili;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getNome() {
        return nome;
    }

    public void setNome(String nome) {
        this.nome = nome;
    }

    public String getBio() {
        return bio;
    }

    public void setBio(String bio) {
        this.bio = bio;
    }

    public String getFotoProfilo() {
        return fotoProfilo;
    }

    public void setFotoProfilo(String fotoProfilo) {
        this.fotoProfilo = fotoProfilo;
    }

    public UserStatus getStato() {
        return stato;
    }

    public void setStato(UserStatus stato) {
        this.stato = stato;
    }

    public Boolean getStatisticheVisibili() {
        return statisticheVisibili;
    }

    public void setStatisticheVisibili(Boolean statisticheVisibili) {
        this.statisticheVisibili = statisticheVisibili;
    }
}
