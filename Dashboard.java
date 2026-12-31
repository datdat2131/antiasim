package vn.astrax.anti.integration;

import com.sun.net.httpserver.*;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

public final class Dashboard {
    private final HttpServer server;
    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    public Dashboard(String bind, int port, String token, Supplier<String> state,
                     BiConsumer<String, Boolean> toggle) throws IOException {
        server = HttpServer.create(new InetSocketAddress(bind, port), 0);
        server.setExecutor(pool);
        server.createContext("/", x -> {
            try (InputStream in = getClass().getResourceAsStream("/dashboard.html")) {
                reply(x, 200, "text/html; charset=utf-8", in.readAllBytes());
            }
        });
        server.createContext("/api/", x -> {
            String sent = x.getRequestHeaders().getFirst("X-Token");
            if (sent == null || !MessageDigest.isEqual(sent.getBytes(), token.getBytes())) {
                reply(x, 401, "text/plain", new byte[0]);
                return;
            }
            String[] part = x.getRequestURI().getPath().split("/"); // /api/toggle/<check>/<bool>
            if (x.getRequestMethod().equals("POST") && part.length == 5 && part[2].equals("toggle"))
                toggle.accept(part[3], Boolean.parseBoolean(part[4]));
            reply(x, 200, "application/json; charset=utf-8", state.get().getBytes(StandardCharsets.UTF_8));
        });
        server.start();
    }

    private static void reply(HttpExchange x, int code, String type, byte[] body) throws IOException {
        x.getResponseHeaders().set("Content-Type", type);
        x.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
        x.getResponseBody().write(body);
        x.close();
    }

    public void stop() { server.stop(0); pool.shutdown(); }
}
