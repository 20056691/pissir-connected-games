package it.uniupo.pissir.connectedgames.user.dao;

import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.user.model.Squadra;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Persistenza delle squadre: la tabella {@code squadra} e la composizione in
 * {@code squadra_giocatore}, che conserva l'ordine di {@code playerIds}.
 * Le operazioni di scrittura vanno eseguite in una transazione aperta dal service.
 */
public class TeamDAO {

    private final DBManager db;

    public TeamDAO(DBManager db) {
        this.db = db;
    }

    /** Inserisce la squadra con i suoi membri e ne imposta l'identificativo generato. */
    public Squadra save(Squadra team) throws SQLException {
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement("INSERT INTO squadra (nome) VALUES (?)", new String[] {"id"})) {
            ps.setString(1, team.getNome());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                team.setIdSquadra(keys.getLong(1));
            }
        }
        insertMembers(team);
        return team;
    }

    public Optional<Squadra> findById(long id) throws SQLException {
        Squadra team = new Squadra();
        try (PreparedStatement ps = db.getConnection().prepareStatement("SELECT id, nome FROM squadra WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                team.setIdSquadra(rs.getLong("id"));
                team.setNome(rs.getString("nome"));
            }
        }
        List<Long> playerIds = new ArrayList<>();
        try (PreparedStatement ps = db.getConnection().prepareStatement(
                "SELECT user_id FROM squadra_giocatore WHERE squadra_id = ? ORDER BY posizione")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    playerIds.add(rs.getLong("user_id"));
                }
            }
        }
        team.setPlayerIds(playerIds);
        return Optional.of(team);
    }

    public List<Squadra> findAll() throws SQLException {
        Map<Long, Squadra> teams = new LinkedHashMap<>();
        try (PreparedStatement ps = db.getConnection().prepareStatement("SELECT id, nome FROM squadra ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Squadra team = new Squadra();
                team.setIdSquadra(rs.getLong("id"));
                team.setNome(rs.getString("nome"));
                team.setPlayerIds(new ArrayList<>());
                teams.put(team.getIdSquadra(), team);
            }
        }
        try (PreparedStatement ps = db.getConnection().prepareStatement(
                "SELECT squadra_id, user_id FROM squadra_giocatore ORDER BY squadra_id, posizione");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Squadra team = teams.get(rs.getLong("squadra_id"));
                if (team != null) {
                    team.getPlayerIds().add(rs.getLong("user_id"));
                }
            }
        }
        return new ArrayList<>(teams.values());
    }

    /** Aggiorna il nome e sostituisce la composizione della squadra. */
    public void update(Squadra team) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement("UPDATE squadra SET nome = ? WHERE id = ?")) {
            ps.setString(1, team.getNome());
            ps.setLong(2, team.getIdSquadra());
            ps.executeUpdate();
        }
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement("DELETE FROM squadra_giocatore WHERE squadra_id = ?")) {
            ps.setLong(1, team.getIdSquadra());
            ps.executeUpdate();
        }
        insertMembers(team);
    }

    /** Elimina la squadra; la composizione viene eliminata in cascata. */
    public void delete(long id) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement("DELETE FROM squadra WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    private void insertMembers(Squadra team) throws SQLException {
        String sql = "INSERT INTO squadra_giocatore (squadra_id, user_id, posizione) VALUES (?, ?, ?)";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql)) {
            List<Long> playerIds = team.getPlayerIds();
            for (int i = 0; i < playerIds.size(); i++) {
                ps.setLong(1, team.getIdSquadra());
                ps.setLong(2, playerIds.get(i));
                ps.setInt(3, i);
                ps.executeUpdate();
            }
        }
    }
}
