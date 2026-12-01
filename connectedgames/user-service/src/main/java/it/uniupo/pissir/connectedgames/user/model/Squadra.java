package it.uniupo.pissir.connectedgames.user.model;

import java.util.List;

/**
 * Squadra di giocatori (UC-17). Il primo elemento di {@code playerIds} è il capitano, cioè il
 * giocatore che ha creato la squadra. Con meno di due membri la squadra non è utilizzabile in
 * partite e tornei.
 */
public class Squadra {

    private Long idSquadra;
    private String nome;
    private List<Long> playerIds;

    public Long getIdSquadra() {
        return idSquadra;
    }

    public void setIdSquadra(Long idSquadra) {
        this.idSquadra = idSquadra;
    }

    public String getNome() {
        return nome;
    }

    public void setNome(String nome) {
        this.nome = nome;
    }

    public List<Long> getPlayerIds() {
        return playerIds;
    }

    public void setPlayerIds(List<Long> playerIds) {
        this.playerIds = playerIds;
    }
}
