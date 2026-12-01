package it.uniupo.pissir.connectedgames.user.service;

import io.javalin.http.BadRequestResponse;
import io.javalin.http.ConflictResponse;
import io.javalin.http.NotFoundResponse;
import it.uniupo.pissir.connectedgames.user.dao.UserDAO;
import it.uniupo.pissir.connectedgames.user.dto.user.RegisterUserRequest;
import it.uniupo.pissir.connectedgames.user.dto.user.UpdateUserRequest;
import it.uniupo.pissir.connectedgames.user.model.Admin;
import it.uniupo.pissir.connectedgames.user.model.Player;
import it.uniupo.pissir.connectedgames.user.model.Role;
import it.uniupo.pissir.connectedgames.user.model.User;
import it.uniupo.pissir.connectedgames.user.model.UserStatus;
import org.mindrot.jbcrypt.BCrypt;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public class UserService {

    /** Regola del nickname, condivisa con la registrazione tramite provider esterno. */
    static final Pattern USERNAME = Pattern.compile("^[A-Za-z0-9_.-]{3,30}$");
    static final String USERNAME_RULE =
            "Lo username deve avere da 3 a 30 caratteri tra lettere, cifre, '.', '_' e '-'.";
    static final String UNIQUE_VIOLATION = "23505";

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final int EMAIL_MAX_LENGTH = 254;
    private static final int PASSWORD_MIN_LENGTH = 8;
    /** bcrypt considera solo i primi 72 byte della password. */
    private static final int PASSWORD_MAX_BYTES = 72;

    private final UserDAO userDAO;

    public UserService(UserDAO userDAO) {
        this.userDAO = userDAO;
    }

    /**
     * Registra un giocatore nello stato {@code IN_ATTESA} (UC-01). L'account diventa
     * {@code ATTIVO} dopo la conferma del recapito e-mail.
     */
    public User registerUser(RegisterUserRequest request) throws SQLException {
        if (request == null) {
            throw new BadRequestResponse("Dati di registrazione mancanti.");
        }
        String username = required(request.username(), "username");
        String email = required(request.email(), "email").toLowerCase(Locale.ROOT);
        String password = request.password();

        if (!USERNAME.matcher(username).matches()) {
            throw new BadRequestResponse(USERNAME_RULE);
        }
        if (email.length() > EMAIL_MAX_LENGTH || !EMAIL.matcher(email).matches()) {
            throw new BadRequestResponse("Indirizzo e-mail non valido.");
        }
        if (password == null || password.length() < PASSWORD_MIN_LENGTH
                || password.getBytes(StandardCharsets.UTF_8).length > PASSWORD_MAX_BYTES) {
            throw new BadRequestResponse("La password deve avere da " + PASSWORD_MIN_LENGTH + " a "
                    + PASSWORD_MAX_BYTES + " caratteri.");
        }
        if (userDAO.findByEmail(email).isPresent()) {
            throw new ConflictResponse("E-mail già associata a un account.");
        }

        Player player = new Player();
        player.setUsername(username);
        player.setEmail(email);
        player.setPasswordHash(BCrypt.hashpw(password, BCrypt.gensalt()));
        player.setNome(optional(request.nome(), "nome", 100));
        player.setStato(UserStatus.IN_ATTESA);
        try {
            return userDAO.save(player);
        } catch (SQLException e) {
            // L'e-mail è già stata verificata: il vincolo violato è quello sull'unicità del nickname.
            if (UNIQUE_VIOLATION.equals(e.getSQLState())) {
                throw new ConflictResponse("Username già in uso.");
            }
            throw e;
        }
    }

    public User getUser(long id) throws SQLException {
        return userDAO.findById(id)
                .orElseThrow(() -> new NotFoundResponse("Utente " + id + " non trovato."));
    }

    public List<User> getUsers() throws SQLException {
        return userDAO.findAll();
    }

    /**
     * Aggiorna nome, bio e foto profilo dell'utente (UC-04) e, se indicata, la visibilità delle
     * statistiche (UC-33).
     */
    public User updateUser(long id, UpdateUserRequest user) throws SQLException {
        if (user == null) {
            throw new BadRequestResponse("Dati del profilo mancanti.");
        }
        User current = getUser(id);
        current.setNome(optional(user.nome(), "nome", 100));
        current.setBio(optional(user.bio(), "bio", 1000));
        current.setFotoProfilo(optional(user.fotoProfilo(), "fotoProfilo", 500));
        if (user.statisticheVisibili() != null) {
            current.setStatisticheVisibili(user.statisticheVisibili());
        }
        userDAO.update(current);
        return current;
    }

    /**
     * Cambia lo stato dell'account (UC-05): attivazione, sospensione, disabilitazione. Metodo
     * aggiunto rispetto al diagramma; un account non {@code ATTIVO} non può più entrare.
     */
    public User changeStatus(long id, UserStatus stato) throws SQLException {
        if (stato == null) {
            throw new BadRequestResponse("Il campo stato è obbligatorio.");
        }
        User current = getUser(id);
        current.setStato(stato);
        userDAO.update(current);
        return current;
    }

    /**
     * Assegna all'utente {@code adminId} il ruolo di amministratore indicato, oppure lo riporta a
     * giocatore se {@code role} è {@code null} (UC-05).
     */
    public User manageRole(long adminId, Role role) throws SQLException {
        User current = getUser(adminId);
        User updated;
        if (role == null) {
            updated = new Player();
        } else {
            Admin admin = new Admin();
            admin.setRole(role);
            updated = admin;
        }
        updated.setId(current.getId());
        updated.setUsername(current.getUsername());
        updated.setEmail(current.getEmail());
        updated.setPasswordHash(current.getPasswordHash());
        updated.setNome(current.getNome());
        updated.setBio(current.getBio());
        updated.setFotoProfilo(current.getFotoProfilo());
        updated.setStato(current.getStato());
        updated.setStatisticheVisibili(current.getStatisticheVisibili());
        userDAO.update(updated);
        return updated;
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new BadRequestResponse("Il campo " + field + " è obbligatorio.");
        }
        return value.trim();
    }

    private static String optional(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BadRequestResponse("Il campo " + field + " supera i " + maxLength + " caratteri.");
        }
        return trimmed;
    }
}
