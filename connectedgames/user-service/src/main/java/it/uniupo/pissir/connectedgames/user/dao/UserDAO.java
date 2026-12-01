package it.uniupo.pissir.connectedgames.user.dao;

import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.user.model.Admin;
import it.uniupo.pissir.connectedgames.user.model.Player;
import it.uniupo.pissir.connectedgames.user.model.Role;
import it.uniupo.pissir.connectedgames.user.model.User;
import it.uniupo.pissir.connectedgames.user.model.UserStatus;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class UserDAO {

    private static final String SELECT =
            "SELECT id, username, email, password_hash, nome, bio, foto_profilo, stato, ruolo, statistiche_visibili"
                    + " FROM utente";

    private final DBManager db;

    public UserDAO(DBManager db) {
        this.db = db;
    }

    /** Inserisce l'utente e ne imposta l'identificativo generato. */
    public User save(User user) throws SQLException {
        String sql = "INSERT INTO utente (username, email, password_hash, nome, bio, foto_profilo, stato, ruolo,"
                + " statistiche_visibili) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql, new String[] {"id"})) {
            bind(ps, user);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                user.setId(keys.getLong(1));
            }
            return user;
        }
    }

    public Optional<User> findById(long id) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE id = ?")) {
            ps.setLong(1, id);
            return findOne(ps);
        }
    }

    public Optional<User> findByEmail(String email) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE lower(email) = lower(?)")) {
            ps.setString(1, email);
            return findOne(ps);
        }
    }

    public List<User> findAll() throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            List<User> users = new ArrayList<>();
            while (rs.next()) {
                users.add(map(rs));
            }
            return users;
        }
    }

    public void update(User user) throws SQLException {
        String sql = "UPDATE utente SET username = ?, email = ?, password_hash = ?, nome = ?, bio = ?,"
                + " foto_profilo = ?, stato = ?, ruolo = ?, statistiche_visibili = ? WHERE id = ?";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql)) {
            bind(ps, user);
            ps.setLong(10, user.getId());
            ps.executeUpdate();
        }
    }

    private static Optional<User> findOne(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            return rs.next() ? Optional.of(map(rs)) : Optional.empty();
        }
    }

    private static void bind(PreparedStatement ps, User user) throws SQLException {
        ps.setString(1, user.getUsername());
        ps.setString(2, user.getEmail());
        ps.setString(3, user.getPasswordHash());
        ps.setString(4, user.getNome());
        ps.setString(5, user.getBio());
        ps.setString(6, user.getFotoProfilo());
        ps.setString(7, user.getStato().name());
        ps.setString(8, user instanceof Admin admin ? admin.getRole().name() : null);
        ps.setBoolean(9, !Boolean.FALSE.equals(user.getStatisticheVisibili()));
    }

    /** La colonna {@code ruolo} distingue gli amministratori dai giocatori. */
    private static User map(ResultSet rs) throws SQLException {
        String ruolo = rs.getString("ruolo");
        User user;
        if (ruolo == null) {
            user = new Player();
        } else {
            Admin admin = new Admin();
            admin.setRole(Role.valueOf(ruolo));
            user = admin;
        }
        user.setId(rs.getLong("id"));
        user.setUsername(rs.getString("username"));
        user.setEmail(rs.getString("email"));
        user.setPasswordHash(rs.getString("password_hash"));
        user.setNome(rs.getString("nome"));
        user.setBio(rs.getString("bio"));
        user.setFotoProfilo(rs.getString("foto_profilo"));
        user.setStato(UserStatus.valueOf(rs.getString("stato")));
        user.setStatisticheVisibili(rs.getBoolean("statistiche_visibili"));
        return user;
    }
}
