package ru.library.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

final class Api {
  static final ObjectMapper JSON = new ObjectMapper();
  private final String base;
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

  static final class HttpFailure extends IOException {
    private final int status;

    HttpFailure(int status, String detail) {
      super(detail);
      this.status = status;
    }

    int status() {
      return status;
    }
  }

  Api(String base) {
    this.base = base.replaceFirst("/+$", "");
  }

  static String encode(String text) {
    return URLEncoder.encode(text, StandardCharsets.UTF_8);
  }

  JsonNode get(String path) throws IOException, InterruptedException {
    return request("GET", path, null);
  }

  JsonNode request(String method, String path, Object body)
      throws IOException, InterruptedException {
    var request =
        HttpRequest.newBuilder(URI.create(base + path))
            .timeout(Duration.ofSeconds(8))
            .header("Accept", "application/json, application/problem+json");
    if (body != null) request.header("Content-Type", "application/json");
    request.method(
        method,
        body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
    HttpResponse<String> reply;
    try {
      reply =
          http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    } catch (IOException ex) {
      throw new IOException("Нет связи с сервисом. Проверьте запуск и обновите данные.", ex);
    }
    if (reply.statusCode() / 100 != 2) {
      String message = "Ошибка сервиса HTTP " + reply.statusCode();
      try {
        message = JSON.readTree(reply.body()).path("detail").asText(message);
      } catch (IOException ignored) {
        /* Сервер вернул ответ без JSON. */
      }
      throw new HttpFailure(reply.statusCode(), message);
    }
    return JSON.readTree(reply.body());
  }
}
