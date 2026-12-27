package com.phoenix.management;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class OllamaClientTest {

    @Test
    void extractsInvoiceWhenOllamaLabelsJsonAsOctetStream() throws Exception {
        byte[] response = """
                {"done_reason":"stop","message":{"content":"{\\"documentType\\":\\"TAX_INVOICE\\",\\"items\\":[],\\"taxRows\\":[]}"}}
                """.strip().getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();

        try {
            OllamaClient client = new OllamaClient(
                    "http://127.0.0.1:" + server.getAddress().getPort(), "test-model");

            Invoice invoice = client.extract("invoice text", java.util.List.of());

            assertEquals("TAX_INVOICE", invoice.documentType());
        } finally {
            server.stop(0);
        }
    }
}
