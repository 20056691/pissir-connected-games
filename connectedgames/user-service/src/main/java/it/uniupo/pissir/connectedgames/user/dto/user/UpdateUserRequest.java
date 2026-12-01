package it.uniupo.pissir.connectedgames.user.dto.user;

/** {@code statisticheVisibili} è aggiunto rispetto a user-service.yaml; se assente resta invariato. */
public record UpdateUserRequest(String nome, String bio, String fotoProfilo, Boolean statisticheVisibili) {
}
