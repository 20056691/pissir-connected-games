package it.uniupo.pissir.connectedgames.tournament.dao;

import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.tournament.model.IscrizioneTorneo;
import it.uniupo.pissir.connectedgames.tournament.model.RegistrationState;
import it.uniupo.pissir.connectedgames.tournament.model.RegistrationType;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Persistenza delle iscrizioni ai tornei (tabella {@code iscrizione_torneo}). */
public class RegistrationDAO {

    private static final String SELECT = "SELECT id, tournament_id, participant_id, participant_name, tipo, stato,"
            + " data_iscrizione FROM iscrizione_torneo";

    private final DBManager db;

    public RegistrationDAO(DBManager db) {
        this.db = db;
    }

    /** Registra l'iscrizione e ne imposta l'identificativo generato. */
    public IscrizioneTorneo save(IscrizioneTorneo registration) throws SQLException {
        String sql = "INSERT INTO iscrizione_torneo (tournament_id, participant_id, participant_name, tipo, stato,"
                + " data_iscrizione) VALUES (?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql, new String[] {"id"})) {
            ps.setLong(1, registration.getTournamentId());
            ps.setLong(2, registration.getParticipantId());
            ps.setString(3, registration.getParticipantName());
            ps.setString(4, registration.getTipo().name());
            ps.setString(5, registration.getStato().name());
            ps.setTimestamp(6, Timestamp.from(registration.getDataIscrizione()));
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                registration.setIdIscrizione(keys.getLong(1));
            }
            return registration;
        }
    }

    public Optional<IscrizioneTorneo> findById(long id) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE id = ?")) {
            ps.setLong(1, id);
            List<IscrizioneTorneo> registrations = list(ps);
            return registrations.isEmpty() ? Optional.empty() : Optional.of(registrations.get(0));
        }
    }

    /** Iscrizioni del torneo in ordine di iscrizione (l'ordine serve alla lista d'attesa). */
    public List<IscrizioneTorneo> findByTournamentId(long tournamentId) throws SQLException {
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement(SELECT + " WHERE tournament_id = ? ORDER BY data_iscrizione, id")) {
            ps.setLong(1, tournamentId);
            return list(ps);
        }
    }

    public Optional<IscrizioneTorneo> findByTournamentAndParticipant(long tournamentId, long participantId)
            throws SQLException {
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement(SELECT + " WHERE tournament_id = ? AND participant_id = ?")) {
            ps.setLong(1, tournamentId);
            ps.setLong(2, participantId);
            List<IscrizioneTorneo> registrations = list(ps);
            return registrations.isEmpty() ? Optional.empty() : Optional.of(registrations.get(0));
        }
    }

    public void update(IscrizioneTorneo registration) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(
                "UPDATE iscrizione_torneo SET participant_name = ?, tipo = ?, stato = ?, data_iscrizione = ? WHERE id = ?")) {
            ps.setString(1, registration.getParticipantName());
            ps.setString(2, registration.getTipo().name());
            ps.setString(3, registration.getStato().name());
            ps.setTimestamp(4, Timestamp.from(registration.getDataIscrizione()));
            ps.setLong(5, registration.getIdIscrizione());
            ps.executeUpdate();
        }
    }

    private static List<IscrizioneTorneo> list(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            List<IscrizioneTorneo> registrations = new ArrayList<>();
            while (rs.next()) {
                IscrizioneTorneo registration = new IscrizioneTorneo();
                registration.setIdIscrizione(rs.getLong("id"));
                registration.setTournamentId(rs.getLong("tournament_id"));
                registration.setParticipantId(rs.getLong("participant_id"));
                registration.setParticipantName(rs.getString("participant_name"));
                registration.setTipo(RegistrationType.valueOf(rs.getString("tipo")));
                registration.setStato(RegistrationState.valueOf(rs.getString("stato")));
                registration.setDataIscrizione(rs.getTimestamp("data_iscrizione").toInstant());
                registrations.add(registration);
            }
            return registrations;
        }
    }
}
