package it.uniupo.pissir.connectedgames.game.dto.locale;

import it.uniupo.pissir.connectedgames.game.model.Locale;
import it.uniupo.pissir.connectedgames.game.model.LocaleType;

/** {@code stato}, {@code adminId} e {@code area} sono aggiunti rispetto a game-service.yaml. */
public record LocaleResponse(Long localeId, String nome, String indirizzo, LocaleType tipo, String stato, Long adminId,
                             String area) {

    public static LocaleResponse from(Locale locale) {
        return new LocaleResponse(locale.getIdLocale(), locale.getNome(), locale.getIndirizzo(), locale.getTipo(),
                locale.getStato(), locale.getAdminId(), locale.getArea());
    }
}
