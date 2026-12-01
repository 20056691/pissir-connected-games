package it.uniupo.pissir.connectedgames.game.dao;

import it.uniupo.pissir.connectedgames.game.model.Locale;
import it.uniupo.pissir.connectedgames.game.model.LocaleType;
import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class LocaleDAO {

    private static final String SELECT = "SELECT id, nome, indirizzo, tipo, stato, admin_id, area FROM locale";

    private final DBManager db;

    public LocaleDAO(DBManager db) {
        this.db = db;
    }

    /** Inserisce il locale e ne imposta l'identificativo generato. */
    public Locale save(Locale locale) throws SQLException {
        String sql = "INSERT INTO locale (nome, indirizzo, tipo, stato, admin_id, area) VALUES (?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql, new String[] {"id"})) {
            bind(ps, locale);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                locale.setIdLocale(keys.getLong(1));
            }
            return locale;
        }
    }

    public Optional<Locale> findById(long id) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    public List<Locale> findAll() throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            List<Locale> locales = new ArrayList<>();
            while (rs.next()) {
                locales.add(map(rs));
            }
            return locales;
        }
    }

    public void update(Locale locale) throws SQLException {
        String sql = "UPDATE locale SET nome = ?, indirizzo = ?, tipo = ?, stato = ?, admin_id = ?, area = ?"
                + " WHERE id = ?";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql)) {
            bind(ps, locale);
            ps.setLong(7, locale.getIdLocale());
            ps.executeUpdate();
        }
    }

    private static void bind(PreparedStatement ps, Locale locale) throws SQLException {
        ps.setString(1, locale.getNome());
        ps.setString(2, locale.getIndirizzo());
        ps.setString(3, locale.getTipo().name());
        ps.setString(4, locale.getStato());
        ps.setLong(5, locale.getAdminId());
        ps.setString(6, locale.getArea());
    }

    private static Locale map(ResultSet rs) throws SQLException {
        Locale locale = new Locale();
        locale.setIdLocale(rs.getLong("id"));
        locale.setNome(rs.getString("nome"));
        locale.setIndirizzo(rs.getString("indirizzo"));
        locale.setTipo(LocaleType.valueOf(rs.getString("tipo")));
        locale.setStato(rs.getString("stato"));
        locale.setAdminId(rs.getLong("admin_id"));
        locale.setArea(rs.getString("area"));
        return locale;
    }
}
