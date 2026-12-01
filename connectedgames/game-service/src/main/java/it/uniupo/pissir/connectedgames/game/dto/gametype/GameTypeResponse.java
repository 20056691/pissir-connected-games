package it.uniupo.pissir.connectedgames.game.dto.gametype;

import it.uniupo.pissir.connectedgames.game.model.Attuatore;
import it.uniupo.pissir.connectedgames.game.model.Sensore;
import it.uniupo.pissir.connectedgames.game.model.TipoGioco;

import java.util.List;

/** {@code versioneRegolamento}, {@code sensors} e {@code actuators} sono aggiunti rispetto a game-service.yaml. */
public record GameTypeResponse(Long gameTypeId, String nome, String descrizione, Integer numeroContendenti,
                               String regolamento, Integer versioneRegolamento,
                               List<Sensore> sensors, List<Attuatore> actuators) {

    public static GameTypeResponse from(TipoGioco gameType) {
        return new GameTypeResponse(gameType.getIdTipoGioco(), gameType.getNome(), gameType.getDescrizione(),
                gameType.getNumeroContendenti(), gameType.getRegolamento(), gameType.getVersioneRegolamento(),
                gameType.getSensori(), gameType.getAttuatori());
    }
}
