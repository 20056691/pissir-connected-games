package it.uniupo.pissir.connectedgames.user.dto.auth;

public record OAuth2CallbackRequest(String code, String state) {
}
