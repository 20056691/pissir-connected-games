package it.uniupo.pissir.connectedgames.game.dto.game;

import it.uniupo.pissir.connectedgames.game.model.GiocoInstallato;

/** {@code configuration} e {@code content} sono aggiunti rispetto a game-service.yaml. */
public record GameResponse(Long gameId, Long gameTypeId, Long localeId, Long edgeId, String nome,
                           String codice, String label, String stato, String configuration, String content) {

    public static GameResponse from(GiocoInstallato game) {
        return new GameResponse(game.getIdGioco(), game.getGameTypeId(), game.getLocaleId(), game.getEdgeId(),
                game.getNome(), game.getCodice(), game.getLabel(), game.getStato(),
                game.getConfigurazione(), game.getContenutoDisplay());
    }
}
