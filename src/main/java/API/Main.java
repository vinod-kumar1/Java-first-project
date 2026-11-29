package API;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import API.CustomHandler;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

class Main {
    public static void main(String[] args) throws IOException {
        System.out.println("Started");
        HttpServer server = HttpServer.create(new InetSocketAddress(9090), 1);
        server.createContext("/", new CustomHandler());

        server.start();


    }

}
