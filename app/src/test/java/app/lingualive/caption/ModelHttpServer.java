package app.lingualive.caption;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** Minimal loopback fixture using only Java APIs available to Android unit tests. */
final class ModelHttpServer implements Closeable {
    interface Handler {
        void handle(Exchange exchange) throws IOException;
    }

    private final ServerSocket server = new ServerSocket(0, 0,
            InetAddress.getByName("127.0.0.1"));
    private final Map<String, Handler> routes = new ConcurrentHashMap<>();
    private final Thread worker;

    ModelHttpServer() throws IOException {
        worker = new Thread(this::serve, "model-test-http");
        worker.setDaemon(true);
        worker.start();
    }

    String origin() {
        return "http://127.0.0.1:" + server.getLocalPort();
    }

    void createContext(String path, Handler handler) {
        routes.put(path, handler);
    }

    private void serve() {
        while (!server.isClosed()) {
            try (Socket client = server.accept()) {
                client.setSoTimeout(5000);
                BufferedReader input = new BufferedReader(new InputStreamReader(
                        client.getInputStream(), StandardCharsets.US_ASCII));
                String request = input.readLine();
                if (request == null) continue;
                Headers headers = new Headers();
                String line;
                while ((line = input.readLine()) != null && !line.isEmpty()) {
                    int colon = line.indexOf(':');
                    if (colon > 0) {
                        headers.set(line.substring(0, colon), line.substring(colon + 1).trim());
                    }
                }
                Exchange exchange = new Exchange(client, headers);
                Handler handler = routes.get(request.split(" ")[1]);
                if (handler == null) {
                    exchange.sendResponseHeaders(404, -1);
                } else {
                    handler.handle(exchange);
                }
            } catch (IOException ignored) {
                // Invalid-range tests deliberately disconnect without consuming a response.
            }
        }
    }

    @Override public void close() throws IOException {
        server.close();
        try {
            worker.join(6000);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException(error);
        }
        if (worker.isAlive()) {
            throw new IOException("Loopback HTTP fixture did not stop");
        }
    }

    static final class Headers {
        private final Map<String, String> values = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

        String getFirst(String name) {
            return values.get(name);
        }

        void set(String name, String value) {
            values.put(name, value);
        }
    }

    static final class Exchange {
        private final Socket client;
        private final Headers requestHeaders;
        private final Headers responseHeaders = new Headers();

        Exchange(Socket client, Headers requestHeaders) {
            this.client = client;
            this.requestHeaders = requestHeaders;
        }

        Headers getRequestHeaders() {
            return requestHeaders;
        }

        Headers getResponseHeaders() {
            return responseHeaders;
        }

        void sendResponseHeaders(int status, long contentLength) throws IOException {
            responseHeaders.set("Content-Length", Long.toString(Math.max(0, contentLength)));
            responseHeaders.set("Connection", "close");
            StringBuilder response = new StringBuilder("HTTP/1.1 ")
                    .append(status).append(" Test\r\n");
            for (Map.Entry<String, String> header : responseHeaders.values.entrySet()) {
                response.append(header.getKey()).append(": ").append(header.getValue())
                        .append("\r\n");
            }
            response.append("\r\n");
            client.getOutputStream().write(response.toString().getBytes(StandardCharsets.US_ASCII));
        }

        OutputStream getResponseBody() throws IOException {
            return client.getOutputStream();
        }

        void close() throws IOException {
            client.close();
        }
    }
}
