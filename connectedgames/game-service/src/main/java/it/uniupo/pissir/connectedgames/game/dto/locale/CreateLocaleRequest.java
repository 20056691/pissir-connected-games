package it.uniupo.pissir.connectedgames.game.dto.locale;

import it.uniupo.pissir.connectedgames.game.model.LocaleType;

/** {@code adminId} e {@code area} sono aggiunti rispetto a game-service.yaml. */
public record CreateLocaleRequest(String nome, String indirizzo, LocaleType tipo, Long adminId, String area) {
}
