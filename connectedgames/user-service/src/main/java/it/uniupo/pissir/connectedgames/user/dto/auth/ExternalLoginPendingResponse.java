package it.uniupo.pissir.connectedgames.user.dto.auth;

public record ExternalLoginPendingResponse(ExternalLoginStep nextStep, String pendingToken, String email) {
}
