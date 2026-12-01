package it.uniupo.pissir.connectedgames.game.dao;

import it.uniupo.pissir.connectedgames.game.model.GiocoInstallato;
import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class GameDAO {

    private static final String SELECT = "SELECT id, nome, codice, label, stato, game_type_id, locale_id, edge_id,"
            + " configurazione, contenuto_display FROM gioco_installato";

    private final DBManager db;

    public GameDAO(DBManager db) {
        this.db = db;
    }

    /** Inserisce il gioco e ne imposta l'identificativo generato. */
    public GiocoInstallato save(GiocoInstallato game) throws SQLException {
        String sql = "INSERT INTO gioco_installato (nome, codice, label, stato, game_type_id, locale_id, edge_id,"
                + " configurazione, contenuto_display) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql, new String[] {"id"})) {
            bind(ps, game);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                game.setIdGioco(keys.getLong(1));
            }
            return game;
        }
    }

    public Optional<GiocoInstallato> findById(long id) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE id = ?")) {
            ps.setLong(1, id);
            List<GiocoInstallato> games = list(ps);
            return games.isEmpty() ? Optional.empty() : Optional.of(games.get(0));
        }
    }

    /** Giochi del locale, compresi quelli dismessi. */
    public List<GiocoInstallato> findByLocale(long localeId) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE locale_id = ? ORDER BY id")) {
            ps.setLong(1, localeId);
            return list(ps);
        }
    }

    public List<GiocoInstallato> findAllByState(String state) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE stato = ? ORDER BY id")) {
            ps.setString(1, state);
            return list(ps);
        }
    }

    public void update(GiocoInstallato game) throws SQLException {
        String sql = "UPDATE gioco_installato SET nome = ?, codice = ?, label = ?, stato = ?, game_type_id = ?,"
                + " locale_id = ?, edge_id = ?, configurazione = ?, contenuto_display = ? WHERE id = ?";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql)) {
            bind(ps, game);
            ps.setLong(10, game.getIdGioco());
            ps.executeUpdate();
        }
    }

    /**
     * Dismette il gioco: la riga resta, con stato {@code DISMESSO}, perché partite e statistiche
     * passate devono restare consultabili (UC-12).
     */
    public void delete(long id) throws SQLException {
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement("UPDATE gioco_installato SET stato = 'DISMESSO' WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    private static List<GiocoInstallato> list(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            List<GiocoInstallato> games = new ArrayList<>();
            while (rs.next()) {
                games.add(map(rs));
            }
            return games;
        }
    }

    private static void bind(PreparedStatement ps, GiocoInstallato game) throws SQLException {
        ps.setString(1, game.getNome());
        ps.setString(2, game.getCodice());
        ps.setString(3, game.getLabel());
        ps.setString(4, game.getStato());
        ps.setLong(5, game.getGameTypeId());
        ps.setLong(6, game.getLocaleId());
        ps.setLong(7, game.getEdgeId());
        ps.setString(8, game.getConfigurazione());
        ps.setString(9, game.getContenutoDisplay());
    }

    private static GiocoInstallato map(ResultSet rs) throws SQLException {
        GiocoInstallato game = new GiocoInstallato();
        game.setIdGioco(rs.getLong("id"));
        game.setNome(rs.getString("nome"));
        game.setCodice(rs.getString("codice"));
        game.setLabel(rs.getString("label"));
        game.setStato(rs.getString("stato"));
        game.setGameTypeId(rs.getLong("game_type_id"));
        game.setLocaleId(rs.getLong("locale_id"));
        game.setEdgeId(rs.getLong("edge_id"));
        game.setConfigurazione(rs.getString("configurazione"));
        game.setContenutoDisplay(rs.getString("contenuto_display"));
        return game;
    }
}
