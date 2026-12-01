package it.uniupo.pissir.connectedgames.game.dao;

import it.uniupo.pissir.connectedgames.game.model.Attuatore;
import it.uniupo.pissir.connectedgames.game.model.Sensore;
import it.uniupo.pissir.connectedgames.game.model.TipoGioco;
import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Persistenza delle tipologie di gioco con sensori, attuatori e versioni del regolamento.
 * Le operazioni di scrittura vanno eseguite in una transazione aperta dal service.
 */
public class GameTypeDAO {

    private static final String SELECT =
            "SELECT id, nome, descrizione, numero_contendenti, regolamento, versione_regolamento FROM tipo_gioco";
    private static final String SELECT_SENSORS =
            "SELECT id, game_type_id, tipo, stato, descrizione, emulato, obbligatorio FROM sensore";
    private static final String SELECT_ACTUATORS =
            "SELECT id, game_type_id, tipo, stato, descrizione, emulato FROM attuatore";

    private final DBManager db;

    public GameTypeDAO(DBManager db) {
        this.db = db;
    }

    /** Inserisce la tipologia con i suoi componenti e ne imposta l'identificativo generato. */
    public TipoGioco save(TipoGioco gameType) throws SQLException {
        String sql = "INSERT INTO tipo_gioco (nome, descrizione, numero_contendenti, regolamento, versione_regolamento)"
                + " VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql, new String[] {"id"})) {
            bind(ps, gameType);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                gameType.setIdTipoGioco(keys.getLong(1));
            }
        }
        saveRegulationVersion(gameType);
        syncSensors(gameType);
        syncActuators(gameType);
        return gameType;
    }

    public Optional<TipoGioco> findById(long id) throws SQLException {
        TipoGioco gameType;
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                gameType = map(rs);
            }
        }
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement(SELECT_SENSORS + " WHERE game_type_id = ? ORDER BY id")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    gameType.getSensori().add(mapSensor(rs));
                }
            }
        }
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement(SELECT_ACTUATORS + " WHERE game_type_id = ? ORDER BY id")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    gameType.getAttuatori().add(mapActuator(rs));
                }
            }
        }
        return Optional.of(gameType);
    }

    public List<TipoGioco> findAll() throws SQLException {
        Map<Long, TipoGioco> gameTypes = new LinkedHashMap<>();
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT + " ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                TipoGioco gameType = map(rs);
                gameTypes.put(gameType.getIdTipoGioco(), gameType);
            }
        }
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT_SENSORS + " ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                TipoGioco gameType = gameTypes.get(rs.getLong("game_type_id"));
                if (gameType != null) {
                    gameType.getSensori().add(mapSensor(rs));
                }
            }
        }
        try (PreparedStatement ps = db.getConnection().prepareStatement(SELECT_ACTUATORS + " ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                TipoGioco gameType = gameTypes.get(rs.getLong("game_type_id"));
                if (gameType != null) {
                    gameType.getAttuatori().add(mapActuator(rs));
                }
            }
        }
        return new ArrayList<>(gameTypes.values());
    }

    /**
     * Aggiorna la tipologia: dati, nuova versione del regolamento (se non ancora memorizzata) e
     * componenti. I sensori e gli attuatori assenti dagli elenchi vengono eliminati.
     */
    public void update(TipoGioco gameType) throws SQLException {
        String sql = "UPDATE tipo_gioco SET nome = ?, descrizione = ?, numero_contendenti = ?, regolamento = ?,"
                + " versione_regolamento = ? WHERE id = ?";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql)) {
            bind(ps, gameType);
            ps.setLong(6, gameType.getIdTipoGioco());
            ps.executeUpdate();
        }
        saveRegulationVersion(gameType);
        syncSensors(gameType);
        syncActuators(gameType);
    }

    /**
     * Contenuto di una versione pubblicata del regolamento (non presente nel diagramma: serve a
     * congelare il regolamento scelto per un torneo).
     */
    public Optional<String> findRegulation(long gameTypeId, int versione) throws SQLException {
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement("SELECT contenuto FROM regolamento WHERE game_type_id = ? AND versione = ?")) {
            ps.setLong(1, gameTypeId);
            ps.setInt(2, versione);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(rs.getString("contenuto")) : Optional.empty();
            }
        }
    }

    /** Memorizza la versione corrente del regolamento; una versione già presente non viene modificata. */
    private void saveRegulationVersion(TipoGioco gameType) throws SQLException {
        if (gameType.getVersioneRegolamento() == null) {
            return;
        }
        String sql = "INSERT INTO regolamento (game_type_id, versione, contenuto) VALUES (?, ?, ?)"
                + " ON CONFLICT (game_type_id, versione) DO NOTHING";
        try (PreparedStatement ps = db.getConnection().prepareStatement(sql)) {
            ps.setLong(1, gameType.getIdTipoGioco());
            ps.setInt(2, gameType.getVersioneRegolamento());
            ps.setString(3, gameType.getRegolamento());
            ps.executeUpdate();
        }
    }

    private void syncSensors(TipoGioco gameType) throws SQLException {
        long gameTypeId = gameType.getIdTipoGioco();
        Set<Long> kept = new HashSet<>();
        String insert = "INSERT INTO sensore (game_type_id, tipo, stato, descrizione, emulato, obbligatorio)"
                + " VALUES (?, ?, ?, ?, ?, ?)";
        String update = "UPDATE sensore SET tipo = ?, stato = ?, descrizione = ?, emulato = ?, obbligatorio = ?"
                + " WHERE id = ? AND game_type_id = ?";
        for (Sensore sensor : gameType.getSensori()) {
            if (sensor.getIdSensore() == null) {
                try (PreparedStatement ps = db.getConnection().prepareStatement(insert, new String[] {"id"})) {
                    ps.setLong(1, gameTypeId);
                    ps.setString(2, sensor.getTipo());
                    ps.setString(3, sensor.getStato());
                    ps.setString(4, sensor.getDescrizione());
                    ps.setBoolean(5, sensor.getEmulato());
                    ps.setBoolean(6, sensor.getObbligatorio());
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        keys.next();
                        sensor.setIdSensore(keys.getLong(1));
                    }
                }
            } else {
                try (PreparedStatement ps = db.getConnection().prepareStatement(update)) {
                    ps.setString(1, sensor.getTipo());
                    ps.setString(2, sensor.getStato());
                    ps.setString(3, sensor.getDescrizione());
                    ps.setBoolean(4, sensor.getEmulato());
                    ps.setBoolean(5, sensor.getObbligatorio());
                    ps.setLong(6, sensor.getIdSensore());
                    ps.setLong(7, gameTypeId);
                    ps.executeUpdate();
                }
            }
            kept.add(sensor.getIdSensore());
        }
        deleteOthers("sensore", gameTypeId, kept);
    }

    private void syncActuators(TipoGioco gameType) throws SQLException {
        long gameTypeId = gameType.getIdTipoGioco();
        Set<Long> kept = new HashSet<>();
        String insert = "INSERT INTO attuatore (game_type_id, tipo, stato, descrizione, emulato) VALUES (?, ?, ?, ?, ?)";
        String update = "UPDATE attuatore SET tipo = ?, stato = ?, descrizione = ?, emulato = ?"
                + " WHERE id = ? AND game_type_id = ?";
        for (Attuatore actuator : gameType.getAttuatori()) {
            if (actuator.getIdAttuatore() == null) {
                try (PreparedStatement ps = db.getConnection().prepareStatement(insert, new String[] {"id"})) {
                    ps.setLong(1, gameTypeId);
                    ps.setString(2, actuator.getTipo());
                    ps.setString(3, actuator.getStato());
                    ps.setString(4, actuator.getDescrizione());
                    ps.setBoolean(5, actuator.getEmulato());
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        keys.next();
                        actuator.setIdAttuatore(keys.getLong(1));
                    }
                }
            } else {
                try (PreparedStatement ps = db.getConnection().prepareStatement(update)) {
                    ps.setString(1, actuator.getTipo());
                    ps.setString(2, actuator.getStato());
                    ps.setString(3, actuator.getDescrizione());
                    ps.setBoolean(4, actuator.getEmulato());
                    ps.setLong(5, actuator.getIdAttuatore());
                    ps.setLong(6, gameTypeId);
                    ps.executeUpdate();
                }
            }
            kept.add(actuator.getIdAttuatore());
        }
        deleteOthers("attuatore", gameTypeId, kept);
    }

    /** Elimina i componenti della tipologia che non compaiono più negli elenchi. */
    private void deleteOthers(String table, long gameTypeId, Set<Long> kept) throws SQLException {
        List<Long> existing = new ArrayList<>();
        try (PreparedStatement ps = db.getConnection()
                .prepareStatement("SELECT id FROM " + table + " WHERE game_type_id = ?")) {
            ps.setLong(1, gameTypeId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    existing.add(rs.getLong("id"));
                }
            }
        }
        try (PreparedStatement ps = db.getConnection().prepareStatement("DELETE FROM " + table + " WHERE id = ?")) {
            for (Long id : existing) {
                if (!kept.contains(id)) {
                    ps.setLong(1, id);
                    ps.executeUpdate();
                }
            }
        }
    }

    private static void bind(PreparedStatement ps, TipoGioco gameType) throws SQLException {
        ps.setString(1, gameType.getNome());
        ps.setString(2, gameType.getDescrizione());
        ps.setInt(3, gameType.getNumeroContendenti());
        ps.setString(4, gameType.getRegolamento());
        if (gameType.getVersioneRegolamento() == null) {
            ps.setNull(5, Types.INTEGER);
        } else {
            ps.setInt(5, gameType.getVersioneRegolamento());
        }
    }

    private static TipoGioco map(ResultSet rs) throws SQLException {
        TipoGioco gameType = new TipoGioco();
        gameType.setIdTipoGioco(rs.getLong("id"));
        gameType.setNome(rs.getString("nome"));
        gameType.setDescrizione(rs.getString("descrizione"));
        gameType.setNumeroContendenti(rs.getInt("numero_contendenti"));
        gameType.setRegolamento(rs.getString("regolamento"));
        int version = rs.getInt("versione_regolamento");
        gameType.setVersioneRegolamento(rs.wasNull() ? null : version);
        gameType.setSensori(new ArrayList<>());
        gameType.setAttuatori(new ArrayList<>());
        return gameType;
    }

    private static Sensore mapSensor(ResultSet rs) throws SQLException {
        Sensore sensor = new Sensore();
        sensor.setIdSensore(rs.getLong("id"));
        sensor.setTipo(rs.getString("tipo"));
        sensor.setStato(rs.getString("stato"));
        sensor.setDescrizione(rs.getString("descrizione"));
        sensor.setEmulato(rs.getBoolean("emulato"));
        sensor.setObbligatorio(rs.getBoolean("obbligatorio"));
        return sensor;
    }

    private static Attuatore mapActuator(ResultSet rs) throws SQLException {
        Attuatore actuator = new Attuatore();
        actuator.setIdAttuatore(rs.getLong("id"));
        actuator.setTipo(rs.getString("tipo"));
        actuator.setStato(rs.getString("stato"));
        actuator.setDescrizione(rs.getString("descrizione"));
        actuator.setEmulato(rs.getBoolean("emulato"));
        return actuator;
    }
}
