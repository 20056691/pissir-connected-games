package it.uniupo.pissir.connectedgames.game.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.ConflictResponse;
import io.javalin.http.HttpResponseException;
import io.javalin.http.NotFoundResponse;
import it.uniupo.pissir.connectedgames.game.dao.GameDAO;
import it.uniupo.pissir.connectedgames.game.dao.GameTypeDAO;
import it.uniupo.pissir.connectedgames.game.dao.LocaleDAO;
import it.uniupo.pissir.connectedgames.game.model.GiocoInstallato;
import it.uniupo.pissir.connectedgames.game.model.Locale;
import it.uniupo.pissir.connectedgames.game.model.TipoGioco;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Giochi installati nei locali (UC-11, UC-12, UC-14, UC-15, UC-16).
 *
 * <p>Lo stato memorizzato è quello richiesto per il gioco. Se il gioco è {@code OCCUPATO} da una
 * partita, dismissione e cambio di stato vengono registrati subito e applicati dall'edge alla
 * fine della partita.
 */
public class GameService {

    private static final String DISPONIBILE = "DISPONIBILE";
    private static final String OCCUPATO = "OCCUPATO";
    private static final String DISMESSO = "DISMESSO";
    private static final List<String> ACTIVE_STATES = List.of(DISPONIBILE, OCCUPATO, "MANUTENZIONE", "FUORI_SERVIZIO");
    /** Stati impostabili; OCCUPATO solo dall'edge, tramite l'Edge Service (il controllo è nel controller). */
    private static final Set<String> REQUESTABLE_STATES = Set.of(DISPONIBILE, OCCUPATO, "MANUTENZIONE", "FUORI_SERVIZIO");
    private static final String UNIQUE_VIOLATION = "23505";

    /** Contenuti del display: testo oppure URL di un file in uno dei formati ammessi (UC-15). */
    private static final int CONTENT_MAX_LENGTH = 2048;
    private static final List<String> CONTENT_FORMATS = List.of(".png", ".jpg", ".jpeg", ".gif", ".mp4", ".webm");

    private final GameDAO gameDAO;
    private final GameTypeDAO gameTypeDAO;
    private final LocaleDAO localeDAO;
    private final ObjectMapper mapper = new ObjectMapper();

    public GameService(GameDAO gameDAO, GameTypeDAO gameTypeDAO, LocaleDAO localeDAO) {
        this.gameDAO = gameDAO;
        this.gameTypeDAO = gameTypeDAO;
        this.localeDAO = localeDAO;
    }

    /**
     * Installa nel locale un esemplare di una tipologia pubblicata, cioè con un regolamento e
     * almeno un sensore obbligatorio. Il gioco nasce {@code DISPONIBILE}; è l'edge, dopo la
     * verifica dei sensori, a portarlo in manutenzione se necessario.
     */
    public GiocoInstallato installGame(GiocoInstallato game) throws SQLException {
        if (game.getGameTypeId() == null || game.getLocaleId() == null || game.getEdgeId() == null) {
            throw new BadRequestResponse("gameTypeId, localeId ed edgeId sono obbligatori.");
        }
        game.setCodice(required(game.getCodice(), "code", 30));
        game.setLabel(required(game.getLabel(), "label", 100));
        TipoGioco gameType = gameTypeDAO.findById(game.getGameTypeId())
                .orElseThrow(() -> new NotFoundResponse("Tipologia di gioco " + game.getGameTypeId() + " inesistente."));
        Locale locale = activeLocale(game.getLocaleId());
        if (gameType.getVersioneRegolamento() == null
                || gameType.getSensori().stream().noneMatch(s -> Boolean.TRUE.equals(s.getObbligatorio()))) {
            throw new ConflictResponse(
                    "Tipologia non pubblicata: servono un regolamento e almeno un sensore obbligatorio.");
        }
        checkUniqueInLocale(locale.getIdLocale(), game);

        game.setNome(gameType.getNome());
        game.setStato(DISPONIBILE);
        game.setConfigurazione(null);
        game.setContenutoDisplay(null);
        try {
            return gameDAO.save(game);
        } catch (SQLException e) {
            throw uniqueViolation(e);
        }
    }

    public GiocoInstallato getGame(long id) throws SQLException {
        return gameDAO.findById(id)
                .orElseThrow(() -> new NotFoundResponse("Gioco " + id + " non trovato."));
    }

    /** Giochi non dismessi, in tutti gli stati; la visibilità dei locali è applicata dal controller. */
    public List<GiocoInstallato> getAvailableGames() throws SQLException {
        List<GiocoInstallato> games = new ArrayList<>();
        for (String state : ACTIVE_STATES) {
            games.addAll(gameDAO.findAllByState(state));
        }
        games.sort(Comparator.comparing(GiocoInstallato::getIdGioco));
        return games;
    }

    /**
     * Applica i campi valorizzati di {@code game}: locale, etichetta, configurazione (JSON).
     * Non è ammesso con una partita non conclusa (UC-12).
     */
    public GiocoInstallato updateGame(long id, GiocoInstallato game) throws SQLException {
        GiocoInstallato current = getGame(id);
        if (DISMESSO.equals(current.getStato())) {
            throw new ConflictResponse("Il gioco è dismesso.");
        }
        if (OCCUPATO.equals(current.getStato())) {
            throw new ConflictResponse("Sul gioco è presente una partita non conclusa.");
        }
        if (game.getLocaleId() != null) {
            current.setLocaleId(activeLocale(game.getLocaleId()).getIdLocale());
        }
        if (game.getLabel() != null) {
            current.setLabel(required(game.getLabel(), "label", 100));
        }
        if (game.getConfigurazione() != null) {
            current.setConfigurazione(jsonObject(game.getConfigurazione()));
        }
        checkUniqueInLocale(current.getLocaleId(), current);
        try {
            gameDAO.update(current);
        } catch (SQLException e) {
            throw uniqueViolation(e);
        }
        return current;
    }

    /** Dismette il gioco; se è occupato la dismissione è applicata alla fine della partita. */
    public void uninstallGame(long id) throws SQLException {
        getGame(id);
        gameDAO.delete(id);
    }

    /** Porta il gioco in {@code DISPONIBILE}, {@code MANUTENZIONE} o {@code FUORI_SERVIZIO} (UC-14). */
    public GiocoInstallato changeGameState(long id, String state) throws SQLException {
        if (state == null || !REQUESTABLE_STATES.contains(state)) {
            throw new BadRequestResponse("Stato richiesto non valido: ammessi DISPONIBILE, MANUTENZIONE, FUORI_SERVIZIO"
                    + " (OCCUPATO solo dall'edge).");
        }
        GiocoInstallato current = getGame(id);
        if (DISMESSO.equals(current.getStato())) {
            throw new BadRequestResponse("Transizione non ammessa: il gioco è dismesso.");
        }
        current.setStato(state);
        gameDAO.update(current);
        return current;
    }

    /** Pubblica il contenuto mostrato sul display del gioco nelle fasi di attesa (UC-15). */
    public GiocoInstallato publishLocalContent(long id, String content) throws SQLException {
        if (content == null || content.isBlank()) {
            throw new BadRequestResponse("Il contenuto è obbligatorio.");
        }
        String trimmed = content.trim();
        if (trimmed.length() > CONTENT_MAX_LENGTH) {
            throw new HttpResponseException(413,
                    "Contenuto oltre la dimensione massima di " + CONTENT_MAX_LENGTH + " caratteri.", Map.of());
        }
        String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
        if ((lower.startsWith("http://") || lower.startsWith("https://"))
                && CONTENT_FORMATS.stream().noneMatch(lower::endsWith)) {
            throw new BadRequestResponse("Formato del contenuto non supportato: ammessi " + CONTENT_FORMATS + ".");
        }
        GiocoInstallato current = getGame(id);
        if (DISMESSO.equals(current.getStato())) {
            throw new ConflictResponse("Il gioco è dismesso.");
        }
        TipoGioco gameType = gameTypeDAO.findById(current.getGameTypeId()).orElseThrow();
        if (gameType.getAttuatori().stream().noneMatch(a -> "DISPLAY".equalsIgnoreCase(a.getTipo()))) {
            throw new ConflictResponse("Il gioco non è dotato di display.");
        }
        current.setContenutoDisplay(trimmed);
        gameDAO.update(current);
        return current;
    }

    private Locale activeLocale(long localeId) throws SQLException {
        Locale locale = localeDAO.findById(localeId)
                .orElseThrow(() -> new NotFoundResponse("Locale " + localeId + " inesistente."));
        if (!"ATTIVO".equals(locale.getStato())) {
            throw new ConflictResponse("Il locale " + localeId + " non è attivo.");
        }
        return locale;
    }

    /** Codice ed etichetta devono essere univoci fra i giochi non dismessi del locale (UC-11). */
    private void checkUniqueInLocale(long localeId, GiocoInstallato game) throws SQLException {
        for (GiocoInstallato other : gameDAO.findByLocale(localeId)) {
            if (DISMESSO.equals(other.getStato()) || other.getIdGioco().equals(game.getIdGioco())) {
                continue;
            }
            if (other.getCodice().equalsIgnoreCase(game.getCodice())) {
                throw new ConflictResponse("Codice " + game.getCodice() + " già utilizzato nel locale.");
            }
            if (other.getLabel().equalsIgnoreCase(game.getLabel())) {
                throw new ConflictResponse("Etichetta " + game.getLabel() + " già utilizzata nel locale.");
            }
        }
    }

    private String jsonObject(String value) {
        JsonNode node;
        try {
            node = mapper.readTree(value);
        } catch (JsonProcessingException e) {
            throw new BadRequestResponse("La configurazione non è un JSON valido.");
        }
        if (node == null || !node.isObject()) {
            throw new BadRequestResponse("La configurazione deve essere un oggetto JSON.");
        }
        return value;
    }

    /** Installazioni concorrenti con lo stesso codice o la stessa etichetta. */
    private static SQLException uniqueViolation(SQLException e) {
        if (UNIQUE_VIOLATION.equals(e.getSQLState())) {
            throw new ConflictResponse("Codice o etichetta già utilizzati nel locale.");
        }
        return e;
    }

    private static String required(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new BadRequestResponse("Il campo " + field + " è obbligatorio.");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BadRequestResponse("Il campo " + field + " supera i " + maxLength + " caratteri.");
        }
        return trimmed;
    }
}
