package it.uniupo.pissir.connectedgames.game.controller;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.auth0.jwt.interfaces.JWTVerifier;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.NotFoundResponse;
import io.javalin.http.UnauthorizedResponse;
import it.uniupo.pissir.connectedgames.game.dto.locale.CreateLocaleRequest;
import it.uniupo.pissir.connectedgames.game.dto.locale.LocaleResponse;
import it.uniupo.pissir.connectedgames.game.dto.locale.UpdateLocaleRequest;
import it.uniupo.pissir.connectedgames.game.model.Locale;
import it.uniupo.pissir.connectedgames.game.model.LocaleType;
import it.uniupo.pissir.connectedgames.game.service.LocaleService;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Endpoint {@code /locales} (tag LocaleController di game-service.yaml). Registrazione e modifica
 * sono riservate all'amministratore di piattaforma; un locale privato è visibile solo a lui e
 * all'amministratore del locale.
 */
public class LocaleController {

    private static final String BEARER = "Bearer ";

    private final LocaleService localeService;
    private final JWTVerifier verifier;

    public LocaleController(LocaleService localeService, JWTVerifier verifier) {
        this.localeService = localeService;
        this.verifier = verifier;
    }

    /** POST /locales (UC-06). */
    public void createLocale(Context ctx) throws SQLException {
        requirePlatformAdmin(authenticate(ctx));
        CreateLocaleRequest request = ctx.bodyAsClass(CreateLocaleRequest.class);
        if (request == null) {
            throw new BadRequestResponse("Dati del locale mancanti.");
        }
        Locale locale = new Locale();
        locale.setNome(request.nome());
        locale.setIndirizzo(request.indirizzo());
        locale.setTipo(request.tipo());
        locale.setAdminId(request.adminId());
        locale.setArea(request.area());
        ctx.status(201).json(LocaleResponse.from(localeService.createLocale(locale)));
    }

    /** GET /locales/{id}: accesso pubblico; un locale privato risulta inesistente ai non autorizzati. */
    public void getLocale(Context ctx) throws SQLException {
        DecodedJWT user = optionalAuthentication(ctx);
        long id = idParam(ctx);
        Locale locale = localeService.getLocale(id);
        if (locale.getTipo() == LocaleType.PRIVATO && !canSeePrivate(user, locale)) {
            throw new NotFoundResponse("Locale " + id + " non trovato.");
        }
        ctx.json(LocaleResponse.from(locale));
    }

    /**
     * GET /locales: accesso pubblico. L'amministratore di piattaforma e gli altri microservizi vedono
     * tutti i locali, l'amministratore di locale anche i propri, gli altri i locali pubblici attivi.
     * Endpoint aggiunto rispetto a game-service.yaml.
     */
    public void getLocales(Context ctx) throws SQLException {
        DecodedJWT user = optionalAuthentication(ctx);
        List<LocaleResponse> locales = new ArrayList<>();
        for (Locale locale : localeService.getLocales()) {
            boolean publicAndActive = locale.getTipo() == LocaleType.PUBBLICO && "ATTIVO".equals(locale.getStato());
            if (publicAndActive || canSeePrivate(user, locale)) {
                locales.add(LocaleResponse.from(locale));
            }
        }
        ctx.json(locales);
    }

    /** PUT /locales/{id} (UC-06), compresa la dismissione con stato DISMESSO. */
    public void updateLocale(Context ctx) throws SQLException {
        requirePlatformAdmin(authenticate(ctx));
        long id = idParam(ctx);
        UpdateLocaleRequest request = ctx.bodyAsClass(UpdateLocaleRequest.class);
        if (request == null) {
            throw new BadRequestResponse("Dati del locale mancanti.");
        }
        Locale changes = new Locale();
        changes.setNome(request.nome());
        changes.setIndirizzo(request.indirizzo());
        changes.setTipo(request.tipo());
        changes.setStato(request.stato());
        changes.setAdminId(request.adminId());
        changes.setArea(request.area());
        ctx.json(LocaleResponse.from(localeService.updateLocale(id, changes)));
    }

    private static void requirePlatformAdmin(DecodedJWT user) {
        if (!"PIATTAFORMA".equals(user.getClaim("role").asString())) {
            throw new ForbiddenResponse("Operazione riservata all'amministratore di piattaforma.");
        }
    }

    private static boolean canSeePrivate(DecodedJWT user, Locale locale) {
        if (user == null) {
            return false;
        }
        String role = user.getClaim("role").asString();
        return "PIATTAFORMA".equals(role) || "SERVIZIO".equals(role)
                || ("LOCALE".equals(role) && locale.getAdminId().equals(Long.valueOf(user.getSubject())));
    }

    /** Utente del JWT della piattaforma; 401 se il token manca o non è valido. */
    private DecodedJWT authenticate(Context ctx) {
        DecodedJWT user = optionalAuthentication(ctx);
        if (user == null) {
            throw new UnauthorizedResponse("Token assente, non valido o scaduto.");
        }
        return user;
    }

    /** Utente del JWT, oppure {@code null} se la richiesta è anonima o il token non è valido. */
    private DecodedJWT optionalAuthentication(Context ctx) {
        String header = ctx.header("Authorization");
        if (header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return null;
        }
        try {
            return verifier.verify(header.substring(BEARER.length()).trim());
        } catch (JWTVerificationException e) {
            return null;
        }
    }

    private static long idParam(Context ctx) {
        try {
            return Long.parseLong(ctx.pathParam("id"));
        } catch (NumberFormatException e) {
            throw new BadRequestResponse("Identificativo non valido.");
        }
    }
}
