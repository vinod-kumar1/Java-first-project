package API;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.json.JSONString;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.github.cdimascio.dotenv.Dotenv;

import javax.swing.plaf.nimbus.State;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.*;

import java.io.IOException;

import java.net.URI;
import java.util.*;


class APIHanlder<T> {
    public void printTable(HashMap<String, ArrayList<T>> map) {
        if (map.isEmpty()) return;

        // header
        System.out.println(String.join("\t", map.keySet()));

        // number of rows = size of any one column list
        int rows = map.values().iterator().next().size();

        for (int i = 0; i < rows; i++) {
            StringBuilder sb = new StringBuilder();
            for (ArrayList<T> column : map.values()) {
                sb.append(column.get(i)).append("\t");
            }
            System.out.println(sb);
        }
    }

    public void handleGet(HttpExchange ex, Statement sql) throws IOException {
        HashMap<String, ArrayList<String>> map = new HashMap<>();

        if (ex.getRequestURI().getPath().equals("/products")) {

            try {

                System.out.println("Products table");

                ResultSet res = sql.executeQuery("select * from products");
                ResultSetMetaData rsmd = res.getMetaData();
                int cols = rsmd.getColumnCount();


                for (int i = 1; i <= cols; i++) map.put(rsmd.getColumnName(i), new ArrayList<>());

                while (res.next()) {
                    for (String key : map.keySet()) {
                        map.get(key).add(res.getString(key));
                    }
                }
            } catch (SQLException err) {
                System.out.println(err.getMessage());
            }
        } else if (ex.getRequestURI().getPath().equals("/")) {
            sendResponse(ex, "Welcome", 200);
            ex.close();
            return;
        }

        ObjectMapper obj = new ObjectMapper();
        byte[] response = obj.writeValueAsString(map).getBytes();
        ex.getResponseHeaders().set("Content-Type", "application/json ; CHARSET = utf-8");
        ex.sendResponseHeaders(200, response.length);
        ex.getResponseBody().write(response);

        ex.close();

    }

    public void handlePost(HttpExchange ex, Statement driver) throws SQLException, IOException {

        if (ex.getRequestURI().getPath().equals("/products")) {
            URI url = ex.getRequestURI();

            System.out.println("create");

            ObjectMapper obj = new ObjectMapper();
            HashMap<String, Object> map = obj.readValue(ex.getRequestBody(), new TypeReference<HashMap<String, Object>>() {
            });

            String query = "insert into products ";
            String keys = "( ";
            String vals = "( ";
            int idx = 0, size = map.size() - 1;

            for (Map.Entry<String, Object> item : map.entrySet()) {
                keys += item.getKey() + (idx < size ? ", " : "");
                vals += (item.getValue() instanceof String ? "'" + item.getValue() + "'" : item.getValue()) + (idx < size ? ", " : "");
                idx++;
            }
            keys += ")";
            vals += ")";
            query += keys;
            query += " values ";
            query += vals + ";";

            System.out.println(query);

            String res = "{'status : 201'}";

            try {
                driver.executeUpdate(query);
                sendResponse(ex, res, 201);
            } catch (Exception err) {
                System.out.println(err.getMessage());
                ex.getResponseBody().write(err.toString().getBytes());
                ex.close();
            }


            System.out.println("req came in : " + ex.getRequestBody());
        }
    }

    public void sendResponse(HttpExchange ex, String message, int status) throws IOException {

        byte[] response = message.getBytes(StandardCharsets.UTF_8);
        ex.setAttribute("content-type", "application/json");
        ex.sendResponseHeaders(status, response.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(response);
        }
        ex.close();
    }

    public void handleDelete(HttpExchange ex, Statement driver, String sku) throws IOException, SQLException {
        if (sku == null) {
            sendResponse(ex, "{status : 'Invalid SKU'}", 404);
            System.out.println("Invalid sku");
            ex.close();
        }

        String query = "delete from products where sku=" + "'" + sku + "';";

        try {
            driver.executeUpdate(query);
            sendResponse(ex, "Removed the record : " + sku, 201);
        } catch (SQLException err) {
            System.out.println(err.getMessage());
            sendResponse(ex, err.getMessage(), 400);
        }
        ex.close();

    }

}


public class CustomHandler implements HttpHandler {

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        Dotenv dotenv = Dotenv.configure().load();
        String method = exchange.getRequestMethod();
        System.out.println(dotenv.get("mysql_username"));

        APIHanlder apiHanlder = new APIHanlder();
        Statement sql = null;

        try {

            Connection conn = DriverManager.getConnection(System.getenv().get("MYSQL_URL"));
            conn.setCatalog("sakila");
            Statement st = conn.createStatement();


            sql = st;
        } catch (SQLException e) {
            System.out.println("DB not connected \n " + e);
            throw new RuntimeException(e);
        }
        exchange.getResponseHeaders().set(
                "Access-Control-Allow-Origin",
                "*"
        );

        exchange.getResponseHeaders().set(
                "Access-Control-Allow-Methods",
                "GET, POST, DELETE, OPTIONS"
        );

        exchange.getResponseHeaders().set(
                "Access-Control-Allow-Headers",
                "Content-Type"
        );


        if ("OPTIONS".equalsIgnoreCase(method)) {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            return;
        }

        APIHanlder apiHanlder1 = new APIHanlder();

        switch (method) {
            case "GET":
                apiHanlder1.handleGet(exchange, sql);
                break;
            case "POST":
                try {
                    apiHanlder1.handlePost(exchange, sql);
                } catch (SQLException e) {
                    throw new RuntimeException(e);
                }
                break;
            case "DELETE":
                String params[] = exchange.getRequestURI().getQuery().split("&");
                String sku = null;

                for (String s : params) {
                    if (s.contains("sku")) {
                        sku = s.split("=")[1];
                        break;
                    }
                }
                try {
                    apiHanlder1.handleDelete(exchange, sql, sku);
                } catch (SQLException e) {
                    throw new RuntimeException(e);
                }
                break;

        }


    }
}


//curl --url 'http://localhost:9090/products' \
//  -X 'OPTIONS' \
//  -H 'Accept: */*' \
//  -H 'Access-Control-Request-Headers: content-type' \

//  -H 'Access-Control-Request-Method: POST' \
//  -H 'Origin: http://localhost:5173' \
//  -H 'Sec-Fetch-Mode: cors' \
//  -H 'User-Agent: Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36'