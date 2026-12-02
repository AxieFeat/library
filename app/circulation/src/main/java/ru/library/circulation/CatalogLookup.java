package ru.library.circulation;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;

@Component
class CatalogLookup {
  private final RestClient client;

  record Card(long id, boolean archived) {}

  CatalogLookup(@Value("${library.catalog-url}") String base) {
    var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    var factory = new JdkClientHttpRequestFactory(http);
    factory.setReadTimeout(Duration.ofSeconds(4));
    client = RestClient.builder().baseUrl(base).requestFactory(factory).build();
  }

  void requireActive(long bookId) {
    try {
      Card card = client.get().uri("/books/{id}", bookId).retrieve().body(Card.class);
      if (card == null || card.id() != bookId)
        throw new IllegalStateException("Некорректная карточка");
      if (card.archived())
        throw new ResponseStatusException(HttpStatus.CONFLICT, "Карточка находится в архиве.");
    } catch (HttpClientErrorException.NotFound ex) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Карточка каталога не найдена.");
    } catch (RestClientException | IllegalStateException ex) {
      throw new ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE, "Каталог недоступен. Повторите регистрацию позже.");
    }
  }
}
