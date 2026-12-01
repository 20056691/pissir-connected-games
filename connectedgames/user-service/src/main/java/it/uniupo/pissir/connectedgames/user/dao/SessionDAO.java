package it.uniupo.pissir.connectedgames.user.dao;

import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.user.model.Session;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Optional;

public class SessionDAO {

    private static final String SELECT = "SELECT id, token, user_id, scadenza FROM sessione";

    private final DBManager db;

    public SessionDAO(DBManager db) {
        this.db = db;
    }

    /** Inserisce la sessione e ne imposta l'identificativo generato. */
    public Session save(Session session) throws SQLException {
        String sql = "INSERT INTO sessione (token, user_id, scadenza) VALUES (?, ?, ?)";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql, new String[] {"id"})) {
            ps.setString(1, session.getToken());
            ps.setLong(2, session.getUserId());
            ps.setTimestamp(3, Timestamp.from(session.getScadenza()));
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                session.setId(keys.getLong(1));
            }
            return session;
        }
    }

    public Optional<Session> findById(long id) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE id = ?")) {
            ps.setLong(1, id);
            return findOne(ps);
        }
    }

    public Optional<Session> findByToken(String token) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE token = ?")) {
            ps.setString(1, token);
            return findOne(ps);
        }
    }

    public void delete(long id) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement("DELETE FROM sessione WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    private static Optional<Session> findOne(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                return Optional.empty();
            }
            Session session = new Session();
            session.setId(rs.getLong("id"));
            session.setToken(rs.getString("token"));
            session.setUserId(rs.getLong("user_id"));
            session.setScadenza(rs.getTimestamp("scadenza").toInstant());
            return Optional.of(session);
        }
    }
}
