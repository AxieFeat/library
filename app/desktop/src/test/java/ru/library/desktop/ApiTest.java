package ru.library.desktop;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ApiTest {
  @Test
  void showsServiceConflictInRussian() throws Exception {
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    try {
      server.createContext(
          "/loans",
          call -> {
            byte[] body = "{\"detail\":\"Экземпляр уже выдан.\"}".getBytes(StandardCharsets.UTF_8);
            call.sendResponseHeaders(409, body.length);
            try (var out = call.getResponseBody()) {
              out.write(body);
            }
          });
      server.start();
      var api = new Api("http://localhost:" + server.getAddress().getPort());
      assertEquals(
          "Экземпляр уже выдан.",
          assertThrows(IOException.class, () -> api.get("/loans")).getMessage());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void reportsUnavailableEndpoint() throws Exception {
    int port;
    try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      port = socket.getLocalPort();
    }
    var api = new Api("http://localhost:" + port);
    assertTrue(
        assertThrows(IOException.class, () -> api.get("/health"))
            .getMessage()
            .contains("Нет связи"));
  }
}
