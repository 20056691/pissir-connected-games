package it.uniupo.pissir.connectedgames.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * Interfaccia web di Connected Games (non prevista dal diagramma, richiesta a parte). Serve le
 * pagine statiche dell'applicazione e inoltra ogni chiamata {@code /api/...} al microservizio
 * competente: il browser parla con un solo indirizzo, quindi i servizi non hanno bisogno di CORS.
 *
 * <p>Usa solo il JDK (server HTTP {@code com.sun.net.httpserver} e client {@code java.net.http}).
 */
public final class WebAppApplication {

    private static final System.Logger LOG = System.getLogger(WebAppApplication.class.getName());
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    /** Intestazioni della richiesta inoltrate ai servizi; le altre (Host, Cookie…) restano qui. */
    private static final List<String> FORWARDED_HEADERS = List.of("Authorization", "Content-Type", "Accept");
    private static final Map<String, String> CONTENT_TYPES = Map.of(
            "html", "text/html; charset=utf-8",
            "css", "text/css; charset=utf-8",
            "js", "text/javascript; charset=utf-8",
            "svg", "image/svg+xml",
            "png", "image/png",
            "ico", "image/x-icon",
            "json", "application/json; charset=utf-8");
    /** Pagine e script solo dallo stesso indirizzo; immagini anche da URL esterni (foto profilo, contenuti). */
    private static final String CONTENT_SECURITY_POLICY =
            "default-src 'self'; img-src 'self' data: https: http:; object-src 'none'; base-uri 'self'; frame-ancestors 'none'";

    private final Map<String, String> routes;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private WebAppApplication(Map<String, String> routes) {
        this.routes = routes;
    }

    public static void main(String[] args) throws IOException {
        String user = env("USER_SERVICE_URL", "http://localhost:8081");
        String game = env("GAME_SERVICE_URL", "http://localhost:8082");
        String match = env("MATCH_SERVICE_URL", "http://localhost:8083");
        String tournament = env("TOURNAMENT_SERVICE_URL", "http://localhost:8084");
        String statistics = env("STATISTICS_SERVICE_URL", "http://localhost:8085");
        String edge = env("EDGE_SERVICE_URL", "http://localhost:8086");

        // Prefisso del percorso → servizio che lo gestisce.
        Map<String, String> routes = new LinkedHashMap<>();
        routes.put("/api/users", user);
        routes.put("/api/auth", user);
        routes.put("/api/teams", user);
        routes.put("/api/games", game);
        routes.put("/api/game-types", game);
        routes.put("/api/locales", game);
        routes.put("/api/matches", match);
        routes.put("/api/events", match);
        routes.put("/api/tournaments", tournament);
        routes.put("/api/scheduled-matches", tournament);
        routes.put("/api/statistics", statistics);
        routes.put("/api/edges", edge);
        routes.replaceAll((prefix, url) -> url.replaceAll("/+$", ""));

        WebAppApplication app = new WebAppApplication(routes);
        int port = Integer.parseInt(env("PORT", "8080"));
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api/", app::proxy);
        server.createContext("/", app::staticFile);
        server.setExecutor(Executors.newFixedThreadPool(16));
        server.start();
        LOG.log(System.Logger.Level.INFO, "Interfaccia web su http://localhost:" + port + "/");
    }

    /** Inoltra la richiesta al servizio del prefisso e restituisce la sua risposta così com'è. */
    private void proxy(HttpExchange exchange) throws IOException {
        try (exchange) {
            URI uri = exchange.getRequestURI();
            String path = uri.getRawPath();
            String base = target(path);
            if (base == null) {
                sendError(exchange, 404, "Not Found", "Nessun servizio gestisce " + path + ".");
                return;
            }
            String query = uri.getRawQuery();
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path + (query == null ? "" : "?" + query)))
                    .timeout(TIMEOUT);
            for (String name : FORWARDED_HEADERS) {
                String value = exchange.getRequestHeaders().getFirst(name);
                if (value != null) {
                    request.header(name, value);
                }
            }
            byte[] body = exchange.getRequestBody().readAllBytes();
            request.method(exchange.getRequestMethod(),
                    body.length == 0 ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));

            HttpResponse<byte[]> response;
            try {
                response = httpClient.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
            } catch (IOException e) {
                sendError(exchange, 502, "Bad Gateway", "Servizio " + base + " non raggiungibile: è avviato?");
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                sendError(exchange, 502, "Bad Gateway", "Richiesta interrotta.");
                return;
            }
            response.headers().firstValue("Content-Type").ifPresent(v -> exchange.getResponseHeaders().set("Content-Type", v));
            response.headers().firstValue("Location").ifPresent(v -> exchange.getResponseHeaders().set("Location", v));
            send(exchange, response.statusCode(), response.body());
        }
    }

    /** Servizio competente per il percorso, oppure {@code null}. */
    private String target(String path) {
        for (Map.Entry<String, String> route : routes.entrySet()) {
            String prefix = route.getKey();
            if (path.equals(prefix) || path.startsWith(prefix + "/") || path.startsWith(prefix + "?")) {
                return route.getValue();
            }
        }
        return null;
    }

    /** File statici dell'applicazione, dalla cartella {@code public} delle risorse. */
    private void staticFile(HttpExchange exchange) throws IOException {
        try (exchange) {
            String method = exchange.getRequestMethod();
            if (!"GET".equals(method) && !"HEAD".equals(method)) {
                sendError(exchange, 405, "Method Not Allowed", "Metodo non ammesso.");
                return;
            }
            String path = exchange.getRequestURI().getPath();
            if (path.isEmpty() || path.equals("/")) {
                path = "/index.html";
            }
            if (path.contains("..") || path.contains("\\")) {
                sendError(exchange, 400, "Bad Request", "Percorso non valido.");
                return;
            }
            try (InputStream in = WebAppApplication.class.getResourceAsStream("/public" + path)) {
                if (in == null) {
                    sendError(exchange, 404, "Not Found", "Pagina non trovata.");
                    return;
                }
                String extension = path.substring(path.lastIndexOf('.') + 1);
                exchange.getResponseHeaders().set("Content-Type",
                        CONTENT_TYPES.getOrDefault(extension, "application/octet-stream"));
                exchange.getResponseHeaders().set("Cache-Control", "no-cache");
                exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
                exchange.getResponseHeaders().set("Content-Security-Policy", CONTENT_SECURITY_POLICY);
                send(exchange, 200, "HEAD".equals(method) ? new byte[0] : in.readAllBytes());
            }
        }
    }

    private static void send(HttpExchange exchange, int status, byte[] body) throws IOException {
        boolean empty = body.length == 0 || status == 204 || status == 304;
        exchange.sendResponseHeaders(status, empty ? -1 : body.length);
        if (!empty) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }
    }

    /** Errore nello stesso formato {@code ErrorResponse} dei servizi. */
    private static void sendError(HttpExchange exchange, int status, String error, String message) throws IOException {
        String json = "{\"timestamp\":\"" + Instant.now() + "\",\"status\":" + status + ",\"error\":\"" + error
                + "\",\"message\":\"" + message.replace("\\", "\\\\").replace("\"", "\\\"")
                + "\",\"path\":\"" + exchange.getRequestURI().getPath().replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        send(exchange, status, json.getBytes(StandardCharsets.UTF_8));
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
