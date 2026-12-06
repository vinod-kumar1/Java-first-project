package API;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public class CustomHandler implements HttpHandler {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern COLUMN_NAME = Pattern.compile("[A-Za-z0-9_]+");

    @Override
    public void handle(HttpExchange ex) throws IOException {
        // If anything escapes a handler, the JDK HttpServer silently closes the
        // connection with no response, and a reverse proxy reports that as a 502.
        // So catch everything here, log it, and answer with a real 500.
        try {

            addCorsHeaders(ex);
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();

            System.out.println("HTTP Request: " + method + " " + path);

            if ("OPTIONS".equalsIgnoreCase(method)) {
                System.out.println("OPTIONS request received");
                ex.sendResponseHeaders(204, -1);
                return;
            }
            if (path.equals("/")) { // health check: must not depend on the DB
                System.out.println("GET / health check");
                send(ex, 200, "text/plain", "Welcome");
                ex.close();
                return;
            }
            if (!path.equals("/products")) {
                System.out.println("404: Unknown endpoint " + path);
                sendJson(ex, 404, Map.of("error", "Not found"));
                return;
            }

            // One connection per request, always closed.
            System.out.println("Connecting to database for " + method + " /products");

            try (Connection conn = connect()) {
                System.out.println("Database connected. Processing " + method + " /products");

                switch (method) {
                    case "GET" -> handleGet(ex, conn);
                    case "POST" -> handlePost(ex, conn);
                    case "DELETE" -> handleDelete(ex, conn);
                    default -> {
                        System.out.println("405: Method not allowed - " + method);
                        sendJson(ex, 405, Map.of("error", "Method not allowed"));
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            try {
                System.out.println("HTTP request failed: " + e);
                sendJson(ex, 500, Map.of("error", "Internal server error"));
            } catch (Exception ignored) {
                // response headers may already have been sent
            }
        } finally {
            ex.close();
        }
    }

    private static Connection connect() throws SQLException {
        // Must be a JDBC URL, e.g. jdbc:mysql://host:3306/dbname?user=...&password=...
        String url = System.getenv("MYSQL_URL");

        if (url == null || url.isBlank()) {
            System.out.println("Database connection failed: MYSQL_URL is missing");
            throw new SQLException("MYSQL_URL environment variable is not set");
        }
        System.out.println("Attempting MySQL connection");
        Connection conn = DriverManager.getConnection(url);
        System.out.println("MySQL connection established");

        try {
            conn.setCatalog(System.getenv().getOrDefault("MYSQL_DATABASE", conn.getCatalog()));
        } catch (SQLException e) {
            System.out.println("Error setting database catalog: " + e.getMessage());
            conn.close();
            throw e;
        }
        return conn;
    }

    private static void addCorsHeaders(HttpExchange ex) {
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS");
        ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
    }

    // GET /products -> {"col": [values...], ...} (same shape as before)
    private void handleGet(HttpExchange ex, Connection conn) throws SQLException, IOException {
        System.out.println("Handling GET /products");

        Map<String, List<String>> table = new LinkedHashMap<>();

        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("select * from products")) {
            System.out.println("GET SQL query executed");

            ResultSetMetaData md = rs.getMetaData();
            int cols = md.getColumnCount();

            System.out.println("GET: Number of columns: " + cols);

            for (int i = 1; i <= cols; i++) {
                table.put(md.getColumnName(i), new ArrayList<>());
            }
            while (rs.next()) {
                for (int i = 1; i <= cols; i++) {
                    table.get(md.getColumnName(i)).add(rs.getString(i));
                }
            }
        }
        System.out.println("GET /products completed. Sending response");
        sendJson(ex, 200, table);
    }

    // POST /products with a JSON body of column -> value
    private void handlePost(HttpExchange ex, Connection conn) throws IOException {
        System.out.println("Handling POST /products");

        Map<String, Object> body;
        try (InputStream in = ex.getRequestBody()) {
            body = MAPPER.readValue(in, new TypeReference<Map<String, Object>>() {
            });
        } catch (RuntimeException e) {
            System.out.println("POST: Invalid JSON - " + e.getMessage());
            sendJson(ex, 400, Map.of("error", "Invalid JSON body"));
            return;
        }
        if (body == null || body.isEmpty()) {
            System.out.println("POST: Empty request body");
            sendJson(ex, 400, Map.of("error", "Empty body"));
            return;
        }

        List<String> cols = new ArrayList<>(body.keySet());
        for (String c : cols) {
            // Column names can't be bound as parameters, so whitelist their characters.
            if (!COLUMN_NAME.matcher(c).matches()) {
                System.out.println("POST: Invalid column name - " + c);
                sendJson(ex, 400, Map.of("error", "Invalid column name: " + c));
                return;
            }
        }

        String sql = "insert into products (" + String.join(", ", cols) + ") values (" + "?, ".repeat(cols.size() - 1) + "?)";

        System.out.println("POST: Executing INSERT query");

        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < cols.size(); i++) {
                ps.setObject(i + 1, body.get(cols.get(i)));
            }
            ps.executeUpdate();
        } catch (SQLException e) {
            System.out.println("POST SQL error: " + e.getMessage());
            sendJson(ex, 400, Map.of("error", String.valueOf(e.getMessage())));
            return;
        }
        System.out.println("POST /products completed successfully");
        sendJson(ex, 201, Map.of("status", 201));
    }

    // DELETE /products?sku=ABC
    private void handleDelete(HttpExchange ex, Connection conn) throws IOException {
        System.out.println("Handling DELETE /products");

        String sku = queryParam(ex.getRequestURI().getRawQuery(), "sku");
        if (sku == null || sku.isBlank()) {
            System.out.println("DELETE: Missing SKU parameter");
            sendJson(ex, 400, Map.of("error", "sku query parameter is required"));
            return;
        }

        System.out.println("DELETE: Executing query");

        try (PreparedStatement ps = conn.prepareStatement("delete from products where sku = ?")) {
            ps.setString(1, sku);
            int deleted = ps.executeUpdate();
            if (deleted == 0) {
                System.out.println("DELETE: No matching product found");
                sendJson(ex, 404, Map.of("error", "No product with sku " + sku));
            } else {
                System.out.println("DELETE: Product deleted successfully");
                sendJson(ex, 200, Map.of("status", "Removed the record : " + sku));
            }
        } catch (SQLException e) {
            System.out.println("DELETE SQL error: " + e.getMessage());
            sendJson(ex, 400, Map.of("error", String.valueOf(e.getMessage())));
        }
    }

    private static String queryParam(String rawQuery, String name) {
        if (rawQuery == null) return null; // DELETE with no query string used to NPE here
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            String key = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
            if (key.equals(name)) {
                return eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static void sendJson(HttpExchange ex, int status, Object body) throws IOException {
        System.out.println("Sending HTTP response: " + status);
        send(ex, status, "application/json", MAPPER.writeValueAsString(body));
    }

    private static void send(HttpExchange ex, int status, String contentType, String body) throws IOException {
        System.out.println("Sending HTTP response: " + status + " (" + contentType + ")");
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", contentType + "; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}