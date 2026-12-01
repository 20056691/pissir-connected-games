package it.uniupo.pissir.connectedgames.match.dao;

import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.match.model.MatchMode;
import it.uniupo.pissir.connectedgames.match.model.MatchState;
import it.uniupo.pissir.connectedgames.match.model.PartecipantePartita;
import it.uniupo.pissir.connectedgames.match.model.Partita;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Persistenza delle partite con i loro partecipanti (tabelle {@code partita},
 * {@code partecipante_partita}, {@code partecipante_giocatore}). La composizione dei
 * partecipanti è congelata: dopo l'inserimento cambiano solo punteggio ed esito.
 */
public class MatchDAO {

    /** Chiavi ammesse dal metodo {@link #findByFilters(Map)}. */
    public static final String PLAYER_ID = "playerId";
    public static final String GAME_ID = "gameId";
    public static final String INCONTRO_ID = "incontroId";
    public static final String STATO = "stato";
    public static final String MODALITA = "modalita";
    public static final String DATA_INIZIO = "dataInizio";
    public static final String DATA_FINE = "dataFine";

    private static final String SELECT = "SELECT p.id, p.game_id, p.incontro_id, p.modalita, p.data_ora, p.durata,"
            + " p.risultato, p.stato, p.regolamento_versione, p.regolamento FROM partita p";

    private final DBManager db;

    public MatchDAO(DBManager db) {
        this.db = db;
    }

    /** Inserisce la partita con i partecipanti e la loro composizione; imposta gli id generati. */
    public Partita save(Partita match) throws SQLException {
        String sql = "INSERT INTO partita (game_id, incontro_id, modalita, data_ora, durata, risultato, stato,"
                + " regolamento_versione, regolamento) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql, new String[] {"id"})) {
            ps.setLong(1, match.getGameId());
            setNullableLong(ps, 2, match.getIncontroId());
            ps.setString(3, match.getModalita().name());
            ps.setTimestamp(4, Timestamp.from(match.getDataOra()));
            setNullableInt(ps, 5, match.getDurata());
            ps.setString(6, match.getRisultato());
            ps.setString(7, match.getStato().name());
            ps.setInt(8, match.getRegolamentoVersione());
            ps.setString(9, match.getRegolamento());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                match.setIdPartita(keys.getLong(1));
            }
        }
        String participantSql = "INSERT INTO partecipante_partita (match_id, posizione, participant_id, punteggio, esito)"
                + " VALUES (?, ?, ?, ?, ?)";
        String playerSql = "INSERT INTO partecipante_giocatore (partecipante_id, ordine, player_id) VALUES (?, ?, ?)";
        List<PartecipantePartita> participants = match.getPartecipanti();
        for (int i = 0; i < participants.size(); i++) {
            PartecipantePartita participant = participants.get(i);
            try (PreparedStatement ps = db.getConnection().prepareStatement(participantSql, new String[] {"id"})) {
                ps.setLong(1, match.getIdPartita());
                ps.setInt(2, i + 1);
                setNullableLong(ps, 3, participant.getParticipantId());
                setNullableInt(ps, 4, participant.getPunteggio());
                ps.setString(5, participant.getEsito());
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    keys.next();
                    participant.setIdPartecipante(keys.getLong(1));
                }
            }
            try (PreparedStatement ps = db.getConnection().prepareStatement(playerSql)) {
                List<Long> playerIds = participant.getPlayerIds();
                for (int j = 0; j < playerIds.size(); j++) {
                    ps.setLong(1, participant.getIdPartecipante());
                    ps.setInt(2, j);
                    ps.setLong(3, playerIds.get(j));
                    ps.executeUpdate();
                }
            }
        }
        return match;
    }

    public Optional<Partita> findById(long id) throws SQLException {
        Partita match;
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE p.id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                match = map(rs);
            }
        }
        loadParticipants(match);
        return Optional.of(match);
    }

    /**
     * Partite che soddisfano tutti i filtri presenti, dalla più recente. Valori attesi:
     * {@code Long} per gli identificativi, {@link MatchState}, {@link MatchMode}, {@link Instant}
     * per le date. {@code playerId} seleziona le partite in cui il giocatore era fra i contendenti,
     * anche come membro di una squadra; gli ospiti non compaiono mai.
     */
    public List<Partita> findByFilters(Map<String, Object> filters) throws SQLException {
        StringBuilder sql = new StringBuilder(SELECT + " WHERE 1 = 1");
        List<Object> parameters = new ArrayList<>();
        if (filters.containsKey(PLAYER_ID)) {
            sql.append(" AND EXISTS (SELECT 1 FROM partecipante_partita pp JOIN partecipante_giocatore pg"
                    + " ON pg.partecipante_id = pp.id WHERE pp.match_id = p.id AND pg.player_id = ?)");
            parameters.add(filters.get(PLAYER_ID));
        }
        appendCondition(sql, parameters, filters, GAME_ID, " AND p.game_id = ?");
        appendCondition(sql, parameters, filters, INCONTRO_ID, " AND p.incontro_id = ?");
        appendCondition(sql, parameters, filters, STATO, " AND p.stato = ?");
        appendCondition(sql, parameters, filters, MODALITA, " AND p.modalita = ?");
        appendCondition(sql, parameters, filters, DATA_INIZIO, " AND p.data_ora >= ?");
        appendCondition(sql, parameters, filters, DATA_FINE, " AND p.data_ora <= ?");
        sql.append(" ORDER BY p.data_ora DESC, p.id DESC");

        List<Partita> matches = new ArrayList<>();
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql.toString())) {
            for (int i = 0; i < parameters.size(); i++) {
                Object value = parameters.get(i);
                if (value instanceof Long longValue) {
                    ps.setLong(i + 1, longValue);
                } else if (value instanceof Instant instant) {
                    ps.setTimestamp(i + 1, Timestamp.from(instant));
                } else {
                    ps.setString(i + 1, value.toString());
                }
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    matches.add(map(rs));
                }
            }
        }
        for (Partita match : matches) {
            loadParticipants(match);
        }
        return matches;
    }

    /** Aggiorna durata, risultato e stato della partita, e punteggio ed esito dei partecipanti. */
    public void update(Partita match) throws SQLException {
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement("UPDATE partita SET durata = ?, risultato = ?, stato = ? WHERE id = ?")) {
            setNullableInt(ps, 1, match.getDurata());
            ps.setString(2, match.getRisultato());
            ps.setString(3, match.getStato().name());
            ps.setLong(4, match.getIdPartita());
            ps.executeUpdate();
        }
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement("UPDATE partecipante_partita SET punteggio = ?, esito = ? WHERE id = ?")) {
            for (PartecipantePartita participant : match.getPartecipanti()) {
                setNullableInt(ps, 1, participant.getPunteggio());
                ps.setString(2, participant.getEsito());
                ps.setLong(3, participant.getIdPartecipante());
                ps.executeUpdate();
            }
        }
    }

    private void loadParticipants(Partita match) throws SQLException {
        String sql = "SELECT pp.id, pp.participant_id, pp.punteggio, pp.esito, pg.player_id"
                + " FROM partecipante_partita pp LEFT JOIN partecipante_giocatore pg ON pg.partecipante_id = pp.id"
                + " WHERE pp.match_id = ? ORDER BY pp.posizione, pg.ordine";
        Map<Long, PartecipantePartita> participants = new LinkedHashMap<>();
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql)) {
            ps.setLong(1, match.getIdPartita());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long id = rs.getLong("id");
                    PartecipantePartita participant = participants.get(id);
                    if (participant == null) {
                        participant = new PartecipantePartita();
                        participant.setIdPartecipante(id);
                        participant.setParticipantId(nullableLong(rs, "participant_id"));
                        participant.setPunteggio(nullableInt(rs, "punteggio"));
                        participant.setEsito(rs.getString("esito"));
                        participant.setPlayerIds(new ArrayList<>());
                        participants.put(id, participant);
                    }
                    Long playerId = nullableLong(rs, "player_id");
                    if (playerId != null) {
                        participant.getPlayerIds().add(playerId);
                    }
                }
            }
        }
        match.setPartecipanti(new ArrayList<>(participants.values()));
    }

    private static void appendCondition(StringBuilder sql, List<Object> parameters, Map<String, Object> filters,
                                        String key, String condition) {
        if (filters.containsKey(key)) {
            sql.append(condition);
            parameters.add(filters.get(key));
        }
    }

    private static Partita map(ResultSet rs) throws SQLException {
        Partita match = new Partita();
        match.setIdPartita(rs.getLong("id"));
        match.setGameId(rs.getLong("game_id"));
        match.setIncontroId(nullableLong(rs, "incontro_id"));
        match.setModalita(MatchMode.valueOf(rs.getString("modalita")));
        match.setDataOra(rs.getTimestamp("data_ora").toInstant());
        match.setDurata(nullableInt(rs, "durata"));
        match.setRisultato(rs.getString("risultato"));
        match.setStato(MatchState.valueOf(rs.getString("stato")));
        match.setRegolamentoVersione(rs.getInt("regolamento_versione"));
        match.setRegolamento(rs.getString("regolamento"));
        return match;
    }

    private static void setNullableLong(PreparedStatement ps, int index, Long value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }

    private static void setNullableInt(PreparedStatement ps, int index, Integer value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }
}
