package it.uniupo.pissir.connectedgames.game.dto.game;

public record InstallGameRequest(Long gameTypeId, Long localeId, Long edgeId, String code, String label) {
}
