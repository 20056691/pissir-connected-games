package it.uniupo.pissir.connectedgames.user.dto.auth;

public record LinkAccountRequest(String pendingToken, String password) {
}
