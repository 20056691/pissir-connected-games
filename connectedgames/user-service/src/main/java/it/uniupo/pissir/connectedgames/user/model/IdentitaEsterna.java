package it.uniupo.pissir.connectedgames.user.model;

import java.time.Instant;

/** Identità presso un provider esterno collegata a un account (UC-03). */
public class IdentitaEsterna {

    private Long id;
    private Long userId;
    private String provider;
    private String subject;
    private String email;
    private Instant dataCollegamento;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public Instant getDataCollegamento() {
        return dataCollegamento;
    }

    public void setDataCollegamento(Instant dataCollegamento) {
        this.dataCollegamento = dataCollegamento;
    }
}
