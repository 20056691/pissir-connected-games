package it.uniupo.pissir.connectedgames.user.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTCreator;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.JWTVerifier;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.ConflictResponse;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.HttpResponseException;
import io.javalin.http.NotFoundResponse;
import io.javalin.http.UnauthorizedResponse;
import it.uniupo.pissir.connectedgames.infrastructure.db.DBManager;
import it.uniupo.pissir.connectedgames.user.dao.ExternalIdentityDAO;
import it.uniupo.pissir.connectedgames.user.dao.SessionDAO;
import it.uniupo.pissir.connectedgames.user.dao.UserDAO;
import it.uniupo.pissir.connectedgames.user.dto.auth.CompleteRegistrationRequest;
import it.uniupo.pissir.connectedgames.user.dto.auth.ExternalLoginPendingResponse;
import it.uniupo.pissir.connectedgames.user.dto.auth.ExternalLoginStep;
import it.uniupo.pissir.connectedgames.user.dto.auth.JwtResponse;
import it.uniupo.pissir.connectedgames.user.dto.auth.LinkAccountRequest;
import it.uniupo.pissir.connectedgames.user.dto.auth.OAuth2CallbackRequest;
import it.uniupo.pissir.connectedgames.user.dto.auth.ProviderResponse;
import it.uniupo.pissir.connectedgames.user.model.Admin;
import it.uniupo.pissir.connectedgames.user.model.IdentitaEsterna;
import it.uniupo.pissir.connectedgames.user.model.Player;
import it.uniupo.pissir.connectedgames.user.model.Session;
import it.uniupo.pissir.connectedgames.user.model.User;
import it.uniupo.pissir.connectedgames.user.model.UserStatus;
import org.mindrot.jbcrypt.BCrypt;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Autenticazione locale (UC-02) e federata con OpenID Connect (UC-03).
 *
 * <p>Il JWT della piattaforma è firmato con HMAC-SHA256 ed è valido finché esiste la sessione
 * corrispondente: il logout lo invalida subito. Lo stato del flusso federato (state, nonce,
 * code_verifier, pendingToken) e i tentativi di accesso errati sono conservati in memoria.
 */
public class AuthenticationService {

    private static final String ISSUER = "connectedgames-user-service";
    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final Duration LOCK_DURATION = Duration.ofMinutes(15);
    /** Validità della richiesta di autorizzazione e del pendingToken del flusso federato. */
    private static final Duration FEDERATED_STEP_TTL = Duration.ofMinutes(10);

    private final DBManager db;
    private final UserDAO userDAO;
    private final SessionDAO sessionDAO;
    private final ExternalIdentityDAO externalIdentityDAO;
    private final IdentityProviderClient identityProviderClient;
    private final List<ProviderResponse> providers;
    private final Algorithm algorithm;
    private final JWTVerifier verifier;
    private final Duration tokenTtl;
    private final SecureRandom random = new SecureRandom();

    private final Map<String, FailedLogins> failedLogins = new ConcurrentHashMap<>();
    /** Richieste di autorizzazione in corso presso i provider, per {@code state}. */
    private final Map<String, PendingAuthorization> pendingAuthorizations = new ConcurrentHashMap<>();
    /** Identità esterne verificate in attesa di collegamento o registrazione, per {@code pendingToken}. */
    private final Map<String, PendingExternalLogin> pendingLogins = new ConcurrentHashMap<>();

    public AuthenticationService(DBManager db, UserDAO userDAO, SessionDAO sessionDAO,
                                 ExternalIdentityDAO externalIdentityDAO,
                                 IdentityProviderClient identityProviderClient, List<ProviderResponse> providers,
                                 String jwtSecret, Duration tokenTtl) {
        this.db = db;
        this.userDAO = userDAO;
        this.sessionDAO = sessionDAO;
        this.externalIdentityDAO = externalIdentityDAO;
        this.identityProviderClient = identityProviderClient;
        this.providers = List.copyOf(providers);
        this.algorithm = Algorithm.HMAC256(jwtSecret);
        this.verifier = JWT.require(algorithm).withIssuer(ISSUER).build();
        this.tokenTtl = tokenTtl;
    }

    // --- Accesso locale (UC-02) ------------------------------------------------------------------

    public JwtResponse login(String email, String password) throws SQLException {
        if (email == null || email.isBlank() || password == null || password.isEmpty()) {
            throw new BadRequestResponse("E-mail e password sono obbligatorie.");
        }
        User user = checkLocalPassword(email, password);
        checkActive(user);
        return new JwtResponse(openSession(user));
    }

    public void logout(String token) throws SQLException {
        Session session = findValidSession(token);
        sessionDAO.delete(session.getId());
    }

    /** Restituisce l'utente titolare del token, se il token è valido e l'account è attivo. */
    public User validateToken(String token) throws SQLException {
        Session session = findValidSession(token);
        User user = userDAO.findById(session.getUserId()).orElseThrow(AuthenticationService::invalidToken);
        if (user.getStato() != UserStatus.ATTIVO) {
            throw invalidToken();
        }
        return user;
    }

    /**
     * Rinnova la sessione (non presente nel diagramma): emette un nuovo JWT con i dati correnti
     * dell'utente, compreso il ruolo appena cambiato dall'amministratore di piattaforma (UC-05), e
     * chiude la sessione del token precedente. Così il nuovo ruolo vale senza un nuovo accesso.
     */
    public JwtResponse refresh(String token) throws SQLException {
        Session session = findValidSession(token);
        User user = userDAO.findById(session.getUserId()).orElseThrow(AuthenticationService::invalidToken);
        if (user.getStato() != UserStatus.ATTIVO) {
            throw invalidToken();
        }
        String renewed = openSession(user);
        sessionDAO.delete(session.getId());
        return new JwtResponse(renewed);
    }

    // --- Accesso federato (UC-03) ----------------------------------------------------------------

    public List<ProviderResponse> getProviders() {
        return providers;
    }

    /** Prepara state, nonce e code_verifier e restituisce l'URL di autenticazione del provider. */
    public String authorize(String provider) {
        requireProvider(provider);
        removeExpired();
        String state = randomToken();
        String nonce = randomToken();
        String codeVerifier = randomToken();
        pendingAuthorizations.put(state, new PendingAuthorization(
                provider, nonce, codeVerifier, Instant.now().plus(FEDERATED_STEP_TTL)));
        return identityProviderClient.getAuthorizationUrl(provider, state, nonce, codeChallenge(codeVerifier));
    }

    /**
     * Completa l'accesso dopo il ritorno dal provider. Restituisce {@link JwtResponse} se
     * l'identità è già collegata a un account, altrimenti {@link ExternalLoginPendingResponse}
     * con il passo successivo.
     */
    public Object handleCallback(String provider, OAuth2CallbackRequest request) throws SQLException {
        requireProvider(provider);
        if (request == null || isBlank(request.code()) || isBlank(request.state())) {
            throw new BadRequestResponse("code e state sono obbligatori.");
        }
        PendingAuthorization authorization = pendingAuthorizations.remove(request.state());
        if (authorization == null || authorization.isExpired(Instant.now())
                || !authorization.provider().equals(provider)) {
            throw new BadRequestResponse("state non valido o scaduto.");
        }
        String idToken = identityProviderClient.exchangeCode(provider, request.code(), authorization.codeVerifier());
        IdentitaEsterna identity =
                identityProviderClient.validateIdentityToken(provider, idToken, authorization.nonce());

        Optional<IdentitaEsterna> linked =
                externalIdentityDAO.findByProviderAndSubject(provider, identity.getSubject());
        if (linked.isPresent()) {
            User user = userDAO.findById(linked.get().getUserId()).orElseThrow();
            checkActive(user);
            return new JwtResponse(openSession(user));
        }

        ExternalLoginStep step = userDAO.findByEmail(identity.getEmail()).isPresent()
                ? ExternalLoginStep.COLLEGAMENTO_ACCOUNT
                : ExternalLoginStep.COMPLETAMENTO_REGISTRAZIONE;
        String pendingToken = randomToken();
        pendingLogins.put(pendingToken,
                new PendingExternalLogin(identity, step, Instant.now().plus(FEDERATED_STEP_TTL)));
        return new ExternalLoginPendingResponse(step, pendingToken, identity.getEmail());
    }

    /** Collega l'identità esterna all'account locale con la stessa e-mail, confermato dalla password. */
    public JwtResponse confirmLink(LinkAccountRequest request) throws SQLException {
        if (request == null || isBlank(request.pendingToken()) || request.password() == null) {
            throw new BadRequestResponse("pendingToken e password sono obbligatori.");
        }
        PendingExternalLogin pending = pendingLogin(request.pendingToken(), ExternalLoginStep.COLLEGAMENTO_ACCOUNT);
        IdentitaEsterna identity = pending.identity();
        User user = checkLocalPassword(identity.getEmail(), request.password());
        checkActive(user);

        identity.setUserId(user.getId());
        identity.setDataCollegamento(Instant.now());
        try {
            externalIdentityDAO.save(identity);
        } catch (SQLException e) {
            if (UserService.UNIQUE_VIOLATION.equals(e.getSQLState())) {
                throw new BadRequestResponse("pendingToken già usato.");
            }
            throw e;
        }
        pendingLogins.remove(request.pendingToken());
        return new JwtResponse(openSession(user));
    }

    /** Crea un giocatore già attivo, senza password locale, collegato all'identità esterna. */
    public JwtResponse completeRegistration(CompleteRegistrationRequest request) throws SQLException {
        if (request == null || isBlank(request.pendingToken()) || isBlank(request.username())) {
            throw new BadRequestResponse("pendingToken e username sono obbligatori.");
        }
        PendingExternalLogin pending =
                pendingLogin(request.pendingToken(), ExternalLoginStep.COMPLETAMENTO_REGISTRAZIONE);
        String username = request.username().trim();
        if (!UserService.USERNAME.matcher(username).matches()) {
            throw new BadRequestResponse(UserService.USERNAME_RULE);
        }
        IdentitaEsterna identity = pending.identity();

        Player player = new Player();
        player.setUsername(username);
        player.setEmail(identity.getEmail());
        player.setStato(UserStatus.ATTIVO);
        db.beginTransaction();
        try {
            userDAO.save(player);
            identity.setUserId(player.getId());
            identity.setDataCollegamento(Instant.now());
            externalIdentityDAO.save(identity);
            db.commit();
        } catch (SQLException e) {
            db.rollback();
            if (UserService.UNIQUE_VIOLATION.equals(e.getSQLState())) {
                throw new ConflictResponse("Nickname già in uso.");
            }
            throw e;
        } catch (RuntimeException e) {
            db.rollback();
            throw e;
        }
        pendingLogins.remove(request.pendingToken());
        return new JwtResponse(openSession(player));
    }

    // --- Supporto --------------------------------------------------------------------------------

    /** Verifica la password locale, con blocco temporaneo dopo ripetuti tentativi errati (UC-02). */
    private User checkLocalPassword(String email, String password) throws SQLException {
        String key = email.trim().toLowerCase(Locale.ROOT);
        FailedLogins failures = failedLogins.get(key);
        if (failures != null && failures.isLocked(Instant.now())) {
            throw new HttpResponseException(429, "Troppi tentativi errati: riprova più tardi.", Map.of());
        }
        Optional<User> found = userDAO.findByEmail(key);
        // Gli account creati tramite provider esterno non hanno password locale.
        String hash = found.map(User::getPasswordHash).orElse(null);
        if (hash == null || !BCrypt.checkpw(password, hash)) {
            registerFailure(key);
            throw new UnauthorizedResponse("Credenziali errate.");
        }
        failedLogins.remove(key);
        return found.get();
    }

    private void registerFailure(String key) {
        Instant now = Instant.now();
        failedLogins.compute(key, (k, previous) -> {
            boolean restart = previous == null || (previous.lockedUntil() != null && !previous.isLocked(now));
            int count = restart ? 1 : previous.count() + 1;
            Instant lockedUntil = count >= MAX_FAILED_ATTEMPTS ? now.plus(LOCK_DURATION) : null;
            return new FailedLogins(count, lockedUntil);
        });
    }

    private static void checkActive(User user) {
        switch (user.getStato()) {
            case ATTIVO -> { }
            case IN_ATTESA -> throw new ForbiddenResponse("Account non ancora verificato: conferma l'indirizzo e-mail.");
            case SOSPESO -> throw new ForbiddenResponse("Account sospeso.");
            case DISABILITATO -> throw new ForbiddenResponse("Account disabilitato.");
        }
    }

    private String openSession(User user) throws SQLException {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(tokenTtl);
        JWTCreator.Builder builder = JWT.create()
                .withIssuer(ISSUER)
                .withSubject(user.getId().toString())
                .withJWTId(UUID.randomUUID().toString())
                .withClaim("username", user.getUsername())
                .withIssuedAt(now)
                .withExpiresAt(expiresAt);
        if (user instanceof Admin admin) {
            builder.withClaim("role", admin.getRole().name());
        }
        String token = builder.sign(algorithm);

        Session session = new Session();
        session.setToken(token);
        session.setUserId(user.getId());
        session.setScadenza(expiresAt);
        sessionDAO.save(session);
        return token;
    }

    private Session findValidSession(String token) throws SQLException {
        if (token == null || token.isBlank()) {
            throw new UnauthorizedResponse("Token assente.");
        }
        try {
            verifier.verify(token);
        } catch (JWTVerificationException e) {
            throw invalidToken();
        }
        Session session = sessionDAO.findByToken(token).orElseThrow(AuthenticationService::invalidToken);
        if (session.getScadenza().isBefore(Instant.now())) {
            throw invalidToken();
        }
        return session;
    }

    private void requireProvider(String provider) {
        if (providers.stream().noneMatch(p -> p.providerId().equals(provider))) {
            throw new NotFoundResponse("Provider non configurato: " + provider + ".");
        }
    }

    private PendingExternalLogin pendingLogin(String pendingToken, ExternalLoginStep step) {
        PendingExternalLogin pending = pendingLogins.get(pendingToken);
        if (pending == null || pending.isExpired(Instant.now()) || pending.step() != step) {
            throw new BadRequestResponse("pendingToken non valido, scaduto o già usato.");
        }
        return pending;
    }

    private void removeExpired() {
        Instant now = Instant.now();
        pendingAuthorizations.values().removeIf(pending -> pending.isExpired(now));
        pendingLogins.values().removeIf(pending -> pending.isExpired(now));
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** code_challenge PKCE con metodo S256: Base64URL(SHA-256(code_verifier)). */
    private static String codeChallenge(String codeVerifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 non disponibile", e);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static UnauthorizedResponse invalidToken() {
        return new UnauthorizedResponse("Token non valido o scaduto.");
    }

    private record FailedLogins(int count, Instant lockedUntil) {

        boolean isLocked(Instant now) {
            return lockedUntil != null && now.isBefore(lockedUntil);
        }
    }

    private record PendingAuthorization(String provider, String nonce, String codeVerifier, Instant expiresAt) {

        boolean isExpired(Instant now) {
            return !now.isBefore(expiresAt);
        }
    }

    private record PendingExternalLogin(IdentitaEsterna identity, ExternalLoginStep step, Instant expiresAt) {

        boolean isExpired(Instant now) {
            return !now.isBefore(expiresAt);
        }
    }
}
