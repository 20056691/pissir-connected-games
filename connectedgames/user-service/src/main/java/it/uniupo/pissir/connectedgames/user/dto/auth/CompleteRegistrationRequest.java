package it.uniupo.pissir.connectedgames.user.dto.auth;

public record CompleteRegistrationRequest(String pendingToken, String username) {
}
