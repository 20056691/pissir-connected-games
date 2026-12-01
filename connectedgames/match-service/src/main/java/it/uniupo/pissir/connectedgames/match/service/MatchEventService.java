package it.uniupo.pissir.connectedgames.match.service;

import io.javalin.http.BadRequestResponse;
import io.javalin.http.ConflictResponse;
import io.javalin.http.NotFoundResponse;
import it.uniupo.pissir.connectedgames.match.dao.EventDAO;
import it.uniupo.pissir.connectedgames.match.dao.MatchDAO;
import it.uniupo.pissir.connectedgames.match.model.EventoPartita;

import java.sql.SQLException;
import java.util.List;

/**
 * Registrazione e consultazione degli eventi di gioco (UC-20, UC-37). Gli eventi si registrano
 * sempre in modo definitivo: se arrivano fuori dalla finestra della partita o durante una
 * sospensione restano nella cronologia ma non entrano nel calcolo del punteggio.
 */
public class MatchEventService {

    private static final int TIPO_MAX_LENGTH = 50;
    private static final int VALORE_MAX_LENGTH = 1000;

    private final EventDAO eventDAO;
    private final MatchDAO matchDAO;

    public MatchEventService(EventDAO eventDAO, MatchDAO matchDAO) {
        this.eventDAO = eventDAO;
        this.matchDAO = matchDAO;
    }

    /** Registra un evento dell'edge; lo stesso {@code sequenceNumber} nella stessa partita è un duplicato. */
    public EventoPartita createEvent(long matchId, EventoPartita event) throws SQLException {
        requireMatch(matchId);
        if (event.getTimestamp() == null || event.getSequenceNumber() == null
                || event.getTipo() == null || event.getTipo().isBlank()) {
            throw new BadRequestResponse("timestamp, sequenceNumber e tipo sono obbligatori.");
        }
        if (event.getSequenceNumber() < 1) {
            throw new BadRequestResponse("sequenceNumber deve essere positivo.");
        }
        String tipo = event.getTipo().trim();
        if (tipo.length() > TIPO_MAX_LENGTH) {
            throw new BadRequestResponse("Il tipo di evento supera i " + TIPO_MAX_LENGTH + " caratteri.");
        }
        if (MatchService.SYSTEM_EVENTS.contains(tipo)) {
            throw new BadRequestResponse("Il tipo " + tipo + " è riservato agli eventi registrati dal server.");
        }
        if (event.getValore() != null && event.getValore().length() > VALORE_MAX_LENGTH) {
            throw new BadRequestResponse("Il valore dell'evento supera i " + VALORE_MAX_LENGTH + " caratteri.");
        }
        event.setTipo(tipo);
        event.setMatchId(matchId);
        try {
            return eventDAO.save(event);
        } catch (SQLException e) {
            if (MatchService.UNIQUE_VIOLATION.equals(e.getSQLState())) {
                throw new ConflictResponse("Evento duplicato: sequenceNumber " + event.getSequenceNumber()
                        + " già registrato per la partita.");
            }
            throw e;
        }
    }

    /** Cronologia della partita, comprese sospensioni, correzioni e termine. */
    public List<EventoPartita> getEvents(long matchId) throws SQLException {
        requireMatch(matchId);
        return eventDAO.findByMatchId(matchId);
    }

    public EventoPartita getEvent(long id) throws SQLException {
        return eventDAO.findById(id)
                .orElseThrow(() -> new NotFoundResponse("Evento " + id + " non trovato."));
    }

    private void requireMatch(long matchId) throws SQLException {
        if (matchDAO.findById(matchId).isEmpty()) {
            throw new NotFoundResponse("Partita " + matchId + " inesistente.");
        }
    }
}
