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

final class LibraryData implements LibraryBackend {
  enum Availability {
    AVAILABLE,
    EXPECTED,
    OVERDUE,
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
      return stock.available > 0
          ? Availability.AVAILABLE
          : stock.nearestDue != null
              ? (LocalDate.parse(stock.nearestDue).isBefore(LocalDate.now())
                  ? Availability.OVERDUE
                  : Availability.EXPECTED)
              : Availability.UNAVAILABLE;
    }
  }

  record Search(List<Match> matches, String warning) {}

  record ReaderSummary(
      long id,
      String fullName,
      String birthDate,
      String registeredOn,
      long issued,
      long returned,
      long overdue) {
    ReaderSummary(long id, String fullName, String birthDate, String registeredOn) {
      this(id, fullName, birthDate, registeredOn, 0, 0, 0);
    }

    @Override
    public String toString() {
      return fullName + " · № " + id;
    }
  }

  record Reader(
      long id,
      String fullName,
      String birthDate,
      String passportSeries,
      String passportNumber,
      String phone,
      String registeredOn,
      boolean archived) {
    Reader(
        long id,
        String fullName,
        String birthDate,
        String passportSeries,
        String passportNumber,
        String phone,
        String registeredOn) {
      this(id, fullName, birthDate, passportSeries, passportNumber, phone, registeredOn, false);
    }

    ReaderSummary summary() {
      return new ReaderSummary(id, fullName, birthDate, registeredOn);
    }
  }

  record ReaderRegistration(
      String fullName,
      String birthDate,
      String passportSeries,
      String passportNumber,
      String phone) {}

  record ReaderUpdate(
      String fullName,
      String birthDate,
      String passportSeries,
      String passportNumber,
      String phone) {}

  record ReaderDay(String day, long issued, long returned, long overdue, long due) {}

  record ReaderStatistics(
      List<ReaderDay> days, long issued, long returned, long overdue, long due) {}

  record Copy(
      long id,
      long bookId,
      String inventory,
      Long loanId,
      String ticket,
      String dueOn,
      Long readerId,
      String readerName) {
    Copy(long id, long bookId, String inventory, Long loanId, String ticket, String dueOn) {
      this(id, bookId, inventory, loanId, ticket, dueOn, null, null);
    }

    String readerLabel() {
      return readerName == null ? "Билет " + ticket : readerName + " · № " + readerId;
    }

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
      String returnedOn,
      Long readerId,
      String readerName) {
    Entry(
        long id,
        long bookId,
        String inventory,
        String ticket,
        String issuedOn,
        String dueOn,
        String returnedOn) {
      this(id, bookId, inventory, ticket, issuedOn, dueOn, returnedOn, null, null);
    }

    String readerLabel() {
      return readerName == null ? ticket : readerName + " · № " + readerId;
    }

    String state() {
      if (returnedOn != null) return "Возвращён";
      return LocalDate.parse(dueOn).isBefore(LocalDate.now()) ? "Просрочен" : "На руках";
    }

    long returnDelayDays() {
      return returnedOn == null || dueOn == null
          ? 0
          : Math.max(
              0,
              java.time.temporal.ChronoUnit.DAYS.between(
                  LocalDate.parse(dueOn), LocalDate.parse(returnedOn)));
    }
  }

  record Totals(long total, long available, long overdue) {}

  record Day(String day, long issued, long returned, boolean hourly) {
    Day(String day, long issued, long returned) {
      this(day, issued, returned, false);
    }

    java.time.LocalDateTime time() {
      return day.length() == 10
          ? LocalDate.parse(day).atStartOfDay()
          : java.time.LocalDateTime.parse(day);
    }
  }

  record Popular(long bookId, long issued) {}

  record Statistics(Totals stock, List<Day> days, List<Popular> popular, long untimed) {
    Statistics(Totals stock, List<Day> days, List<Popular> popular) {
      this(stock, days, popular, 0);
    }
  }

  record Detail(Book book, List<Copy> copies, String warning) {}

  record History(List<Entry> entries, Map<Long, Book> books, boolean hasMore, String warning) {}

  enum HistoryField {
    BOOK,
    INVENTORY,
    READER,
    ISSUED,
    DUE,
    RETURNED,
    STATUS
  }

  record HistorySort(HistoryField field, boolean ascending) {}

  record HistoryPage(
      List<Entry> entries, Map<Long, Book> books, long total, int page, int size, String warning) {
    int lastPage() {
      return Math.max(1, (int) Math.min(Integer.MAX_VALUE, (total + size - 1) / size));
    }
  }

  record Analytics(Statistics statistics, Map<Long, Book> books, String warning) {}

  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
  private static final int HISTORY_SIZE = 50;

  private final Api catalog =
      new Api(
          System.getProperty(
              "library.catalog.url",
              System.getenv().getOrDefault("CATALOG_URL", "http://127.0.0.1:8081")));
  private final Api circulation =
      new Api(
          System.getProperty(
              "library.circulation.url",
              System.getenv().getOrDefault("CIRCULATION_URL", "http://127.0.0.1:8082")));

  @Override
  public ConnectionMonitor.State health() throws InterruptedException {
    return new ConnectionMonitor.State(up(catalog), up(circulation));
  }

  private static boolean up(Api service) throws InterruptedException {
    try {
      return "UP".equals(service.get("/health").path("status").asText());
    } catch (IOException | RuntimeException unavailable) {
      return false;
    }
  }

  @Override
  public Search search(String query, String genre, boolean archived)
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

  @Override
  public Analytics statistics(int days, boolean includeTitles)
      throws IOException, InterruptedException {
    var today = LocalDate.now();
    return statistics(today.minusDays(days - 1), today, includeTitles);
  }

  @Override
  public Analytics statistics(LocalDate from, LocalDate to, boolean includeTitles)
      throws IOException, InterruptedException {
    return statistics(new DateRangePicker.Range(from, to), includeTitles);
  }

  @Override
  public Analytics statistics(DateRangePicker.Range range, boolean includeTitles)
      throws IOException, InterruptedException {
    var data =
        value(
            circulation.get(
                "/statistics?fromTime="
                    + Api.encode(range.start().toString())
                    + "&toTime="
                    + Api.encode(range.end().toString())
                    + "&zone="
                    + Api.encode(java.time.ZoneId.systemDefault().getId())
                    + "&includePopular="
                    + includeTitles),
            Statistics.class);
    String warning = "";
    if (!includeTitles) return new Analytics(data, Map.of(), warning);
    try {
      return new Analytics(data, bookIndex(), warning);
    } catch (IOException ex) {
      return new Analytics(data, Map.of(), "Каталог недоступен. Книги указаны по номерам.");
    }
  }

  @Override
  public Detail detail(long id) throws IOException, InterruptedException {
    var book = value(catalog.get("/books/" + id), Book.class);
    try {
      var copies = list(circulation.get("/copies?bookId=" + id), Copy.class);
      return new Detail(book, copies, "");
    } catch (IOException ex) {
      return new Detail(book, List.of(), "Сервис выдачи недоступен. Обновите карточку.");
    }
  }

  @Override
  public History history(long bookId, String status, long before)
      throws IOException, InterruptedException {
    return history(bookId, 0, status, before);
  }

  @Override
  public History readerHistory(long readerId, String status, long before)
      throws IOException, InterruptedException {
    return history(0, readerId, status, before);
  }

  private History history(long bookId, long readerId, String status, long before)
      throws IOException, InterruptedException {
    var path =
        "/history?limit="
            + (HISTORY_SIZE + 1)
            + "&status="
            + status
            + (bookId == 0 ? "" : "&bookId=" + bookId)
            + (readerId == 0 ? "" : "&readerId=" + readerId)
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

  @Override
  public HistoryPage historyPage(
      long bookId,
      long readerId,
      String status,
      LocalDate from,
      LocalDate to,
      String query,
      int page,
      int size)
      throws IOException, InterruptedException {
    return historyPage(
        bookId,
        readerId,
        status,
        from == null ? null : new DateRangePicker.Range(from, to),
        query,
        page,
        size);
  }

  @Override
  public HistoryPage historyPage(
      long bookId,
      long readerId,
      String status,
      DateRangePicker.Range range,
      String query,
      int page,
      int size)
      throws IOException, InterruptedException {
    return historyPage(bookId, readerId, status, range, query, page, size, List.of());
  }

  @Override
  public HistoryPage historyPage(
      long bookId,
      long readerId,
      String status,
      DateRangePicker.Range range,
      String query,
      int page,
      int size,
      List<HistorySort> sorting)
      throws IOException, InterruptedException {
    Map<Long, Book> books;
    String warning;
    try {
      books = bookId == 0 ? bookIndex() : Map.of();
      warning = "";
    } catch (IOException unavailable) {
      books = Map.of();
      warning = "Каталог недоступен. Книги указаны по номерам.";
    }
    var matches =
        books.values().stream()
            .filter(
                book ->
                    UniversalSearch.matches(
                        query,
                        book.title(),
                        book.author(),
                        book.genre(),
                        java.util.Objects.toString(book.publicationYear(), "")))
            .map(Book::id)
            .toList();
    var body = new java.util.HashMap<String, Object>();
    body.put("bookId", bookId == 0 ? null : bookId);
    body.put("readerId", readerId == 0 ? null : readerId);
    body.put("status", status);
    body.put("fromTime", range == null ? null : range.start().toString());
    body.put("toTime", range == null ? null : range.end().toString());
    body.put("zone", java.time.ZoneId.systemDefault().getId());
    body.put("q", query);
    body.put("bookIds", query.isBlank() || bookId != 0 ? List.of() : matches);
    body.put("page", page);
    body.put("size", size);
    body.put("sorting", sorting);
    if (sorting.stream().anyMatch(sort -> sort.field() == HistoryField.BOOK)) {
      // The circulation service does not own catalog titles. Supply their
      // order as IDs so the server can sort across all loans before paging.
      var index = books;
      var collator = java.text.Collator.getInstance(java.util.Locale.forLanguageTag("ru"));
      body.put(
          "bookOrder",
          books.keySet().stream()
              .sorted(
                  java.util.Comparator.comparing((Long id) -> editionTitle(index, id), collator)
                      .thenComparingLong(Long::longValue))
              .toList());
    }
    var response = circulation.request("POST", "/history/page", body);
    return new HistoryPage(
        list(response.path("entries"), Entry.class),
        books,
        response.path("total").asLong(),
        response.path("page").asInt(),
        response.path("size").asInt(),
        warning);
  }

  @Override
  public Book save(Book previous, Map<String, Object> details)
      throws IOException, InterruptedException {
    return value(
        previous == null
            ? catalog.request("POST", "/books", details)
            : catalog.request(
                "PUT",
                "/books/" + previous.id,
                Map.of("version", previous.version, "details", details)),
        Book.class);
  }

  @Override
  public JsonNode archive(Book book) throws IOException, InterruptedException {
    return catalog.request("POST", "/books/" + book.id + "/archive?version=" + book.version, null);
  }

  @Override
  public JsonNode register(Book book, String inventory) throws IOException, InterruptedException {
    return circulation.request(
        "POST", "/copies", Map.of("bookId", book.id, "inventory", inventory));
  }

  @Override
  public JsonNode issue(Copy copy, Map<String, String> fields)
      throws IOException, InterruptedException {
    return circulation.request(
        "POST",
        "/loans",
        Map.of(
            "copyId",
            copy.id,
            "readerId",
            Long.parseLong(fields.get("readerId")),
            "dueOn",
            fields.get("dueOn")));
  }

  @Override
  public List<ReaderSummary> readers(String query) throws IOException, InterruptedException {
    return list(circulation.get("/readers?q=" + Api.encode(query)), ReaderSummary.class);
  }

  @Override
  public List<ReaderSummary> readerDirectory(String query)
      throws IOException, InterruptedException {
    var result = new ArrayList<ReaderSummary>();
    long after = 0;
    while (true) {
      String path =
          "/readers?q="
              + Api.encode(query)
              + "&limit=200"
              + (after == 0 ? "" : "&afterId=" + after);
      var batch = list(circulation.get(path), ReaderSummary.class);
      if (batch.isEmpty()) break;
      long next = batch.getLast().id();
      if (next <= after) throw new IOException("Сервис вернул повторяющуюся страницу читателей.");
      result.addAll(batch);
      if (batch.size() < 200) break;
      after = next;
    }
    return result;
  }

  @Override
  public Reader reader(long id) throws IOException, InterruptedException {
    return value(circulation.get("/readers/" + id), Reader.class);
  }

  @Override
  public Reader registerReader(ReaderRegistration registration)
      throws IOException, InterruptedException {
    return value(circulation.request("POST", "/readers", registration), Reader.class);
  }

  @Override
  public Reader archiveReader(long id) throws IOException, InterruptedException {
    return value(circulation.request("DELETE", "/readers/" + id, null), Reader.class);
  }

  @Override
  public Reader updateReader(long id, ReaderUpdate update)
      throws IOException, InterruptedException {
    return value(circulation.request("PUT", "/readers/" + id, update), Reader.class);
  }

  @Override
  public ReaderStatistics readerStatistics(long id, DateRangePicker.Range range)
      throws IOException, InterruptedException {
    return value(
        circulation.get(
            "/readers/"
                + id
                + "/statistics?fromTime="
                + Api.encode(range.start().toString())
                + "&toTime="
                + Api.encode(range.end().toString())
                + "&zone="
                + Api.encode(java.time.ZoneId.systemDefault().getId())),
        ReaderStatistics.class);
  }

  @Override
  public JsonNode archiveCopy(Copy copy) throws IOException, InterruptedException {
    return circulation.request("DELETE", "/copies/" + copy.id(), null);
  }

  @Override
  public JsonNode receive(Copy copy) throws IOException, InterruptedException {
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
