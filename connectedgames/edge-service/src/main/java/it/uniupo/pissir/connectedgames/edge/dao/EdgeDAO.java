package it.uniupo.pissir.connectedgames.edge.dao;

import it.uniupo.pissir.connectedgames.edge.model.EdgeDevice;
import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Persistenza dei dispositivi edge (tabella {@code edge_device}); non presente nel diagramma. */
public class EdgeDAO {

    private static final String SELECT = "SELECT id, locale_id, stato, modalita_offline, ultima_connessione,"
            + " configuration_version FROM edge_device";

    private final DBManager db;

    public EdgeDAO(DBManager db) {
        this.db = db;
    }

    public EdgeDevice save(EdgeDevice edge) throws SQLException {
        String sql = "INSERT INTO edge_device (id, locale_id, stato, modalita_offline, ultima_connessione,"
                + " configuration_version) VALUES (?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql)) {
            ps.setLong(1, edge.getIdEdge());
            bindFrom(ps, 2, edge);
            ps.executeUpdate();
            return edge;
        }
    }

    public Optional<EdgeDevice> findById(long id) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE id = ?")) {
            ps.setLong(1, id);
            List<EdgeDevice> edges = list(ps);
            return edges.isEmpty() ? Optional.empty() : Optional.of(edges.get(0));
        }
    }

    public List<EdgeDevice> findAll() throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " ORDER BY id")) {
            return list(ps);
        }
    }

    public void update(EdgeDevice edge) throws SQLException {
        String sql = "UPDATE edge_device SET locale_id = ?, stato = ?, modalita_offline = ?, ultima_connessione = ?,"
                + " configuration_version = ? WHERE id = ?";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql)) {
            bindFrom(ps, 1, edge);
            ps.setLong(6, edge.getIdEdge());
            ps.executeUpdate();
        }
    }

    /** Imposta locale, stato, modalità offline, ultima connessione e versione a partire dall'indice indicato. */
    private static void bindFrom(PreparedStatement ps, int index, EdgeDevice edge) throws SQLException {
        ps.setLong(index, edge.getLocaleId());
        ps.setString(index + 1, edge.getStato());
        ps.setBoolean(index + 2, Boolean.TRUE.equals(edge.getModalitaOffline()));
        if (edge.getUltimaConnessione() == null) {
            ps.setNull(index + 3, Types.TIMESTAMP_WITH_TIMEZONE);
        } else {
            ps.setTimestamp(index + 3, Timestamp.from(edge.getUltimaConnessione()));
        }
        ps.setString(index + 4, edge.getConfigurationVersion());
    }

    private static List<EdgeDevice> list(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            List<EdgeDevice> edges = new ArrayList<>();
            while (rs.next()) {
                EdgeDevice edge = new EdgeDevice();
                edge.setIdEdge(rs.getLong("id"));
                edge.setLocaleId(rs.getLong("locale_id"));
                edge.setStato(rs.getString("stato"));
                edge.setModalitaOffline(rs.getBoolean("modalita_offline"));
                Timestamp lastSeen = rs.getTimestamp("ultima_connessione");
                edge.setUltimaConnessione(lastSeen == null ? null : lastSeen.toInstant());
                edge.setConfigurationVersion(rs.getString("configuration_version"));
                edges.add(edge);
            }
            return edges;
        }
    }
}
