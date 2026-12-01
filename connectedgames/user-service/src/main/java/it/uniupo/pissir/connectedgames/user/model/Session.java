package it.uniupo.pissir.connectedgames.user.model;

import java.time.Instant;

/** Sessione aperta con il login; {@code token} è il JWT rilasciato all'utente. */
public class Session {

    private Long id;
    private String token;
    private Long userId;
    private Instant scadenza;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Instant getScadenza() {
        return scadenza;
    }

    public void setScadenza(Instant scadenza) {
        this.scadenza = scadenza;
    }
}
