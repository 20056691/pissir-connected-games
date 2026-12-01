package it.uniupo.pissir.connectedgames.user.controller;

import io.javalin.http.BadRequestResponse;
import io.javalin.http.ConflictResponse;
import io.javalin.http.Context;
import io.javalin.http.ForbiddenResponse;
import it.uniupo.pissir.connectedgames.user.dto.user.ChangeRoleRequest;
import it.uniupo.pissir.connectedgames.user.dto.user.ChangeStatusRequest;
import it.uniupo.pissir.connectedgames.user.dto.user.RegisterUserRequest;
import it.uniupo.pissir.connectedgames.user.dto.user.UpdateUserRequest;
import it.uniupo.pissir.connectedgames.user.dto.user.UserResponse;
import it.uniupo.pissir.connectedgames.user.model.Admin;
import it.uniupo.pissir.connectedgames.user.model.Role;
import it.uniupo.pissir.connectedgames.user.model.User;
import it.uniupo.pissir.connectedgames.user.service.AuthenticationService;
import it.uniupo.pissir.connectedgames.user.service.UserService;

import java.sql.SQLException;
import java.util.List;

/** Endpoint {@code /users} (tag UserController di user-service.yaml). */
public class UserController {

    private static final String BEARER = "Bearer ";

    private final UserService userService;
    private final AuthenticationService authenticationService;

    public UserController(UserService userService, AuthenticationService authenticationService) {
        this.userService = userService;
        this.authenticationService = authenticationService;
    }

    /** POST /users: accesso pubblico (UC-01). */
    public void registerUser(Context ctx) throws SQLException {
        RegisterUserRequest request = ctx.bodyAsClass(RegisterUserRequest.class);
        User user = userService.registerUser(request);
        ctx.status(201).json(UserResponse.from(user));
    }

    /** GET /users/{id} (UC-04, UC-05). */
    public void getUser(Context ctx) throws SQLException {
        currentUser(ctx);
        ctx.json(UserResponse.from(userService.getUser(idParam(ctx))));
    }

    /** GET /users: riservato all'amministratore di piattaforma (UC-05). */
    public void getUsers(Context ctx) throws SQLException {
        if (!isPlatformAdmin(currentUser(ctx))) {
            throw new ForbiddenResponse("Operazione riservata all'amministratore di piattaforma.");
        }
        List<UserResponse> users = userService.getUsers().stream().map(UserResponse::from).toList();
        ctx.json(users);
    }

    /** PUT /users/{id}: consentito al titolare del profilo e all'amministratore di piattaforma (UC-04). */
    public void updateUser(Context ctx) throws SQLException {
        User richiedente = currentUser(ctx);
        long id = idParam(ctx);
        if (richiedente.getId() != id && !isPlatformAdmin(richiedente)) {
            throw new ForbiddenResponse("Puoi modificare solo il tuo profilo.");
        }
        UpdateUserRequest request = ctx.bodyAsClass(UpdateUserRequest.class);
        ctx.json(UserResponse.from(userService.updateUser(id, request)));
    }

    /**
     * PUT /users/{id}/status: riservato all'amministratore di piattaforma, che non può cambiare lo
     * stato del proprio account (UC-05). Endpoint aggiunto rispetto a user-service.yaml.
     */
    public void changeStatus(Context ctx) throws SQLException {
        long id = requireOtherUserAsPlatformAdmin(ctx);
        ChangeStatusRequest request = ctx.bodyAsClass(ChangeStatusRequest.class);
        if (request == null) {
            throw new BadRequestResponse("Il campo stato è obbligatorio.");
        }
        ctx.json(UserResponse.from(userService.changeStatus(id, request.stato())));
    }

    /**
     * PUT /users/{id}/role: assegna o revoca il ruolo di amministratore (UC-05) chiamando
     * {@code UserService.manageRole}. Riservato all'amministratore di piattaforma, che non può
     * cambiare il proprio ruolo. Il nuovo ruolo è scritto nel JWT: l'interfaccia web se ne accorge
     * e rinnova il token con {@code POST /auth/refresh}, senza un nuovo accesso. Endpoint
     * aggiunto rispetto a user-service.yaml.
     */
    public void manageRole(Context ctx) throws SQLException {
        long id = requireOtherUserAsPlatformAdmin(ctx);
        ChangeRoleRequest request = ctx.bodyAsClass(ChangeRoleRequest.class);
        ctx.json(UserResponse.from(userService.manageRole(id, request == null ? null : request.role())));
    }

    /** Verifica che chi chiama sia amministratore di piattaforma e agisca su un altro utente; restituisce l'id. */
    private long requireOtherUserAsPlatformAdmin(Context ctx) throws SQLException {
        User richiedente = currentUser(ctx);
        if (!isPlatformAdmin(richiedente)) {
            throw new ForbiddenResponse("Operazione riservata all'amministratore di piattaforma.");
        }
        long id = idParam(ctx);
        if (richiedente.getId() == id) {
            throw new ConflictResponse("Non puoi cambiare stato o ruolo del tuo account.");
        }
        return id;
    }

    private User currentUser(Context ctx) throws SQLException {
        String header = ctx.header("Authorization");
        boolean bearer = header != null && header.regionMatches(true, 0, BEARER, 0, BEARER.length());
        return authenticationService.validateToken(bearer ? header.substring(BEARER.length()).trim() : null);
    }

    private static boolean isPlatformAdmin(User user) {
        return user instanceof Admin admin && admin.getRole() == Role.PIATTAFORMA;
    }

    private static long idParam(Context ctx) {
        try {
            return Long.parseLong(ctx.pathParam("id"));
        } catch (NumberFormatException e) {
            throw new BadRequestResponse("Identificativo non valido.");
        }
    }
}
