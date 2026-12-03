package ru.library.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

final class LibraryData {
  enum Availability {
    AVAILABLE,
    UNAVAILABLE,
    UNKNOWN
  }

  record Book(
      long id,
      String title,
      String author,
      String genre,
      boolean archived,
      long version,
      Integer publicationYear) {
    String subtitle() {
      return author
          + "  ·  "
          + (publicationYear == null ? "Год не указан" : publicationYear)
          + "  ·  "
          + genre;
    }
  }

  record Stock(long bookId, long total, long available, String nearestDue) {}

  record Match(Book book, Stock stock) {
    Availability availability() {
      if (stock == null) return Availability.UNKNOWN;
      return stock.available > 0 ? Availability.AVAILABLE : Availability.UNAVAILABLE;
    }
  }

  record Search(List<Match> matches, String warning) {}

  record Copy(long id, long bookId, String inventory, Long loanId, String ticket, String dueOn) {
    boolean free() {
      return loanId == null;
    }
  }

  record Entry(
      long id,
      long bookId,
      String inventory,
      String ticket,
      String issuedOn,
      String dueOn,
      String returnedOn) {
    String state() {
      if (returnedOn != null) return "Возвращён";
      return LocalDate.parse(dueOn).isBefore(LocalDate.now()) ? "Просрочен" : "На руках";
    }
  }

  record Totals(long total, long available, long overdue) {}

  record Day(String day, long issued, long returned) {}

  record Popular(long bookId, long issued) {}

  record Statistics(Totals stock, List<Day> days, List<Popular> popular) {}

  record Detail(Book book, List<Copy> copies, List<Entry> history, String warning) {}

  record History(List<Entry> entries, Map<Long, Book> books, boolean hasMore, String warning) {}

  record Analytics(Statistics statistics, Map<Long, Book> books, String warning) {}

  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
  private static final int HISTORY_SIZE = 50;

  private final Api catalog =
      new Api(System.getenv().getOrDefault("CATALOG_URL", "http://127.0.0.1:8081"));
  private final Api circulation =
      new Api(System.getenv().getOrDefault("CIRCULATION_URL", "http://127.0.0.1:8082"));

  ConnectionMonitor.State health() throws InterruptedException {
    return new ConnectionMonitor.State(up(catalog), up(circulation));
  }

  private static boolean up(Api service) throws InterruptedException {
    try {
      return "UP".equals(service.get("/health").path("status").asText());
    } catch (IOException | RuntimeException unavailable) {
      return false;
    }
  }

  Search search(String query, String genre, boolean archived)
      throws IOException, InterruptedException {
    var books =
        list(
            catalog.get(
                "/books?q="
                    + Api.encode(query)
                    + "&genre="
                    + Api.encode(genre)
                    + "&archived="
                    + archived),
            Book.class);
    try {
      var stock =
          list(circulation.get("/stock/by-book"), Stock.class).stream()
              .collect(Collectors.toMap(Stock::bookId, Function.identity()));
      var results =
          books.stream()
              .map(
                  book ->
                      new Match(book, stock.getOrDefault(book.id, new Stock(book.id, 0, 0, null))))
              .sorted(Comparator.comparing(Match::availability))
              .toList();
      return new Search(results, "");
    } catch (IOException ex) {
      return new Search(
          books.stream().map(book -> new Match(book, null)).toList(),
          "Сервис выдачи недоступен. Наличие экземпляров неизвестно.");
    }
  }

  Analytics statistics(int days, boolean includeTitles) throws IOException, InterruptedException {
    var data = value(circulation.get("/statistics?days=" + days), Statistics.class);
    if (!includeTitles) return new Analytics(data, Map.of(), "");
    try {
      return new Analytics(data, bookIndex(), "");
    } catch (IOException ex) {
      return new Analytics(data, Map.of(), "Каталог недоступен. Книги указаны по номерам.");
    }
  }

  Detail detail(long id) throws IOException, InterruptedException {
    var book = value(catalog.get("/books/" + id), Book.class);
    try {
      var copies = list(circulation.get("/copies?bookId=" + id), Copy.class);
      var history = list(circulation.get("/history?bookId=" + id + "&limit=6"), Entry.class);
      return new Detail(book, copies, history, "");
    } catch (IOException ex) {
      return new Detail(book, List.of(), List.of(), "Сервис выдачи недоступен. Обновите карточку.");
    }
  }

  History history(long bookId, String status, long before)
      throws IOException, InterruptedException {
    var path =
        "/history?limit="
            + (HISTORY_SIZE + 1)
            + "&status="
            + status
            + (bookId == 0 ? "" : "&bookId=" + bookId)
            + (before == 0 ? "" : "&beforeId=" + before);
    var entries = list(circulation.get(path), Entry.class);
    var items = entries.stream().limit(HISTORY_SIZE).toList();
    try {
      return new History(items, bookIndex(), entries.size() > HISTORY_SIZE, "");
    } catch (IOException ex) {
      return new History(
          items,
          Map.of(),
          entries.size() > HISTORY_SIZE,
          "Каталог недоступен. Книги указаны по номерам.");
    }
  }

  private Map<Long, Book> bookIndex() throws IOException, InterruptedException {
    var books = new ArrayList<>(list(catalog.get("/books"), Book.class));
    books.addAll(list(catalog.get("/books?archived=true"), Book.class));
    return books.stream()
        .collect(Collectors.toMap(Book::id, Function.identity(), (first, last) -> last));
  }

  Book save(Book previous, Map<String, Object> details) throws IOException, InterruptedException {
    return value(
        previous == null
            ? catalog.request("POST", "/books", details)
            : catalog.request(
                "PUT",
                "/books/" + previous.id,
                Map.of("version", previous.version, "details", details)),
        Book.class);
  }

  JsonNode archive(Book book) throws IOException, InterruptedException {
    return catalog.request("POST", "/books/" + book.id + "/archive?version=" + book.version, null);
  }

  JsonNode register(Book book, String inventory) throws IOException, InterruptedException {
    return circulation.request(
        "POST", "/copies", Map.of("bookId", book.id, "inventory", inventory));
  }

  JsonNode issue(Copy copy, Map<String, String> fields) throws IOException, InterruptedException {
    return circulation.request(
        "POST",
        "/loans",
        Map.of("copyId", copy.id, "ticket", fields.get("ticket"), "dueOn", fields.get("dueOn")));
  }

  JsonNode receive(Copy copy) throws IOException, InterruptedException {
    return circulation.request("POST", "/loans/" + copy.loanId + "/return", null);
  }

  static String date(String value) {
    return value == null ? "—" : LocalDate.parse(value).format(DATE);
  }

  static String editionTitle(Map<Long, Book> books, long id) {
    var book = books.get(id);
    if (book == null) return "Книга № " + id;
    return book.publicationYear() == null
        ? book.title
        : book.title + " · " + book.publicationYear();
  }

  private static <T> T value(JsonNode node, Class<T> type) throws IOException {
    return Api.JSON.treeToValue(node, type);
  }

  private static <T> List<T> list(JsonNode node, Class<T> type) throws IOException {
    return Api.JSON.readerForListOf(type).readValue(node);
  }
}
