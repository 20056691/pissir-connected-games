package it.uniupo.pissir.connectedgames.statistics.model;

/**
 * Aggregato mensile di un indicatore, ricalcolato dalle partite terminate (UC-33..UC-36).
 * {@code periodoRiferimento} è il mese {@code AAAA-MM}: anni e periodo complessivo si ottengono
 * combinando i mesi.
 *
 * <p>La riga riguarda un giocatore ({@code playerId}), una squadra ({@code teamId}) oppure un gioco
 * del locale ({@code gameId}); {@code teamId} e {@code gameId} sono aggiunti rispetto al diagramma.
 */
public class Statistica {

    private Long idStatistica;
    private Long playerId;
    private Long teamId;
    private Long localeId;
    private Long gameId;
    private Long gameTypeId;
    private StatisticType tipo;
    private Double valore;
    private String periodoRiferimento;

    public Long getIdStatistica() {
        return idStatistica;
    }

    public void setIdStatistica(Long idStatistica) {
        this.idStatistica = idStatistica;
    }

    public Long getPlayerId() {
        return playerId;
    }

    public void setPlayerId(Long playerId) {
        this.playerId = playerId;
    }

    public Long getTeamId() {
        return teamId;
    }

    public void setTeamId(Long teamId) {
        this.teamId = teamId;
    }

    public Long getLocaleId() {
        return localeId;
    }

    public void setLocaleId(Long localeId) {
        this.localeId = localeId;
    }

    public Long getGameId() {
        return gameId;
    }

    public void setGameId(Long gameId) {
        this.gameId = gameId;
    }

    public Long getGameTypeId() {
        return gameTypeId;
    }

    public void setGameTypeId(Long gameTypeId) {
        this.gameTypeId = gameTypeId;
    }

    public StatisticType getTipo() {
        return tipo;
    }

    public void setTipo(StatisticType tipo) {
        this.tipo = tipo;
    }

    public Double getValore() {
        return valore;
    }

    public void setValore(Double valore) {
        this.valore = valore;
    }

    public String getPeriodoRiferimento() {
        return periodoRiferimento;
    }

    public void setPeriodoRiferimento(String periodoRiferimento) {
        this.periodoRiferimento = periodoRiferimento;
    }
}
