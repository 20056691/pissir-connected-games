package it.uniupo.pissir.connectedgames.statistics.dao;

import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.statistics.model.StatisticType;
import it.uniupo.pissir.connectedgames.statistics.model.Statistica;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Persistenza degli aggregati (tabella {@code statistica}). {@code findByTeamId}, {@code saveAll}
 * e {@code findLastCalculation} sono aggiunti rispetto al diagramma (statistiche di squadra e
 * ricalcolo, concordati).
 */
public class StatisticsDAO {

    private static final String SELECT = "SELECT id, player_id, team_id, locale_id, game_id, game_type_id, tipo,"
            + " valore, periodo_riferimento FROM statistica";

    private final DBManager db;

    public StatisticsDAO(DBManager db) {
        this.db = db;
    }

    /** Aggregati del giocatore, in tutti i locali, tipologie e mesi. */
    public List<Statistica> findByPlayerId(long playerId) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE player_id = ?")) {
            ps.setLong(1, playerId);
            return list(ps);
        }
    }

    /** Aggregati della squadra, in tutti i locali, tipologie e mesi. */
    public List<Statistica> findByTeamId(long teamId) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE team_id = ?")) {
            ps.setLong(1, teamId);
            return list(ps);
        }
    }

    /** Aggregati dei giochi del locale. */
    public List<Statistica> findByLocaleId(long localeId) throws SQLException {
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement(SELECT + " WHERE locale_id = ? AND game_id IS NOT NULL")) {
            ps.setLong(1, localeId);
            return list(ps);
        }
    }

    /** Aggregati dei giocatori per la tipologia indicata; con {@code null}, di tutte le tipologie. */
    public List<Statistica> findByGameTypeId(Long gameTypeId) throws SQLException {
        String sql = SELECT + " WHERE player_id IS NOT NULL" + (gameTypeId == null ? "" : " AND game_type_id = ?");
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql)) {
            if (gameTypeId != null) {
                ps.setLong(1, gameTypeId);
            }
            return list(ps);
        }
    }

    /** Aggregati dei giochi di tutti i locali, base delle statistiche globali. */
    public List<Statistica> findGlobal() throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE game_id IS NOT NULL")) {
            return list(ps);
        }
    }

    /**
     * Sostituisce tutti gli aggregati con quelli ricalcolati e registra l'istante del calcolo.
     * Va eseguito in una transazione, così le letture vedono sempre un calcolo completo.
     */
    public void saveAll(List<Statistica> statistiche, Instant calcolataIl) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement("DELETE FROM statistica")) {
            ps.executeUpdate();
        }
        String sql = "INSERT INTO statistica (player_id, team_id, locale_id, game_id, game_type_id, tipo, valore,"
                + " periodo_riferimento) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql)) {
            for (Statistica statistica : statistiche) {
                ps.setObject(1, statistica.getPlayerId(), Types.BIGINT);
                ps.setObject(2, statistica.getTeamId(), Types.BIGINT);
                ps.setLong(3, statistica.getLocaleId());
                ps.setObject(4, statistica.getGameId(), Types.BIGINT);
                ps.setLong(5, statistica.getGameTypeId());
                ps.setString(6, statistica.getTipo().name());
                ps.setDouble(7, statistica.getValore());
                ps.setString(8, statistica.getPeriodoRiferimento());
                ps.addBatch();
            }
            ps.executeBatch();
        }
        try (PreparedStatement ps = db.getConnection().prepareStatement(
                "INSERT INTO ultimo_calcolo (id, calcolato_il) VALUES (1, ?)"
                        + " ON CONFLICT (id) DO UPDATE SET calcolato_il = EXCLUDED.calcolato_il")) {
            ps.setTimestamp(1, Timestamp.from(calcolataIl));
            ps.executeUpdate();
        }
    }

    /** Istante dell'ultimo ricalcolo completato, se ce n'è stato uno. */
    public Optional<Instant> findLastCalculation() throws SQLException {
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement("SELECT calcolato_il FROM ultimo_calcolo WHERE id = 1");
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? Optional.of(rs.getTimestamp("calcolato_il").toInstant()) : Optional.empty();
        }
    }

    private static List<Statistica> list(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            List<Statistica> statistiche = new ArrayList<>();
            while (rs.next()) {
                Statistica statistica = new Statistica();
                statistica.setIdStatistica(rs.getLong("id"));
                statistica.setPlayerId(rs.getObject("player_id", Long.class));
                statistica.setTeamId(rs.getObject("team_id", Long.class));
                statistica.setLocaleId(rs.getLong("locale_id"));
                statistica.setGameId(rs.getObject("game_id", Long.class));
                statistica.setGameTypeId(rs.getLong("game_type_id"));
                statistica.setTipo(StatisticType.valueOf(rs.getString("tipo")));
                statistica.setValore(rs.getDouble("valore"));
                statistica.setPeriodoRiferimento(rs.getString("periodo_riferimento"));
                statistiche.add(statistica);
            }
            return statistiche;
        }
    }
}
