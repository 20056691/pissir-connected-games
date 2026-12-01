package it.uniupo.pissir.connectedgames.user.dto.user;

import it.uniupo.pissir.connectedgames.user.model.Role;

/**
 * Corpo di {@code PUT /users/{id}/role} (UC-05); aggiunto rispetto a diagramma e user-service.yaml.
 * {@code role} assente o {@code null} riporta l'utente a giocatore.
 */
public record ChangeRoleRequest(Role role) {
}
