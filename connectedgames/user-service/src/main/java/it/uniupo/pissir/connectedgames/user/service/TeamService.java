package it.uniupo.pissir.connectedgames.user.service;

import io.javalin.http.BadRequestResponse;
import io.javalin.http.ConflictResponse;
import io.javalin.http.NotFoundResponse;
import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.user.dao.TeamDAO;
import it.uniupo.pissir.connectedgames.user.model.Squadra;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * Gestione delle squadre (UC-17). I giocatori indicati entrano direttamente nella squadra; il
 * primo elemento di {@code playerIds} è il capitano.
 */
public class TeamService {

    private static final int NOME_MAX_LENGTH = 50;
    private static final String FOREIGN_KEY_VIOLATION = "23503";

    private final DBManager db;
    private final TeamDAO teamDAO;

    public TeamService(DBManager db, TeamDAO teamDAO) {
        this.db = db;
        this.teamDAO = teamDAO;
    }

    public Squadra createTeam(Squadra team) throws SQLException {
        validate(team);
        db.beginTransaction();
        try {
            teamDAO.save(team);
            db.commit();
            return team;
        } catch (SQLException e) {
            db.rollback();
            throw translate(e);
        } catch (RuntimeException e) {
            db.rollback();
            throw e;
        }
    }

    public Squadra getTeam(long id) throws SQLException {
        return teamDAO.findById(id)
                .orElseThrow(() -> new NotFoundResponse("Squadra " + id + " non trovata."));
    }

    /** Applica i campi valorizzati di {@code team}: nome e/o composizione. */
    public Squadra updateTeam(long id, Squadra team) throws SQLException {
        Squadra current = getTeam(id);
        if (team.getNome() != null) {
            current.setNome(team.getNome());
        }
        if (team.getPlayerIds() != null) {
            current.setPlayerIds(team.getPlayerIds());
        }
        validate(current);
        db.beginTransaction();
        try {
            teamDAO.update(current);
            db.commit();
            return current;
        } catch (SQLException e) {
            db.rollback();
            throw translate(e);
        } catch (RuntimeException e) {
            db.rollback();
            throw e;
        }
    }

    public void deleteTeam(long id) throws SQLException {
        getTeam(id);
        teamDAO.delete(id);
    }

    /** Controlla il nome ed elimina i duplicati da playerIds mantenendo l'ordine (e quindi il capitano). */
    private static void validate(Squadra team) {
        if (team.getNome() == null || team.getNome().isBlank()) {
            throw new BadRequestResponse("Il nome della squadra è obbligatorio.");
        }
        String nome = team.getNome().trim();
        if (nome.length() > NOME_MAX_LENGTH) {
            throw new BadRequestResponse("Il nome della squadra supera i " + NOME_MAX_LENGTH + " caratteri.");
        }
        team.setNome(nome);
        List<Long> playerIds = team.getPlayerIds() == null ? List.of() : team.getPlayerIds();
        team.setPlayerIds(new ArrayList<>(new LinkedHashSet<>(playerIds.stream().filter(Objects::nonNull).toList())));
    }

    /** Converte le violazioni di vincolo in risposte HTTP; restituisce invariate le altre eccezioni. */
    private static SQLException translate(SQLException e) {
        if (UserService.UNIQUE_VIOLATION.equals(e.getSQLState())) {
            throw new ConflictResponse("Nome della squadra già in uso.");
        }
        if (FOREIGN_KEY_VIOLATION.equals(e.getSQLState())) {
            throw new BadRequestResponse("Uno o più giocatori indicati non esistono.");
        }
        return e;
    }
}
