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
    var today = LocalDate.now();
    check(
        CIRCULATION
                .get("/statistics?from=" + today.minusDays(9) + "&to=" + today)
                .path("days")
                .size()
            == 10,
        "Произвольный диапазон дат");
    var hourly =
        CIRCULATION.get(
            "/statistics?fromTime="
                + Api.encode(today.minusDays(6).atStartOfDay().toString())
                + "&toTime="
                + Api.encode(today.atTime(23, 59).toString())
                + "&zone="
                + Api.encode(java.time.ZoneId.systemDefault().getId()));
    check(
        hourly.path("days").size() == 168 && hourly.path("days").get(0).path("hourly").asBoolean(),
        "Почасовая статистика за семь дней");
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
    long reader = open.get(0).path("readerId").asLong();
    check(
        reader > 0 && CIRCULATION.get("/readers/" + reader).path("id").asLong() == reader,
        "Выдача связана с зарегистрированным читателем");
    check(CIRCULATION.get("/history?readerId=" + reader).size() == 1, "История читателя");
    var beforeReader = CIRCULATION.get("/readers/" + reader);
    var changedReader =
        CIRCULATION.request(
            "PUT",
            "/readers/" + reader,
            Map.of(
                "fullName",
                "Тестовый читатель обновлён",
                "birthDate",
                "1991-02-03",
                "passportSeries",
                beforeReader.path("passportSeries").asText(),
                "passportNumber",
                beforeReader.path("passportNumber").asText(),
                "phone",
                "+79141234567"));
    check(
        changedReader.path("birthDate").asText().equals("1991-02-03")
            && changedReader.path("phone").asText().equals("+79141234567")
            && changedReader.path("fullName").asText().equals("Тестовый читатель обновлён")
            && changedReader.path("registeredOn").equals(beforeReader.path("registeredOn")),
        "Редактирование данных читателя с сохранением даты регистрации");
    var personal =
        CIRCULATION.get(
            "/readers/"
                + reader
                + "/statistics?fromTime="
                + Api.encode(today.atStartOfDay().toString())
                + "&toTime="
                + Api.encode(today.atTime(23, 59).toString())
                + "&zone="
                + Api.encode(java.time.ZoneId.systemDefault().getId()));
    check(
        personal.path("issued").asLong() == 1
            && personal.path("returned").asLong() == 0
            && personal.path("days").size() == 1,
        "Статистика читателя за период");
    var historyQuery = new java.util.HashMap<String, Object>();
    historyQuery.put("status", "ALL");
    historyQuery.put("q", "");
    historyQuery.put("bookIds", java.util.List.of());
    historyQuery.put("page", 1);
    historyQuery.put("size", 50);
    historyQuery.put("fromTime", null);
    historyQuery.put("toTime", null);
    historyQuery.put("zone", java.time.ZoneId.systemDefault().getId());
    var page = CIRCULATION.request("POST", "/history/page", historyQuery);
    check(
        page.path("total").asLong() >= 2 && page.path("entries").size() >= 2,
        "История без диапазона времени");
    historyQuery.put("sorting", java.util.List.of(Map.of("field", "BOOK", "ascending", true)));
    historyQuery.put(
        "bookOrder", java.util.List.of(fixture.unavailableBook, fixture.availableBook));
    historyQuery.put("size", 1);
    var firstSorted = CIRCULATION.request("POST", "/history/page", historyQuery);
    historyQuery.put("page", 2);
    var secondSorted = CIRCULATION.request("POST", "/history/page", historyQuery);
    check(
        firstSorted.path("entries").get(0).path("bookId").asLong() == fixture.unavailableBook
            && secondSorted.path("entries").get(0).path("bookId").asLong()
                == fixture.unavailableBook
            && id(firstSorted.path("entries").get(0)) != id(secondSorted.path("entries").get(0)),
        "Глобальная сортировка истории перед разбивкой на страницы");
    historyQuery.remove("sorting");
    historyQuery.remove("bookOrder");
    historyQuery.put("size", 50);
    historyQuery.put("page", 1);
    historyQuery.put("bookId", fixture.unavailableBook);
    historyQuery.put("fromTime", today.atStartOfDay().toString());
    historyQuery.put("toTime", today.atTime(23, 59).toString());
    page = CIRCULATION.request("POST", "/history/page", historyQuery);
    check(
        page.path("total").asLong() >= 2 && page.path("entries").size() >= 2,
        "История с диапазоном времени");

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
    expect(409, () -> CIRCULATION.request("DELETE", "/copies/" + copy, null));
    var returned = CIRCULATION.request("POST", "/loans/" + loan + "/return", null);
    check(!returned.path("returnedOn").isNull(), "Возврат после архивации сохраняется");
    expect(409, () -> CIRCULATION.request("POST", "/loans/" + loan + "/return", null));
    int beforeCopies = copies(fixture.availableBook).size();
    CIRCULATION.request("DELETE", "/copies/" + copy, null);
    check(
        copies(fixture.availableBook).size() == beforeCopies - 1
            && id(CIRCULATION.get("/loans?copyId=" + copy).get(0)) == loan,
        "Списание экземпляра сохраняет историю выдач");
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
    // Synthetic identity used only in the integration fixture.
    String code =
        String.format(
            "%010d", java.util.concurrent.ThreadLocalRandom.current().nextLong(10_000_000_000L));
    var reader =
        CIRCULATION.request(
            "POST",
            "/readers",
            Map.of(
                "fullName",
                "Тестовый Читатель " + ticket,
                "birthDate",
                "1990-01-01",
                "passportSeries",
                code.substring(0, 4),
                "passportNumber",
                code.substring(4),
                "phone",
                "+70000000000"));
    return CIRCULATION.request(
        "POST", "/loans", Map.of("copyId", copy, "readerId", id(reader), "dueOn", due.toString()));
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
