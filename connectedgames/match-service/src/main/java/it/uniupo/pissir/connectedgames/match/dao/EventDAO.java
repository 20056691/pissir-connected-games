package it.uniupo.pissir.connectedgames.match.dao;

import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.match.model.EventoPartita;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Persistenza degli eventi delle partite (tabella {@code evento_partita}); gli eventi non si modificano mai. */
public class EventDAO {

    private static final String SELECT =
            "SELECT id, match_id, edge_id, istante, sequence_number, tipo, valore FROM evento_partita";
    /** Ordine cronologico; a parità di istante, per numero di sequenza. */
    private static final String ORDER = " ORDER BY istante, sequence_number NULLS LAST, id";

    private final DBManager db;

    public EventDAO(DBManager db) {
        this.db = db;
    }

    /** Registra l'evento e ne imposta l'identificativo generato. */
    public EventoPartita save(EventoPartita event) throws SQLException {
        String sql = "INSERT INTO evento_partita (match_id, edge_id, istante, sequence_number, tipo, valore)"
                + " VALUES (?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql, new String[] {"id"})) {
            ps.setLong(1, event.getMatchId());
            if (event.getEdgeId() == null) {
                ps.setNull(2, Types.BIGINT);
            } else {
                ps.setLong(2, event.getEdgeId());
            }
            ps.setTimestamp(3, Timestamp.from(event.getTimestamp()));
            if (event.getSequenceNumber() == null) {
                ps.setNull(4, Types.INTEGER);
            } else {
                ps.setInt(4, event.getSequenceNumber());
            }
            ps.setString(5, event.getTipo());
            ps.setString(6, event.getValore());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                event.setIdEvento(keys.getLong(1));
            }
            return event;
        }
    }

    /** Cronologia degli eventi della partita, compresi quelli registrati dal server. */
    public List<EventoPartita> findByMatchId(long matchId) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE match_id = ?" + ORDER)) {
            ps.setLong(1, matchId);
            return list(ps);
        }
    }

    public List<EventoPartita> findByType(String type) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE tipo = ?" + ORDER)) {
            ps.setString(1, type);
            return list(ps);
        }
    }

    public Optional<EventoPartita> findById(long id) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE id = ?")) {
            ps.setLong(1, id);
            List<EventoPartita> events = list(ps);
            return events.isEmpty() ? Optional.empty() : Optional.of(events.get(0));
        }
    }

    private static List<EventoPartita> list(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            List<EventoPartita> events = new ArrayList<>();
            while (rs.next()) {
                EventoPartita event = new EventoPartita();
                event.setIdEvento(rs.getLong("id"));
                event.setMatchId(rs.getLong("match_id"));
                long edgeId = rs.getLong("edge_id");
                event.setEdgeId(rs.wasNull() ? null : edgeId);
                event.setTimestamp(rs.getTimestamp("istante").toInstant());
                int sequenceNumber = rs.getInt("sequence_number");
                event.setSequenceNumber(rs.wasNull() ? null : sequenceNumber);
                event.setTipo(rs.getString("tipo"));
                event.setValore(rs.getString("valore"));
                events.add(event);
            }
            return events;
        }
    }
}
