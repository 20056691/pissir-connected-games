package it.uniupo.pissir.connectedgames.user.controller;

import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import it.uniupo.pissir.connectedgames.user.dto.auth.CompleteRegistrationRequest;
import it.uniupo.pissir.connectedgames.user.dto.auth.JwtResponse;
import it.uniupo.pissir.connectedgames.user.dto.auth.LinkAccountRequest;
import it.uniupo.pissir.connectedgames.user.dto.auth.LoginRequest;
import it.uniupo.pissir.connectedgames.user.dto.auth.OAuth2CallbackRequest;
import it.uniupo.pissir.connectedgames.user.dto.user.UserResponse;
import it.uniupo.pissir.connectedgames.user.service.AuthenticationService;

import java.sql.SQLException;

/** Endpoint {@code /auth} (tag AuthenticationController di user-service.yaml). */
public class AuthenticationController {

    private static final String BEARER = "Bearer ";

    private final AuthenticationService authenticationService;

    public AuthenticationController(AuthenticationService authenticationService) {
        this.authenticationService = authenticationService;
    }

    /** POST /auth/login: accesso pubblico (UC-02). */
    public void login(Context ctx) throws SQLException {
        LoginRequest request = ctx.bodyAsClass(LoginRequest.class);
        if (request == null) {
            throw new BadRequestResponse("Credenziali mancanti.");
        }
        ctx.json(authenticationService.login(request.email(), request.password()));
    }

    /** POST /auth/logout (UC-02, UC-03). */
    public void logout(Context ctx) throws SQLException {
        authenticationService.logout(bearerToken(ctx));
        ctx.status(204);
    }

    /** GET /auth/validate: usato dagli altri microservizi per autorizzare le richieste (UC-02). */
    public void validateToken(Context ctx) throws SQLException {
        ctx.json(UserResponse.from(authenticationService.validateToken(bearerToken(ctx))));
    }

    /** POST /auth/refresh: nuovo JWT con i dati correnti, ad esempio dopo un cambio di ruolo (UC-05). */
    public void refresh(Context ctx) throws SQLException {
        ctx.json(authenticationService.refresh(bearerToken(ctx)));
    }

    /** GET /auth/providers: accesso pubblico (UC-03). */
    public void getProviders(Context ctx) {
        ctx.json(authenticationService.getProviders());
    }

    /** GET /auth/oauth2/{provider}/authorize: reindirizza al provider (UC-03, passo 1). */
    public void authorize(Context ctx) {
        ctx.redirect(authenticationService.authorize(ctx.pathParam("provider")), HttpStatus.FOUND);
    }

    /** POST /auth/oauth2/{provider}/callback: 200 con il JWT oppure 202 con il passo successivo (UC-03). */
    public void handleCallback(Context ctx) throws SQLException {
        OAuth2CallbackRequest request = ctx.bodyAsClass(OAuth2CallbackRequest.class);
        Object result = authenticationService.handleCallback(ctx.pathParam("provider"), request);
        ctx.status(result instanceof JwtResponse ? 200 : 202).json(result);
    }

    /** POST /auth/oauth2/link (UC-03, recapito già usato da un account locale). */
    public void confirmLink(Context ctx) throws SQLException {
        LinkAccountRequest request = ctx.bodyAsClass(LinkAccountRequest.class);
        ctx.json(authenticationService.confirmLink(request));
    }

    /** POST /auth/oauth2/register (UC-01 tramite provider esterno, UC-03 passo 4). */
    public void completeRegistration(Context ctx) throws SQLException {
        CompleteRegistrationRequest request = ctx.bodyAsClass(CompleteRegistrationRequest.class);
        ctx.status(201).json(authenticationService.completeRegistration(request));
    }

    private static String bearerToken(Context ctx) {
        String header = ctx.header("Authorization");
        if (header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return null;
        }
        return header.substring(BEARER.length()).trim();
    }
}
