import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpExchange;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * BuildRight Construction — Plain Java HTTP Server
 * No Maven, no Spring, no external dependencies.
 *
 * Compile : javac BuildRightServer.java
 * Run     : java BuildRightServer
 *
 * Serves:
 *   GET  http://localhost:8080/          → index.html  (and any static file)
 *   POST http://localhost:8080/api/contact
 *   GET  http://localhost:8080/api/health
 */
public class BuildRightServer {

    private static final int    PORT        = 8080;
    // index.html lives one folder up from this server file
    private static final String STATIC_ROOT = Paths.get("..").toAbsolutePath().normalize().toString();

    public static void main(String[] args) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(PORT), 0);

        server.createContext("/api/contact", new ContactHandler());
        server.createContext("/api/health",  new HealthHandler());
        server.createContext("/",            new StaticHandler());   // catch-all for HTML/CSS/JS

        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();

        System.out.println("==============================================");
        System.out.println("  BuildRight Construction API is running");
        System.out.println("  Open: http://localhost:" + PORT + "/");
        System.out.println("  Static root: " + STATIC_ROOT);
        System.out.println("==============================================");
    }

    // ── MIME type map ─────────────────────────────────────────────────────

    private static final Map<String, String> MIME = Map.of(
        "html", "text/html; charset=UTF-8",
        "css",  "text/css",
        "js",   "application/javascript",
        "png",  "image/png",
        "jpg",  "image/jpeg",
        "jpeg", "image/jpeg",
        "svg",  "image/svg+xml",
        "ico",  "image/x-icon"
    );

    private static String mimeFor(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot == -1) return "application/octet-stream";
        return MIME.getOrDefault(filename.substring(dot + 1).toLowerCase(), "application/octet-stream");
    }

    // ── Static file handler ───────────────────────────────────────────────

    static class StaticHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String uriPath = exchange.getRequestURI().getPath();

            // Default to index.html for root
            if (uriPath.equals("/") || uriPath.isEmpty()) {
                uriPath = "/index.html";
            }

            // Prevent path traversal attacks
            Path filePath = Paths.get(STATIC_ROOT, uriPath).normalize();
            if (!filePath.startsWith(Paths.get(STATIC_ROOT).normalize())) {
                sendText(exchange, 403, "text/plain", "403 Forbidden");
                return;
            }

            File file = filePath.toFile();
            if (!file.exists() || !file.isFile()) {
                sendText(exchange, 404, "text/html; charset=UTF-8",
                    "<h2>404 — Page not found</h2><p><a href='/'>Go home</a></p>");
                return;
            }

            byte[] bytes = Files.readAllBytes(filePath);
            String mime  = mimeFor(file.getName());

            exchange.getResponseHeaders().add("Content-Type", mime);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        }
    }

    // ── Shared helpers ────────────────────────────────────────────────────

    private static void addCorsHeaders(HttpExchange exchange) {
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin",  "*");
        exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type");
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void sendText(HttpExchange exchange, int status, String mime, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", mime);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        try (InputStream is = exchange.getRequestBody()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    // ── JSON field extractor (no external library) ────────────────────────

    private static String jsonField(String json, String key) {
        String search = "\"" + key + "\"";
        int keyIdx = json.indexOf(search);
        if (keyIdx == -1) return "";

        int colon = json.indexOf(':', keyIdx + search.length());
        if (colon == -1) return "";

        int start = colon + 1;
        while (start < json.length() && (json.charAt(start) == ' ' || json.charAt(start) == '\t')) start++;
        if (start >= json.length() || json.charAt(start) != '"') return "";
        start++;

        StringBuilder value = new StringBuilder();
        for (int i = start; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) {
                char next = json.charAt(i + 1);
                if (next == '"')  { value.append('"');  i++; continue; }
                if (next == 'n')  { value.append('\n'); i++; continue; }
                if (next == 't')  { value.append('\t'); i++; continue; }
                if (next == '\\') { value.append('\\'); i++; continue; }
            }
            if (c == '"') break;
            value.append(c);
        }
        return value.toString();
    }

    // ── POST /api/contact ─────────────────────────────────────────────────

    static class ContactHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            addCorsHeaders(exchange);

            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                return;
            }

            String body      = readBody(exchange);
            String firstName = jsonField(body, "firstName");
            String lastName  = jsonField(body, "lastName");
            String email     = jsonField(body, "email");
            String phone     = jsonField(body, "phone");
            String service   = jsonField(body, "service");
            String message   = jsonField(body, "message");

            if (firstName.isBlank()) {
                sendJson(exchange, 400, "{\"error\":\"First name is required.\"}");
                return;
            }
            if (email.isBlank() || !email.contains("@")) {
                sendJson(exchange, 400, "{\"error\":\"A valid email address is required.\"}");
                return;
            }

            String timestamp = LocalDateTime.now()
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));

            System.out.println("\n=== New Enquiry [" + timestamp + "] ===");
            System.out.println("Name    : " + firstName + " " + lastName);
            System.out.println("Email   : " + email);
            System.out.println("Phone   : " + (phone.isBlank()   ? "N/A" : phone));
            System.out.println("Service : " + (service.isBlank() ? "N/A" : service));
            System.out.println("Message : " + (message.isBlank() ? "N/A" : message));
            System.out.println("==========================================");

            sendJson(exchange, 200,
                "{\"status\":\"success\",\"message\":\"Thank you, " + firstName + "! We will contact you shortly.\"}");
        }
    }

    // ── GET /api/health ───────────────────────────────────────────────────

    static class HealthHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            addCorsHeaders(exchange);
            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            sendJson(exchange, 200, "{\"status\":\"UP\",\"service\":\"BuildRight API\"}");
        }
    }
}
