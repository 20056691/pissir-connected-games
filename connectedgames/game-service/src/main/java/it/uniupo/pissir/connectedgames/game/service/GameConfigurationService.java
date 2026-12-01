package it.uniupo.pissir.connectedgames.game.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.ConflictResponse;
import io.javalin.http.NotFoundResponse;
import it.uniupo.pissir.connectedgames.game.dao.GameDAO;
import it.uniupo.pissir.connectedgames.game.dao.GameTypeDAO;
import it.uniupo.pissir.connectedgames.game.model.Attuatore;
import it.uniupo.pissir.connectedgames.game.model.Sensore;
import it.uniupo.pissir.connectedgames.game.model.TipoGioco;
import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Catalogo delle tipologie di gioco: dati, sensori e attuatori previsti, regolamento (UC-08,
 * UC-09, UC-10).
 *
 * <p>Il regolamento è una configurazione JSON con {@code punteggioIniziale}, {@code regole}
 * (ciascuna con {@code evento}, {@code delta} e facoltativi {@code destinatario} e
 * {@code condizione}) e {@code fine} (condizioni di fine partita). Ogni pubblicazione crea una
 * nuova versione; quelle precedenti restano memorizzate e non cambiano.
 */
public class GameConfigurationService {

    /** Stati in cui un gioco installato è attivo, cioè non dismesso. */
    private static final List<String> ACTIVE_STATES = List.of("DISPONIBILE", "OCCUPATO", "MANUTENZIONE", "FUORI_SERVIZIO");

    private final DBManager db;
    private final GameTypeDAO gameTypeDAO;
    private final GameDAO gameDAO;
    private final ObjectMapper mapper = new ObjectMapper();

    public GameConfigurationService(DBManager db, GameTypeDAO gameTypeDAO, GameDAO gameDAO) {
        this.db = db;
        this.gameTypeDAO = gameTypeDAO;
        this.gameDAO = gameDAO;
    }

    /** Crea la tipologia; il regolamento, se presente, diventa la versione 1. */
    public TipoGioco createGameType(TipoGioco gameType) throws SQLException {
        validateData(gameType);
        gameType.setSensori(new ArrayList<>());
        gameType.setAttuatori(new ArrayList<>());
        gameType.setVersioneRegolamento(null);
        if (gameType.getRegolamento() != null) {
            validateRegulation(gameType.getRegolamento(), gameType.getSensori());
            gameType.setVersioneRegolamento(1);
        }
        db.beginTransaction();
        try {
            gameTypeDAO.save(gameType);
            db.commit();
            return gameType;
        } catch (SQLException | RuntimeException e) {
            db.rollback();
            throw e;
        }
    }

    public TipoGioco getGameType(long id) throws SQLException {
        return gameTypeDAO.findById(id)
                .orElseThrow(() -> new NotFoundResponse("Tipologia di gioco " + id + " non trovata."));
    }

    public List<TipoGioco> getGameTypes() throws SQLException {
        return gameTypeDAO.findAll();
    }

    /**
     * Tipologia con il regolamento della versione indicata, anche se non è più quella corrente
     * (non presente nel diagramma: serve ai tornei, che congelano una versione, UC-26).
     */
    public TipoGioco getRegulation(long gameTypeId, int versione) throws SQLException {
        TipoGioco gameType = getGameType(gameTypeId);
        String regolamento = gameTypeDAO.findRegulation(gameTypeId, versione)
                .orElseThrow(() -> new NotFoundResponse("Versione " + versione + " del regolamento non trovata."));
        gameType.setRegolamento(regolamento);
        gameType.setVersioneRegolamento(versione);
        return gameType;
    }

    /** Applica i campi valorizzati di {@code gameType}: nome, descrizione, numero di contendenti. */
    public TipoGioco updateGameType(long id, TipoGioco gameType) throws SQLException {
        TipoGioco current = getGameType(id);
        if (gameType.getNome() != null) {
            current.setNome(gameType.getNome());
        }
        if (gameType.getDescrizione() != null) {
            current.setDescrizione(gameType.getDescrizione());
        }
        if (gameType.getNumeroContendenti() != null) {
            current.setNumeroContendenti(gameType.getNumeroContendenti());
        }
        validateData(current);
        return save(current);
    }

    /**
     * Sostituisce i sensori previsti dalla tipologia. Se la tipologia ha installazioni attive non
     * si possono rimuovere sensori esistenti (UC-09).
     */
    public TipoGioco configureSensors(long gameTypeId, List<Sensore> sensors) throws SQLException {
        TipoGioco current = getGameType(gameTypeId);
        Set<Long> existing = current.getSensori().stream().map(Sensore::getIdSensore).collect(Collectors.toSet());
        List<Sensore> updated = new ArrayList<>();
        for (Sensore sensor : sensors) {
            if (sensor == null) {
                continue;
            }
            if (sensor.getIdSensore() != null && !existing.contains(sensor.getIdSensore())) {
                throw new BadRequestResponse("Il sensore " + sensor.getIdSensore() + " non appartiene alla tipologia.");
            }
            sensor.setTipo(required(sensor.getTipo(), "tipo del sensore", 50));
            sensor.setDescrizione(optional(sensor.getDescrizione(), "descrizione del sensore", 500));
            sensor.setStato(optional(sensor.getStato(), "stato del sensore", 20));
            sensor.setEmulato(Boolean.TRUE.equals(sensor.getEmulato()));
            sensor.setObbligatorio(Boolean.TRUE.equals(sensor.getObbligatorio()));
            updated.add(sensor);
        }
        Set<Long> kept = updated.stream().map(Sensore::getIdSensore).collect(Collectors.toSet());
        if (!kept.containsAll(existing)) {
            requireNoActiveInstallations(gameTypeId);
        }
        current.setSensori(updated);
        return save(current);
    }

    /** Sostituisce attuatori e display previsti dalla tipologia, con la stessa regola dei sensori. */
    public TipoGioco configureActuators(long gameTypeId, List<Attuatore> actuators) throws SQLException {
        TipoGioco current = getGameType(gameTypeId);
        Set<Long> existing =
                current.getAttuatori().stream().map(Attuatore::getIdAttuatore).collect(Collectors.toSet());
        List<Attuatore> updated = new ArrayList<>();
        for (Attuatore actuator : actuators) {
            if (actuator == null) {
                continue;
            }
            if (actuator.getIdAttuatore() != null && !existing.contains(actuator.getIdAttuatore())) {
                throw new BadRequestResponse(
                        "L'attuatore " + actuator.getIdAttuatore() + " non appartiene alla tipologia.");
            }
            actuator.setTipo(required(actuator.getTipo(), "tipo dell'attuatore", 50));
            actuator.setDescrizione(optional(actuator.getDescrizione(), "descrizione dell'attuatore", 500));
            actuator.setStato(optional(actuator.getStato(), "stato dell'attuatore", 20));
            actuator.setEmulato(Boolean.TRUE.equals(actuator.getEmulato()));
            updated.add(actuator);
        }
        Set<Long> kept = updated.stream().map(Attuatore::getIdAttuatore).collect(Collectors.toSet());
        if (!kept.containsAll(existing)) {
            requireNoActiveInstallations(gameTypeId);
        }
        current.setAttuatori(updated);
        return save(current);
    }

    /**
     * Pubblica una nuova versione del regolamento (UC-10). Le partite in corso continuano con la
     * versione che avevano congelato all'avvio.
     */
    public TipoGioco defineRegulation(long gameTypeId, String regolamento) throws SQLException {
        TipoGioco current = getGameType(gameTypeId);
        validateRegulation(regolamento, current.getSensori());
        current.setRegolamento(regolamento);
        current.setVersioneRegolamento(
                current.getVersioneRegolamento() == null ? 1 : current.getVersioneRegolamento() + 1);
        return save(current);
    }

    private TipoGioco save(TipoGioco gameType) throws SQLException {
        db.beginTransaction();
        try {
            gameTypeDAO.update(gameType);
            db.commit();
            return gameType;
        } catch (SQLException | RuntimeException e) {
            db.rollback();
            throw e;
        }
    }

    private void requireNoActiveInstallations(long gameTypeId) throws SQLException {
        for (String state : ACTIVE_STATES) {
            if (gameDAO.findAllByState(state).stream().anyMatch(game -> game.getGameTypeId() == gameTypeId)) {
                throw new ConflictResponse(
                        "La tipologia ha installazioni attive: non è possibile rimuovere sensori o attuatori.");
            }
        }
    }

    private static void validateData(TipoGioco gameType) {
        gameType.setNome(required(gameType.getNome(), "nome", 100));
        gameType.setDescrizione(optional(gameType.getDescrizione(), "descrizione", 1000));
        if (gameType.getNumeroContendenti() == null || gameType.getNumeroContendenti() < 1) {
            throw new BadRequestResponse("Il numero di contendenti ammessi deve essere almeno 1.");
        }
    }

    /**
     * Verifica la coerenza del regolamento: punteggio iniziale, almeno una condizione di fine,
     * eventi dichiarati dai sensori della tipologia, nessuna regola duplicata o contraddittoria.
     */
    private void validateRegulation(String regolamento, List<Sensore> sensors) {
        if (regolamento == null || regolamento.isBlank()) {
            throw new BadRequestResponse("Il regolamento è obbligatorio.");
        }
        JsonNode root;
        try {
            root = mapper.readTree(regolamento);
        } catch (JsonProcessingException e) {
            throw new BadRequestResponse("Il regolamento non è un JSON valido.");
        }
        if (root == null || !root.isObject()) {
            throw new BadRequestResponse("Il regolamento deve essere un oggetto JSON.");
        }
        if (!root.path("punteggioIniziale").isNumber()) {
            throw new BadRequestResponse("Il regolamento deve indicare un punteggioIniziale numerico.");
        }
        JsonNode end = root.path("fine");
        if (!end.isObject() || end.isEmpty()) {
            throw new BadRequestResponse("Il regolamento non definisce condizioni di fine partita.");
        }
        JsonNode rules = root.path("regole");
        if (rules.isMissingNode()) {
            return;
        }
        if (!rules.isArray()) {
            throw new BadRequestResponse("Il campo regole deve essere un elenco.");
        }
        Set<String> eventTypes = sensors.stream().map(Sensore::getTipo).collect(Collectors.toSet());
        Set<String> keys = new HashSet<>();
        for (JsonNode rule : rules) {
            JsonNode event = rule.path("evento");
            if (!event.isTextual() || event.asText().isBlank()) {
                throw new BadRequestResponse("Ogni regola deve indicare l'evento.");
            }
            if (!eventTypes.contains(event.asText())) {
                throw new BadRequestResponse("Tipo di evento sconosciuto per la tipologia: " + event.asText() + ".");
            }
            if (!rule.path("delta").isNumber()) {
                throw new BadRequestResponse("Ogni regola deve indicare un delta numerico.");
            }
            String key = event.asText() + "|" + rule.path("condizione");
            if (!keys.add(key)) {
                throw new BadRequestResponse(
                        "Regole contraddittorie: l'evento " + event.asText() + " ha più regole con la stessa condizione.");
            }
        }
    }

    private static String required(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new BadRequestResponse("Il campo " + field + " è obbligatorio.");
        }
        return optional(value, field, maxLength);
    }

    private static String optional(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BadRequestResponse("Il campo " + field + " supera i " + maxLength + " caratteri.");
        }
        return trimmed;
    }
}
