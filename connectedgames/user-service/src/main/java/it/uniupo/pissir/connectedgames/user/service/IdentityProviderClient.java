package it.uniupo.pissir.connectedgames.user.service;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.auth0.jwk.Jwk;
import com.auth0.jwk.JwkException;
import com.auth0.jwk.JwkProvider;
import com.auth0.jwk.JwkProviderBuilder;
import com.auth0.jwk.NetworkException;
import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.auth0.jwt.interfaces.Verification;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.javalin.http.BadGatewayResponse;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.NotFoundResponse;
import it.uniupo.pissir.connectedgames.user.model.IdentitaEsterna;

/**
 * Client OpenID Connect verso i provider di identità esterni (UC-03): flusso Authorization Code
 * con PKCE. Gli endpoint del provider si ricavano dal documento di discovery dell'issuer.
 */
public class IdentityProviderClient {

    /** Provider registrato sulla piattaforma, con le credenziali del client OIDC. */
    public record ProviderConfig(String providerId, String nome, String issuer,
                                 String clientId, String clientSecret, String redirectUri) {
    }

    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(10);
    private static final String SCOPE = "openid email profile";
    /** Tolleranza temporale per piccoli disallineamenti degli orologi, in secondi. */
    private static final long CLOCK_SKEW_LEEWAY_SECONDS = 10L;

    private static final System.Logger LOG =
            System.getLogger(IdentityProviderClient.class.getName());

    private final Map<String, ProviderConfig> configs;
    private final Map<String, Discovery> discoveries = new ConcurrentHashMap<>();
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(HTTP_TIMEOUT).build();
    private final ObjectMapper mapper = new ObjectMapper();

    public IdentityProviderClient(List<ProviderConfig> providers) {
        this.configs = providers.stream().collect(Collectors.toMap(ProviderConfig::providerId, Function.identity()));
    }

    /** URL della pagina di autenticazione del provider, con state, nonce e code_challenge (S256). */
    public String getAuthorizationUrl(String provider, String state, String nonce, String codeChallenge) {
        ProviderConfig config = config(provider);
        return discovery(config).authorizationEndpoint() + "?" + form(Map.of(
                "response_type", "code",
                "client_id", config.clientId(),
                "redirect_uri", config.redirectUri(),
                "scope", SCOPE,
                "state", state,
                "nonce", nonce,
                "code_challenge", codeChallenge,
                "code_challenge_method", "S256"));
    }

    /** Scambia il codice di autorizzazione presso il provider e restituisce l'id_token. */
    public String exchangeCode(String provider, String code, String codeVerifier) {
        ProviderConfig config = config(provider);
        String body = form(Map.of(
                "grant_type", "authorization_code",
                "code", code,
                "redirect_uri", config.redirectUri(),
                "code_verifier", codeVerifier));
        String credentials = encode(config.clientId()) + ":" + encode(config.clientSecret());
        HttpRequest request = HttpRequest.newBuilder(URI.create(discovery(config).tokenEndpoint()))
                .timeout(HTTP_TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Authorization", "Basic "
                        + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = send(request, provider);
        if (response.statusCode() >= 500) {
            throw new BadGatewayResponse("Provider " + provider + " non raggiungibile.");
        }
        if (response.statusCode() != 200) {
            throw new BadRequestResponse("Codice di autorizzazione rifiutato dal provider.");
        }
        JsonNode idToken = readJson(response.body(), provider).get("id_token");
        if (idToken == null || !idToken.isTextual()) {
            throw new BadRequestResponse("Il provider non ha restituito un id_token.");
        }
        return idToken.asText();
    }

    /**
     * Verifica firma, {@code iss}, {@code aud}, {@code exp} e {@code nonce} dell'id_token e
     * restituisce l'identità esterna, non ancora collegata a un account.
     */
    public IdentitaEsterna validateIdentityToken(String provider, String idToken, String nonce) {
        ProviderConfig config = config(provider);
        Discovery discovery = discovery(config);
        DecodedJWT jwt;
        try {
            Jwk jwk = discovery.jwkProvider().get(JWT.decode(idToken).getKeyId());
            PublicKey key = jwk.getPublicKey();
            if (!(key instanceof RSAPublicKey rsaKey)) {
                throw new BadRequestResponse("Algoritmo di firma dell'id_token non supportato.");
            }

            // Configura tutti i controlli prima di costruire ed eseguire il verificatore.
            Verification verification = JWT.require(Algorithm.RSA256(rsaKey, null));
            if ("google".equals(provider)) {
                // Google documenta entrambe le forme del claim iss.
                verification.withIssuer("https://accounts.google.com", "accounts.google.com");
            } else {
                verification.withIssuer(discovery.issuer());
            }

            verification.withAudience(config.clientId())
                    .withClaim("nonce", nonce)
                    .acceptNotBefore(CLOCK_SKEW_LEEWAY_SECONDS)
                    .acceptIssuedAt(CLOCK_SKEW_LEEWAY_SECONDS);

            jwt = verification.build().verify(idToken);
        } catch (NetworkException e) {
            throw new BadGatewayResponse("Chiavi pubbliche del provider " + provider + " non raggiungibili.");
        } catch (JwkException | JWTVerificationException e) {
            LOG.log(System.Logger.Level.ERROR, "Validazione ID Token fallita", e);
            throw new BadRequestResponse("id_token non valido.");
        }

        String email = jwt.getClaim("email").asString();
        if (email == null || !Boolean.TRUE.equals(jwt.getClaim("email_verified").asBoolean())) {
            throw new BadRequestResponse("L'id_token non contiene un'e-mail verificata dal provider.");
        }
        IdentitaEsterna identity = new IdentitaEsterna();
        identity.setProvider(provider);
        identity.setSubject(jwt.getSubject());
        identity.setEmail(email.toLowerCase(Locale.ROOT));
        return identity;
    }

    private ProviderConfig config(String provider) {
        ProviderConfig config = configs.get(provider);
        if (config == null) {
            throw new NotFoundResponse("Provider non configurato: " + provider + ".");
        }
        return config;
    }

    /** Documento di discovery del provider, letto alla prima richiesta e poi riusato. */
    private Discovery discovery(ProviderConfig config) {
        Discovery cached = discoveries.get(config.providerId());
        if (cached != null) {
            return cached;
        }
        String url = config.issuer().replaceAll("/+$", "") + "/.well-known/openid-configuration";
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(HTTP_TIMEOUT).GET().build();
        HttpResponse<String> response = send(request, config.providerId());
        if (response.statusCode() != 200) {
            throw new BadGatewayResponse("Configurazione del provider " + config.providerId() + " non disponibile.");
        }
        JsonNode json = readJson(response.body(), config.providerId());
        JwkProvider jwkProvider;
        try {
            jwkProvider = new JwkProviderBuilder(URI.create(json.path("jwks_uri").asText()).toURL())
                    .cached(10, 24, TimeUnit.HOURS)
                    .build();
        } catch (MalformedURLException | IllegalArgumentException e) {
            throw new BadGatewayResponse("Configurazione del provider " + config.providerId() + " non valida.");
        }
        Discovery discovery = new Discovery(
                json.path("issuer").asText(),
                json.path("authorization_endpoint").asText(),
                json.path("token_endpoint").asText(),
                jwkProvider);
        discoveries.put(config.providerId(), discovery);
        return discovery;
    }

    private HttpResponse<String> send(HttpRequest request, String provider) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new BadGatewayResponse("Provider " + provider + " non raggiungibile.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BadGatewayResponse("Provider " + provider + " non raggiungibile.");
        }
    }

    private JsonNode readJson(String body, String provider) {
        try {
            return mapper.readTree(body);
        } catch (JsonProcessingException e) {
            throw new BadGatewayResponse("Risposta del provider " + provider + " non valida.");
        }
    }

    private static String form(Map<String, String> parameters) {
        return parameters.entrySet().stream()
                .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(Collectors.joining("&"));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private record Discovery(String issuer, String authorizationEndpoint, String tokenEndpoint,
                             JwkProvider jwkProvider) {
    }
}
