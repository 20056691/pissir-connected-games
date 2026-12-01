package it.uniupo.pissir.connectedgames.game.dto.gametype;

import it.uniupo.pissir.connectedgames.game.model.Attuatore;
import it.uniupo.pissir.connectedgames.game.model.Sensore;

import java.util.List;

public record ConfigureComponentsRequest(Long gameTypeId, List<Sensore> sensors, List<Attuatore> actuators) {
}
