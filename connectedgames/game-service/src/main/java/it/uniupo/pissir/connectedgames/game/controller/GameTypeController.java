package it.uniupo.pissir.connectedgames.game.controller;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.auth0.jwt.interfaces.JWTVerifier;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.UnauthorizedResponse;
import it.uniupo.pissir.connectedgames.game.dto.gametype.ConfigureComponentsRequest;
import it.uniupo.pissir.connectedgames.game.dto.gametype.ConfigureRegulationRequest;
import it.uniupo.pissir.connectedgames.game.dto.gametype.CreateGameTypeRequest;
import it.uniupo.pissir.connectedgames.game.dto.gametype.GameTypeResponse;
import it.uniupo.pissir.connectedgames.game.dto.gametype.UpdateGameTypeRequest;
import it.uniupo.pissir.connectedgames.game.model.TipoGioco;
import it.uniupo.pissir.connectedgames.game.service.GameConfigurationService;

import java.sql.SQLException;

/**
 * Endpoint {@code /game-types} (tag GameTypeController di game-service.yaml). Consultazione
 * pubblica; le modifiche sono riservate all'amministratore di gioco.
 */
public class GameTypeController {

    private static final String BEARER = "Bearer ";

    private final GameConfigurationService gameConfigurationService;
    private final JWTVerifier verifier;

    public GameTypeController(GameConfigurationService gameConfigurationService, JWTVerifier verifier) {
        this.gameConfigurationService = gameConfigurationService;
        this.verifier = verifier;
    }

    /** POST /game-types (UC-08). */
    public void createGameType(Context ctx) throws SQLException {
        requireGameAdmin(ctx);
        CreateGameTypeRequest request = ctx.bodyAsClass(CreateGameTypeRequest.class);
        if (request == null) {
            throw new BadRequestResponse("Dati della tipologia mancanti.");
        }
        TipoGioco gameType = new TipoGioco();
        gameType.setNome(request.nome());
        gameType.setDescrizione(request.descrizione());
        gameType.setNumeroContendenti(request.numeroContendenti());
        gameType.setRegolamento(request.regolamento());
        ctx.status(201).json(GameTypeResponse.from(gameConfigurationService.createGameType(gameType)));
    }

    /** GET /game-types/{id}: accesso pubblico. */
    public void getGameType(Context ctx) throws SQLException {
        ctx.json(GameTypeResponse.from(gameConfigurationService.getGameType(idParam(ctx))));
    }

    /**
     * GET /game-types/{id}/regulations/{versione}: accesso pubblico. Endpoint non presente in
     * game-service.yaml, aggiunto per i tornei.
     */
    public void getRegulation(Context ctx) throws SQLException {
        int versione;
        try {
            versione = Integer.parseInt(ctx.pathParam("versione"));
        } catch (NumberFormatException e) {
            throw new BadRequestResponse("Versione non valida.");
        }
        ctx.json(GameTypeResponse.from(gameConfigurationService.getRegulation(idParam(ctx), versione)));
    }

    /** GET /game-types: accesso pubblico. */
    public void getGameTypes(Context ctx) throws SQLException {
        ctx.json(gameConfigurationService.getGameTypes().stream().map(GameTypeResponse::from).toList());
    }

    /** PUT /game-types/{id} (UC-08). */
    public void updateGameType(Context ctx) throws SQLException {
        requireGameAdmin(ctx);
        long id = idParam(ctx);
        UpdateGameTypeRequest request = ctx.bodyAsClass(UpdateGameTypeRequest.class);
        if (request == null) {
            throw new BadRequestResponse("Dati della tipologia mancanti.");
        }
        TipoGioco changes = new TipoGioco();
        changes.setNome(request.nome());
        changes.setDescrizione(request.descrizione());
        changes.setNumeroContendenti(request.numeroContendenti());
        ctx.json(GameTypeResponse.from(gameConfigurationService.updateGameType(id, changes)));
    }

    /** PUT /game-types/components: sostituisce gli elenchi indicati (UC-09). */
    public void configureComponents(Context ctx) throws SQLException {
        requireGameAdmin(ctx);
        ConfigureComponentsRequest request = ctx.bodyAsClass(ConfigureComponentsRequest.class);
        if (request == null || request.gameTypeId() == null) {
            throw new BadRequestResponse("Il campo gameTypeId è obbligatorio.");
        }
        if (request.sensors() == null && request.actuators() == null) {
            throw new BadRequestResponse("Indicare i sensori, gli attuatori o entrambi.");
        }
        if (request.sensors() != null) {
            gameConfigurationService.configureSensors(request.gameTypeId(), request.sensors());
        }
        if (request.actuators() != null) {
            gameConfigurationService.configureActuators(request.gameTypeId(), request.actuators());
        }
        ctx.status(204);
    }

    /** PUT /game-types/regulation: pubblica una nuova versione del regolamento (UC-10). */
    public void configureRegulation(Context ctx) throws SQLException {
        requireGameAdmin(ctx);
        ConfigureRegulationRequest request = ctx.bodyAsClass(ConfigureRegulationRequest.class);
        if (request == null || request.gameTypeId() == null) {
            throw new BadRequestResponse("Il campo gameTypeId è obbligatorio.");
        }
        TipoGioco gameType = gameConfigurationService.defineRegulation(request.gameTypeId(), request.regolamento());
        ctx.json(GameTypeResponse.from(gameType));
    }

    private void requireGameAdmin(Context ctx) {
        String header = ctx.header("Authorization");
        if (header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            throw new UnauthorizedResponse("Token assente, non valido o scaduto.");
        }
        DecodedJWT user;
        try {
            user = verifier.verify(header.substring(BEARER.length()).trim());
        } catch (JWTVerificationException e) {
            throw new UnauthorizedResponse("Token assente, non valido o scaduto.");
        }
        if (!"GIOCO".equals(user.getClaim("role").asString())) {
            throw new ForbiddenResponse("Operazione riservata all'amministratore di gioco.");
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
