package it.uniupo.pissir.connectedgames.tournament.dao;

import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.tournament.model.IncontroProgrammato;
import it.uniupo.pissir.connectedgames.tournament.model.MatchScheduleState;
import it.uniupo.pissir.connectedgames.tournament.model.Torneo;
import it.uniupo.pissir.connectedgames.tournament.model.TournamentMode;
import it.uniupo.pissir.connectedgames.tournament.model.TournamentState;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Persistenza dei tornei (tabelle {@code torneo}, {@code torneo_locale}) e del loro calendario
 * ({@code incontro_programmato}, {@code incontro_contendente}). Le scritture vanno eseguite in una
 * transazione aperta dal service.
 */
public class TournamentDAO {

    private static final String SELECT = "SELECT id, nome, game_type_id, modalita, formato, registration_start,"
            + " registration_end, data_inizio, data_fine, scoring_criteria, tiebreak_criteria, stato,"
            + " max_partecipanti, regolamento_versione, classifica, classifica_aggiornata_il FROM torneo";
    private static final String SELECT_MATCHES =
            "SELECT id, tournament_id, locale_id, data_ora, stato FROM incontro_programmato";

    private final DBManager db;

    public TournamentDAO(DBManager db) {
        this.db = db;
    }

    /** Inserisce il torneo con i locali partecipanti e ne imposta l'identificativo generato. */
    public Torneo save(Torneo tournament) throws SQLException {
        String sql = "INSERT INTO torneo (nome, game_type_id, modalita, formato, registration_start, registration_end,"
                + " data_inizio, data_fine, scoring_criteria, tiebreak_criteria, stato, max_partecipanti,"
                + " regolamento_versione, classifica, classifica_aggiornata_il)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql, new String[] {"id"})) {
            ps.setString(1, tournament.getNome());
            ps.setLong(2, tournament.getGameTypeId());
            ps.setString(3, tournament.getModalita().name());
            ps.setString(4, tournament.getFormat());
            ps.setTimestamp(5, Timestamp.from(tournament.getRegistrationStart()));
            ps.setTimestamp(6, Timestamp.from(tournament.getRegistrationEnd()));
            ps.setTimestamp(7, Timestamp.from(tournament.getDataInizio()));
            ps.setTimestamp(8, Timestamp.from(tournament.getDataFine()));
            ps.setString(9, tournament.getScoringCriteria());
            ps.setString(10, tournament.getTiebreakCriteria());
            ps.setString(11, tournament.getStato().name());
            setNullableInt(ps, 12, tournament.getMaxPartecipanti());
            ps.setInt(13, tournament.getRegolamentoVersione());
            ps.setString(14, tournament.getClassifica());
            setNullableTimestamp(ps, 15, tournament.getClassificaAggiornataIl());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                tournament.setIdTorneo(keys.getLong(1));
            }
        }
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement("INSERT INTO torneo_locale (tournament_id, ordine, locale_id) VALUES (?, ?, ?)")) {
            List<Long> localeIds = tournament.getLocaleIds();
            for (int i = 0; i < localeIds.size(); i++) {
                ps.setLong(1, tournament.getIdTorneo());
                ps.setInt(2, i);
                ps.setLong(3, localeIds.get(i));
                ps.executeUpdate();
            }
        }
        return tournament;
    }

    public Optional<Torneo> findById(long id) throws SQLException {
        Torneo tournament;
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                tournament = map(rs);
            }
        }
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement("SELECT locale_id FROM torneo_locale WHERE tournament_id = ? ORDER BY ordine")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    tournament.getLocaleIds().add(rs.getLong("locale_id"));
                }
            }
        }
        return Optional.of(tournament);
    }

    public List<Torneo> findAll() throws SQLException {
        Map<Long, Torneo> tournaments = new LinkedHashMap<>();
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Torneo tournament = map(rs);
                tournaments.put(tournament.getIdTorneo(), tournament);
            }
        }
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement("SELECT tournament_id, locale_id FROM torneo_locale ORDER BY tournament_id, ordine");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Torneo tournament = tournaments.get(rs.getLong("tournament_id"));
                if (tournament != null) {
                    tournament.getLocaleIds().add(rs.getLong("locale_id"));
                }
            }
        }
        return new ArrayList<>(tournaments.values());
    }

    /** Aggiorna stato e classifica del torneo; gli altri dati non cambiano dopo la creazione. */
    public void update(Torneo tournament) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(
                "UPDATE torneo SET stato = ?, classifica = ?, classifica_aggiornata_il = ? WHERE id = ?")) {
            ps.setString(1, tournament.getStato().name());
            ps.setString(2, tournament.getClassifica());
            setNullableTimestamp(ps, 3, tournament.getClassificaAggiornataIl());
            ps.setLong(4, tournament.getIdTorneo());
            ps.executeUpdate();
        }
    }

    /**
     * Salva il calendario completo di un torneo: aggiorna gli incontri con identificativo, inserisce
     * quelli senza ed elimina gli incontri del torneo non più presenti. Gli identificativi degli
     * incontri esistenti, usati dalle partite come {@code incontroId}, restano invariati.
     */
    public void saveScheduledMatches(List<IncontroProgrammato> matches) throws SQLException {
        if (matches.isEmpty()) {
            return;
        }
        long tournamentId = matches.get(0).getTournamentId();
        Set<Long> kept = new HashSet<>();
        for (IncontroProgrammato match : matches) {
            if (match.getIdIncontro() == null) {
                insertMatch(match);
            } else {
                try (PreparedStatement ps = db.getConnection().prepareStatement(
                        "UPDATE incontro_programmato SET locale_id = ?, data_ora = ?, stato = ? WHERE id = ?")) {
                    ps.setLong(1, match.getLocaleId());
                    ps.setTimestamp(2, Timestamp.from(match.getDataOra()));
                    ps.setString(3, match.getStato().name());
                    ps.setLong(4, match.getIdIncontro());
                    ps.executeUpdate();
                }
            }
            kept.add(match.getIdIncontro());
        }
        for (IncontroProgrammato existing : findScheduledMatchesByTournamentId(tournamentId)) {
            if (!kept.contains(existing.getIdIncontro())) {
                try (PreparedStatement ps = db.getConnection()
                        .prepareStatement("DELETE FROM incontro_programmato WHERE id = ?")) {
                    ps.setLong(1, existing.getIdIncontro());
                    ps.executeUpdate();
                }
            }
        }
    }

    /** Incontri del torneo in ordine di data. */
    public List<IncontroProgrammato> findScheduledMatchesByTournamentId(long tournamentId) throws SQLException {
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement(SELECT_MATCHES + " WHERE tournament_id = ? ORDER BY data_ora, id")) {
            ps.setLong(1, tournamentId);
            return listMatches(ps);
        }
    }

    /** Singolo incontro (non presente nel diagramma: serve al Match Service per le partite di torneo). */
    public Optional<IncontroProgrammato> findScheduledMatchById(long id) throws SQLException {
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT_MATCHES + " WHERE id = ?")) {
            ps.setLong(1, id);
            List<IncontroProgrammato> matches = listMatches(ps);
            return matches.isEmpty() ? Optional.empty() : Optional.of(matches.get(0));
        }
    }

    private void insertMatch(IncontroProgrammato match) throws SQLException {
        String sql = "INSERT INTO incontro_programmato (tournament_id, locale_id, data_ora, stato) VALUES (?, ?, ?, ?)";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql, new String[] {"id"})) {
            ps.setLong(1, match.getTournamentId());
            ps.setLong(2, match.getLocaleId());
            ps.setTimestamp(3, Timestamp.from(match.getDataOra()));
            ps.setString(4, match.getStato().name());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                match.setIdIncontro(keys.getLong(1));
            }
        }
        try (PreparedStatement ps = db.getConnection().prepareStatement(
                "INSERT INTO incontro_contendente (incontro_id, ordine, contender_id) VALUES (?, ?, ?)")) {
            List<Long> contenderIds = match.getContenderIds();
            for (int i = 0; i < contenderIds.size(); i++) {
                ps.setLong(1, match.getIdIncontro());
                ps.setInt(2, i);
                ps.setLong(3, contenderIds.get(i));
                ps.executeUpdate();
            }
        }
    }

    private List<IncontroProgrammato> listMatches(PreparedStatement ps) throws SQLException {
        List<IncontroProgrammato> matches = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                IncontroProgrammato match = new IncontroProgrammato();
                match.setIdIncontro(rs.getLong("id"));
                match.setTournamentId(rs.getLong("tournament_id"));
                match.setLocaleId(rs.getLong("locale_id"));
                match.setDataOra(rs.getTimestamp("data_ora").toInstant());
                match.setStato(MatchScheduleState.valueOf(rs.getString("stato")));
                match.setContenderIds(new ArrayList<>());
                matches.add(match);
            }
        }
        try (PreparedStatement contenders = db.getConnection().prepareStatement(
                "SELECT contender_id FROM incontro_contendente WHERE incontro_id = ? ORDER BY ordine")) {
            for (IncontroProgrammato match : matches) {
                contenders.setLong(1, match.getIdIncontro());
                try (ResultSet rs = contenders.executeQuery()) {
                    while (rs.next()) {
                        match.getContenderIds().add(rs.getLong("contender_id"));
                    }
                }
            }
        }
        return matches;
    }

    private static Torneo map(ResultSet rs) throws SQLException {
        Torneo tournament = new Torneo();
        tournament.setIdTorneo(rs.getLong("id"));
        tournament.setNome(rs.getString("nome"));
        tournament.setGameTypeId(rs.getLong("game_type_id"));
        tournament.setModalita(TournamentMode.valueOf(rs.getString("modalita")));
        tournament.setFormat(rs.getString("formato"));
        tournament.setLocaleIds(new ArrayList<>());
        tournament.setRegistrationStart(rs.getTimestamp("registration_start").toInstant());
        tournament.setRegistrationEnd(rs.getTimestamp("registration_end").toInstant());
        tournament.setDataInizio(rs.getTimestamp("data_inizio").toInstant());
        tournament.setDataFine(rs.getTimestamp("data_fine").toInstant());
        tournament.setScoringCriteria(rs.getString("scoring_criteria"));
        tournament.setTiebreakCriteria(rs.getString("tiebreak_criteria"));
        tournament.setStato(TournamentState.valueOf(rs.getString("stato")));
        int max = rs.getInt("max_partecipanti");
        tournament.setMaxPartecipanti(rs.wasNull() ? null : max);
        tournament.setRegolamentoVersione(rs.getInt("regolamento_versione"));
        tournament.setClassifica(rs.getString("classifica"));
        Timestamp updatedAt = rs.getTimestamp("classifica_aggiornata_il");
        tournament.setClassificaAggiornataIl(updatedAt == null ? null : updatedAt.toInstant());
        return tournament;
    }

    private static void setNullableInt(PreparedStatement ps, int index, Integer value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }

    private static void setNullableTimestamp(PreparedStatement ps, int index, java.time.Instant value)
            throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
        } else {
            ps.setTimestamp(index, Timestamp.from(value));
        }
    }
}
