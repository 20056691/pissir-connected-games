package it.uniupo.pissir.connectedgames.user.dao;

import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.user.model.IdentitaEsterna;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class ExternalIdentityDAO {

    private static final String SELECT =
            "SELECT id, user_id, provider, subject, email, data_collegamento FROM identita_esterna";

    private final DBManager db;

    public ExternalIdentityDAO(DBManager db) {
        this.db = db;
    }

    /** Inserisce l'identità esterna e ne imposta l'identificativo generato. */
    public IdentitaEsterna save(IdentitaEsterna identitaEsterna) throws SQLException {
        String sql = "INSERT INTO identita_esterna (user_id, provider, subject, email, data_collegamento)"
                + " VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql, new String[] {"id"})) {
            ps.setLong(1, identitaEsterna.getUserId());
            ps.setString(2, identitaEsterna.getProvider());
            ps.setString(3, identitaEsterna.getSubject());
            ps.setString(4, identitaEsterna.getEmail());
            ps.setTimestamp(5, Timestamp.from(identitaEsterna.getDataCollegamento()));
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                identitaEsterna.setId(keys.getLong(1));
            }
            return identitaEsterna;
        }
    }

    public Optional<IdentitaEsterna> findByProviderAndSubject(String provider, String subject) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE provider = ? AND subject = ?")) {
            ps.setString(1, provider);
            ps.setString(2, subject);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    /** Identità esterne collegate all'utente (una per provider). */
    public List<IdentitaEsterna> findByUserId(long userId) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE user_id = ? ORDER BY id")) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                List<IdentitaEsterna> identities = new ArrayList<>();
                while (rs.next()) {
                    identities.add(map(rs));
                }
                return identities;
            }
        }
    }

    private static IdentitaEsterna map(ResultSet rs) throws SQLException {
        IdentitaEsterna identity = new IdentitaEsterna();
        identity.setId(rs.getLong("id"));
        identity.setUserId(rs.getLong("user_id"));
        identity.setProvider(rs.getString("provider"));
        identity.setSubject(rs.getString("subject"));
        identity.setEmail(rs.getString("email"));
        identity.setDataCollegamento(rs.getTimestamp("data_collegamento").toInstant());
        return identity;
    }
}
