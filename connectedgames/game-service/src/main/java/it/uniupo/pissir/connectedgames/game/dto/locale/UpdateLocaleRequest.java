package it.uniupo.pissir.connectedgames.game.dto.locale;

import it.uniupo.pissir.connectedgames.game.model.LocaleType;

/** {@code stato}, {@code adminId} e {@code area} sono aggiunti rispetto a game-service.yaml. */
public record UpdateLocaleRequest(String nome, String indirizzo, LocaleType tipo, String stato, Long adminId,
                                  String area) {
}
