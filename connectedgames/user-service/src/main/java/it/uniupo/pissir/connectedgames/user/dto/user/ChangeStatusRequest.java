package it.uniupo.pissir.connectedgames.user.dto.user;

import it.uniupo.pissir.connectedgames.user.model.UserStatus;

/** Corpo di {@code PUT /users/{id}/status} (UC-05); aggiunto rispetto a diagramma e user-service.yaml. */
public record ChangeStatusRequest(UserStatus stato) {
}
