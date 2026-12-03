package ru.library.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

public final class ServiceScenario {
  private static final Api CATALOG =
      new Api(System.getenv().getOrDefault("CATALOG_URL", "http://127.0.0.1:8081"));
  private static final Api CIRCULATION =
      new Api(System.getenv().getOrDefault("CIRCULATION_URL", "http://127.0.0.1:8082"));

  record Fixture(long availableBook, long unavailableBook, String nearestDue) {}

  private ServiceScenario() {}

  public static void main(String[] args) throws Exception {
    for (var api : List.of(CATALOG, CIRCULATION)) {
      check(api.get("/health").path("status").asText().equals("UP"), "Готовность");
      check(!api.get("/v3/api-docs").path("paths").isEmpty(), "OpenAPI");
    }
    var before = CIRCULATION.get("/stock");
    var fixture = seed();
    var filtered = CATALOG.get("/books?q=" + Api.encode("ДОСТОЕВСК 2022 НОЧИ"));
    check(
        filtered.size() == 1 && id(filtered.get(0)) == fixture.unavailableBook,
        "Поиск по автору, названию и году одной строкой");
    var noYear =
        CATALOG.request(
            "POST",
            "/books",
            Map.of(
                "title",
                "Издание без года " + UUID.randomUUID(),
                "author",
                "Автор",
                "genre",
                "Тест"));
    check(noYear.path("publicationYear").isNull(), "Карточка без года");
    expect(400, () -> book("Недопустимый год", "Автор", 10000));
    var edited =
        CATALOG.request(
            "PUT",
            "/books/" + id(noYear),
            Map.of(
                "version",
                noYear.path("version").asLong(),
                "details",
                Map.of(
                    "title",
                    noYear.path("title").asText(),
                    "author",
                    "Автор",
                    "genre",
                    "Тест",
                    "publicationYear",
                    2024)));
    check(edited.path("publicationYear").asInt() == 2024, "Год сохраняется при редактировании");
    expect(
        409,
        () ->
            CATALOG.request(
                "PUT",
                "/books/" + id(noYear),
                Map.of(
                    "version",
                    0,
                    "details",
                    Map.of("title", "Обновление", "author", "Автор", "genre", "Тест"))));
    var stock = CIRCULATION.get("/stock");
    check(
        stock.path("total").asLong() - before.path("total").asLong() == 8
            && stock.path("available").asLong() - before.path("available").asLong() == 5,
        "Остатки учтены с открытыми выдачами");
    var byBook = new ArrayList<JsonNode>();
    CIRCULATION.get("/stock/by-book").forEach(byBook::add);
    var unavailable =
        byBook.stream()
            .filter(b -> b.path("bookId").asLong() == fixture.unavailableBook)
            .findFirst()
            .orElseThrow();
    check(
        unavailable.path("available").asInt() == 0
            && unavailable.path("nearestDue").asText().equals(fixture.nearestDue),
        "Ближайшая дата из двух открытых выдач");
    var stats = CIRCULATION.get("/statistics?days=30");
    check(
        stats.path("days").size() == 30
            && stats.path("stock").path("total").asLong() == stock.path("total").asLong(),
        "Статистика за выбранный период");
    expect(400, () -> CIRCULATION.get("/statistics?days=91"));
    expect(400, () -> CIRCULATION.get("/history?limit=0"));
    var open =
        CIRCULATION.get("/history?status=OPEN&bookId=" + fixture.unavailableBook + "&limit=1");
    check(open.size() == 1 && open.get(0).path("returnedOn").isNull(), "Фильтр истории");
    var older =
        CIRCULATION.get(
            "/history?status=OPEN&bookId="
                + fixture.unavailableBook
                + "&beforeId="
                + id(open.get(0)));
    check(older.size() == 1 && id(older.get(0)) < id(open.get(0)), "Пагинация истории");

    long copy = id(copies(fixture.availableBook).get(0));
    try (var threads = Executors.newFixedThreadPool(2)) {
      Callable<Integer> race =
          () -> {
            try {
              loan(copy, "QA-ДВ", LocalDate.now().plusDays(10));
              return 201;
            } catch (Api.HttpFailure ex) {
              return ex.status();
            }
          };
      var first = threads.submit(race);
      var second = threads.submit(race);
      check(
          first.get() + second.get() == 610 && !first.get().equals(second.get()),
          "Ровно одна из двух параллельных выдач сохранена");
    }
    var card = CATALOG.get("/books/" + fixture.availableBook);
    CATALOG.request(
        "POST",
        "/books/" + fixture.availableBook + "/archive?version=" + card.path("version").asLong(),
        null);
    check(
        CATALOG.get("/books/" + fixture.availableBook).path("archived").asBoolean(),
        "Карточка удалена из активного каталога через архив");
    expect(
        409,
        () -> copy(fixture.availableBook, "Архив-" + UUID.randomUUID().toString().substring(0, 8)));
    var activeLoan = CIRCULATION.get("/loans?copyId=" + copy).get(0);
    long loan = id(activeLoan);
    var returned = CIRCULATION.request("POST", "/loans/" + loan + "/return", null);
    check(!returned.path("returnedOn").isNull(), "Возврат после архивации сохраняется");
    expect(409, () -> CIRCULATION.request("POST", "/loans/" + loan + "/return", null));
  }

  static Fixture seed() throws Exception {
    var group = UUID.randomUUID().toString().substring(0, 5);
    long first = id(book("Белые ночи", "Фёдор Достоевский", 2018));
    long second = id(book("Белые ночи", "Фёдор Достоевский", 2022));
    long third = id(book("Капитанская дочка", "Александр Пушкин", 2020));
    long fourth = id(book("Гранатовый браслет", "Александр Куприн", 2016));
    long fifth = id(book("Вишнёвый сад", "Антон Чехов", 2019));
    long returned = id(copy(first, "БН-001-" + group));
    copy(first, "БН-002-" + group);
    copy(first, "БН-003-" + group);
    long outOne = id(copy(second, "БН-101-" + group));
    long outTwo = id(copy(second, "БН-102-" + group));
    copy(third, "КД-001-" + group);
    long outThree = id(copy(fourth, "ГБ-001-" + group));
    copy(fifth, "ВС-001-" + group);
    var nearby = LocalDate.now().plusDays(8);
    long loan = id(loan(returned, "ЧБ-204", nearby));
    CIRCULATION.request("POST", "/loans/" + loan + "/return", null);
    loan(outOne, "ЧБ-451", nearby);
    loan(outTwo, "ЧБ-316", nearby.plusDays(3));
    loan(outThree, "ЧБ-131", nearby.plusDays(2));
    return new Fixture(first, second, nearby.toString());
  }

  static JsonNode copies(long book) throws Exception {
    return CIRCULATION.get("/copies?bookId=" + book);
  }

  private static JsonNode book(String title, String author, int year) throws Exception {
    return CATALOG.request(
        "POST",
        "/books",
        Map.of(
            "title",
            title,
            "author",
            author,
            "genre",
            "Художественная литература",
            "publicationYear",
            year));
  }

  private static JsonNode copy(long book, String code) throws Exception {
    return CIRCULATION.request("POST", "/copies", Map.of("bookId", book, "inventory", code));
  }

  private static JsonNode loan(long copy, String ticket, LocalDate due) throws Exception {
    return CIRCULATION.request(
        "POST", "/loans", Map.of("copyId", copy, "ticket", ticket, "dueOn", due.toString()));
  }

  private static long id(JsonNode node) {
    return node.path("id").asLong();
  }

  static void check(boolean passed, String label) {
    if (!passed) throw new AssertionError(label);
    System.out.println("PASS " + label);
  }

  private static void expect(int status, Callable<?> call) throws Exception {
    try {
      call.call();
      throw new AssertionError("Ожидался HTTP " + status);
    } catch (Api.HttpFailure ex) {
      check(ex.status() == status && !ex.getMessage().isBlank(), "Ожидаемый HTTP " + status);
    }
  }
}
