package ru.library.desktop;

import static ru.library.desktop.LibraryData.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.*;

/** Volatile fixture for testing the production JavaFX presentation without HTTP or a database. */
final class OfflineLibraryData implements LibraryBackend {
  private final Map<Long, Book> books = new LinkedHashMap<>();
  private final Map<Long, Copy> copies = new LinkedHashMap<>();
  private final Map<Long, Entry> entries = new LinkedHashMap<>();
  private final Map<Long, Reader> readers = new LinkedHashMap<>();
  private long nextReader = 1;
  private long nextBook = 5;
  private long nextCopy = 9;
  private long nextEntry = 5;
  private final LocalDate today = LocalDate.now();
  volatile boolean historyUnavailable;

  OfflineLibraryData() {
    addBook(1, "Белые ночи", "Фёдор Достоевский", 2018);
    addBook(2, "Белые ночи", "Фёдор Достоевский", 2022);
    addBook(3, "Капитанская дочка", "Александр Пушкин", 2020);
    addBook(4, "Гранатовый браслет", "Александр Куприн", 2016);
    for (int i = 0; i < 12; i++)
      addBook(nextBook++, "Тест прокрутки " + (i + 1), "Учебный автор", 2024);
    for (int i = 0; i < 105; i++) {
      long id = nextReader++;
      readers.put(
          id,
          new Reader(
              id,
              "Читатель макета " + id,
              "1990-01-01",
              "0000",
              String.format("%06d", id),
              "+70000000000",
              today.minusYears(1).toString()));
    }
    copies.put(1L, new Copy(1, 1, "БН-001", null, null, null));
    copies.put(2L, new Copy(2, 1, "БН-002", null, null, null));
    copies.put(3L, new Copy(3, 1, "БН-003", null, null, null));
    copies.put(4L, new Copy(4, 2, "БН-101", 2L, "ЧБ-451", due(8)));
    copies.put(5L, new Copy(5, 2, "БН-102", 3L, "ЧБ-316", due(11)));
    copies.put(6L, new Copy(6, 3, "КД-001", null, null, null));
    copies.put(7L, new Copy(7, 4, "ГБ-001", 4L, "ЧБ-131", due(-1)));
    entries.put(1L, new Entry(1, 1, "БН-001", "ЧБ-204", day(-5), due(-3), day(-1)));
    entries.put(2L, new Entry(2, 2, "БН-101", "ЧБ-451", day(-5), due(8), null));
    entries.put(3L, new Entry(3, 2, "БН-102", "ЧБ-316", day(-4), due(11), null));
    entries.put(4L, new Entry(4, 4, "ГБ-001", "ЧБ-131", day(-16), due(-1), null));
  }

  static ServiceScenario.Fixture fixture() {
    return new ServiceScenario.Fixture(1, 2, LocalDate.now().plusDays(8).toString());
  }

  private void addBook(long id, String title, String author, int year) {
    books.put(id, new Book(id, title, author, "Художественная литература", false, 1, year));
  }

  private String day(int delta) {
    return today.plusDays(delta).toString();
  }

  private String due(int delta) {
    return day(delta);
  }

  @Override
  public ConnectionMonitor.State health() {
    return new ConnectionMonitor.State(true, true);
  }

  @Override
  public synchronized Search search(String query, String genre, boolean archived) {
    simulateLoading(240);
    var tokens = query.toLowerCase(Locale.ROOT).strip().split("\\s+");
    var matches =
        books.values().stream()
            .filter(book -> book.archived() == archived)
            .filter(
                book ->
                    book.genre().toLowerCase(Locale.ROOT).contains(genre.toLowerCase(Locale.ROOT)))
            .filter(
                book -> {
                  var text = (book.title() + " " + book.subtitle()).toLowerCase(Locale.ROOT);
                  return Arrays.stream(tokens).allMatch(text::contains);
                })
            .map(book -> new Match(book, stock(book.id())))
            .sorted(Comparator.comparing(Match::availability))
            .toList();
    return new Search(matches, "");
  }

  private Stock stock(long bookId) {
    var items = copies.values().stream().filter(c -> c.bookId() == bookId).toList();
    return new Stock(
        bookId,
        items.size(),
        items.stream().filter(Copy::free).count(),
        items.stream()
            .map(Copy::dueOn)
            .filter(Objects::nonNull)
            .min(String::compareTo)
            .orElse(null));
  }

  @Override
  public synchronized Analytics statistics(int days, boolean includeTitles) {
    return statistics(today.minusDays(days - 1), today, includeTitles);
  }

  @Override
  public synchronized Analytics statistics(LocalDate from, LocalDate to, boolean includeTitles) {
    simulateLoading(480);
    var daily = new ArrayList<Day>();
    for (var current = from; !current.isAfter(to); current = current.plusDays(1)) {
      var date = current.toString();
      daily.add(
          new Day(
              date,
              entries.values().stream().filter(e -> date.equals(e.issuedOn())).count(),
              entries.values().stream().filter(e -> date.equals(e.returnedOn())).count()));
    }
    var stock =
        new Totals(
            copies.size(),
            copies.values().stream().filter(Copy::free).count(),
            entries.values().stream().filter(e -> e.state().equals("Просрочен")).count());
    var popular =
        books.values().stream()
            .map(
                book ->
                    new Popular(
                        book.id(),
                        entries.values().stream()
                            .filter(e -> e.bookId() == book.id())
                            .filter(
                                e ->
                                    !LocalDate.parse(e.issuedOn()).isBefore(from)
                                        && !LocalDate.parse(e.issuedOn()).isAfter(to))
                            .count()))
            .filter(value -> value.issued() > 0)
            .sorted(Comparator.comparingLong(Popular::issued).reversed())
            .toList();
    return new Analytics(
        new Statistics(stock, daily, popular), includeTitles ? Map.copyOf(books) : Map.of(), "");
  }

  @Override
  public synchronized Analytics statistics(DateRangePicker.Range range, boolean includeTitles) {
    var daily = statistics(range.from(), range.to(), includeTitles);
    if (!range.hourly()) return daily;
    var points = new ArrayList<Day>();
    var start = range.start().truncatedTo(java.time.temporal.ChronoUnit.HOURS);
    var end = range.end().truncatedTo(java.time.temporal.ChronoUnit.HOURS);
    for (var hour = start; !hour.isAfter(end); hour = hour.plusHours(1)) {
      final var bucket = hour;
      long issued =
          entries.values().stream()
              .filter(e -> eventHour(e.issuedOn(), e.id(), false, range, bucket))
              .count();
      long returned =
          entries.values().stream()
              .filter(e -> eventHour(e.returnedOn(), e.id(), true, range, bucket))
              .count();
      points.add(new Day(hour.toString(), issued, returned, true));
    }
    var counts =
        entries.values().stream()
            .filter(
                e -> {
                  var time =
                      LocalDate.parse(e.issuedOn())
                          .atTime((int) (8 + e.id() % 10), (int) (e.id() % 60));
                  return !time.isBefore(range.start()) && !time.isAfter(range.end());
                })
            .collect(
                java.util.stream.Collectors.groupingBy(
                    Entry::bookId, java.util.stream.Collectors.counting()));
    var popular =
        counts.entrySet().stream()
            .map(e -> new Popular(e.getKey(), e.getValue()))
            .sorted(Comparator.comparingLong(Popular::issued).reversed())
            .toList();
    return new Analytics(
        new Statistics(daily.statistics().stock(), points, popular), daily.books(), "");
  }

  private static boolean eventHour(
      String date,
      long id,
      boolean returned,
      DateRangePicker.Range range,
      java.time.LocalDateTime bucket) {
    if (date == null) return false;
    var time =
        LocalDate.parse(date).atTime((int) (returned ? 19 + id % 4 : 8 + id % 10), (int) (id % 60));
    return !time.isBefore(range.start())
        && !time.isAfter(range.end())
        && time.truncatedTo(java.time.temporal.ChronoUnit.HOURS).equals(bucket);
  }

  @Override
  public synchronized Detail detail(long id) {
    return new Detail(
        books.get(id), copies.values().stream().filter(c -> c.bookId() == id).toList(), "");
  }

  @Override
  public synchronized History history(long bookId, String status, long before) {
    return history(bookId, 0, status, before);
  }

  @Override
  public synchronized History readerHistory(long readerId, String status, long before) {
    return history(0, readerId, status, before);
  }

  private History history(long bookId, long readerId, String status, long before) {
    var result =
        entries.values().stream()
            .filter(e -> bookId == 0 || e.bookId() == bookId)
            .filter(e -> readerId == 0 || Objects.equals(e.readerId(), readerId))
            .filter(e -> before == 0 || e.id() < before)
            .filter(
                e ->
                    switch (status) {
                      case "OPEN" -> e.returnedOn() == null;
                      case "OVERDUE" -> e.state().equals("Просрочен");
                      case "RETURNED" -> e.returnedOn() != null;
                      default -> true;
                    })
            .sorted(Comparator.comparingLong(Entry::id).reversed())
            .toList();
    return new History(result, Map.copyOf(books), false, "");
  }

  @Override
  public synchronized Book save(Book previous, Map<String, Object> details) {
    long id = previous == null ? nextBook++ : previous.id();
    var book =
        new Book(
            id,
            (String) details.get("title"),
            (String) details.get("author"),
            (String) details.get("genre"),
            previous != null && previous.archived(),
            previous == null ? 1 : previous.version() + 1,
            (Integer) details.get("publicationYear"));
    books.put(id, book);
    return book;
  }

  @Override
  public synchronized JsonNode archive(Book book) {
    books.put(
        book.id(),
        new Book(
            book.id(),
            book.title(),
            book.author(),
            book.genre(),
            true,
            book.version() + 1,
            book.publicationYear()));
    return Api.JSON.createObjectNode();
  }

  @Override
  public synchronized JsonNode register(Book book, String inventory) {
    long id = nextCopy++;
    copies.put(id, new Copy(id, book.id(), inventory, null, null, null));
    return Api.JSON.createObjectNode();
  }

  @Override
  public synchronized JsonNode issue(Copy copy, Map<String, String> fields) {
    long id = nextEntry++;
    long readerId = Long.parseLong(fields.get("readerId"));
    var reader = readers.get(readerId);
    String ticket = Long.toString(readerId);
    String due = fields.get("dueOn");
    entries.put(
        id,
        new Entry(
            id,
            copy.bookId(),
            copy.inventory(),
            ticket,
            day(0),
            due,
            null,
            readerId,
            reader.fullName()));
    copies.put(
        copy.id(),
        new Copy(
            copy.id(),
            copy.bookId(),
            copy.inventory(),
            id,
            ticket,
            due,
            readerId,
            reader.fullName()));
    return Api.JSON.createObjectNode();
  }

  @Override
  public synchronized JsonNode receive(Copy copy) {
    var entry = entries.get(copy.loanId());
    entries.put(
        entry.id(),
        new Entry(
            entry.id(),
            entry.bookId(),
            entry.inventory(),
            entry.ticket(),
            entry.issuedOn(),
            entry.dueOn(),
            day(0),
            entry.readerId(),
            entry.readerName()));
    copies.put(copy.id(), new Copy(copy.id(), copy.bookId(), copy.inventory(), null, null, null));
    return Api.JSON.createObjectNode();
  }

  @Override
  public synchronized List<ReaderSummary> readers(String query) {
    simulateLoading(200);
    return readers.values().stream()
        .filter(reader -> !reader.archived())
        .filter(
            reader ->
                reader.fullName().toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))
                    || Long.toString(reader.id()).equals(query))
        .map(
            reader -> {
              var loans =
                  entries.values().stream()
                      .filter(entry -> Objects.equals(entry.readerId(), reader.id()))
                      .toList();
              return new ReaderSummary(
                  reader.id(),
                  reader.fullName(),
                  reader.birthDate(),
                  reader.registeredOn(),
                  loans.size(),
                  loans.stream().filter(entry -> entry.returnedOn() != null).count(),
                  loans.stream()
                      .filter(
                          entry ->
                              entry.returnedOn() == null
                                  ? entry.dueOn().compareTo(today.toString()) < 0
                                  : entry.returnedOn().compareTo(entry.dueOn()) > 0)
                      .count());
            })
        .toList();
  }

  @Override
  public synchronized Reader reader(long id) {
    return readers.get(id);
  }

  @Override
  public synchronized Reader registerReader(ReaderRegistration registration) {
    long id = nextReader++;
    var reader =
        new Reader(
            id,
            registration.fullName(),
            registration.birthDate(),
            registration.passportSeries(),
            registration.passportNumber(),
            registration.phone(),
            day(0));
    readers.put(id, reader);
    return reader;
  }

  @Override
  public synchronized Reader archiveReader(long id) {
    var before = readers.get(id);
    var reader =
        new Reader(
            before.id(),
            before.fullName(),
            before.birthDate(),
            before.passportSeries(),
            before.passportNumber(),
            before.phone(),
            before.registeredOn(),
            true);
    readers.put(id, reader);
    return reader;
  }

  @Override
  public synchronized Reader updateReader(long id, ReaderUpdate update) {
    var before = readers.get(id);
    if (before == null || before.archived()) throw new IllegalStateException("Нет билета");
    var edited =
        new Reader(
            id,
            update.fullName(),
            update.birthDate(),
            update.passportSeries(),
            update.passportNumber(),
            update.phone(),
            before.registeredOn(),
            false);
    readers.put(id, edited);
    return edited;
  }

  @Override
  public synchronized ReaderStatistics readerStatistics(long id, DateRangePicker.Range range) {
    var days = new ArrayList<ReaderDay>();
    for (var day = range.from(); !day.isAfter(range.to()); day = day.plusDays(1)) {
      String value = day.toString();
      long issued = 0, returned = 0, overdue = 0, due = 0;
      for (var entry : entries.values()) {
        if (!Objects.equals(entry.readerId(), id)) continue;
        if (value.equals(entry.issuedOn())) issued++;
        if (value.equals(entry.returnedOn())) returned++;
        if (day.equals(LocalDate.parse(entry.dueOn()).plusDays(1)) && !day.isAfter(today)) {
          due++;
          if (entry.returnedOn() == null || entry.returnedOn().compareTo(entry.dueOn()) > 0)
            overdue++;
        }
      }
      days.add(new ReaderDay(value, issued, returned, overdue, due));
    }
    return new ReaderStatistics(
        days,
        days.stream().mapToLong(ReaderDay::issued).sum(),
        days.stream().mapToLong(ReaderDay::returned).sum(),
        days.stream().mapToLong(ReaderDay::overdue).sum(),
        days.stream().mapToLong(ReaderDay::due).sum());
  }

  @Override
  public synchronized JsonNode archiveCopy(Copy copy) {
    if (!copies.get(copy.id()).free()) throw new IllegalStateException("Сначала возврат");
    copies.remove(copy.id());
    return Api.JSON.createObjectNode();
  }

  @Override
  public synchronized HistoryPage historyPage(
      long bookId,
      long readerId,
      String status,
      LocalDate from,
      LocalDate to,
      String query,
      int page,
      int size) {
    return historyPage(
        bookId,
        readerId,
        status,
        from == null ? null : new DateRangePicker.Range(from, to),
        query,
        page,
        size,
        List.of());
  }

  @Override
  public synchronized HistoryPage historyPage(
      long bookId,
      long readerId,
      String status,
      DateRangePicker.Range range,
      String query,
      int page,
      int size,
      List<HistorySort> sorting) {
    simulateLoading(240);
    if (historyUnavailable) throw new IllegalStateException("Test connection unavailable");
    var from = range == null ? null : range.from();
    var to = range == null ? null : range.to();
    java.util.Comparator<Entry> order = (a, b) -> 0;
    var collator = java.text.Collator.getInstance(java.util.Locale.forLanguageTag("ru"));
    for (var sort : sorting) {
      java.util.Comparator<Entry> comparator =
          switch (sort.field()) {
            case BOOK ->
                java.util.Comparator.comparing(e -> editionTitle(books, e.bookId()), collator);
            case INVENTORY ->
                java.util.Comparator.comparing(Entry::inventory, String.CASE_INSENSITIVE_ORDER);
            case READER ->
                java.util.Comparator.comparing(Entry::readerLabel, String.CASE_INSENSITIVE_ORDER);
            case ISSUED -> java.util.Comparator.comparing(Entry::issuedOn);
            case DUE -> java.util.Comparator.comparing(Entry::dueOn);
            case RETURNED ->
                java.util.Comparator.comparing(
                    Entry::returnedOn,
                    java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder()));
            case STATUS -> java.util.Comparator.comparing(Entry::state);
          };
      order = order.thenComparing(sort.ascending() ? comparator : comparator.reversed());
    }
    order = order.thenComparing(java.util.Comparator.comparingLong(Entry::id).reversed());
    var entries =
        history(bookId, readerId, status, 0).entries().stream()
            .filter(entry -> from == null || !LocalDate.parse(entry.issuedOn()).isBefore(from))
            .filter(entry -> to == null || !LocalDate.parse(entry.issuedOn()).isAfter(to))
            .filter(
                entry ->
                    UniversalSearch.matches(
                        query,
                        bookId == 0 ? editionTitle(books, entry.bookId()) : "",
                        entry.inventory(),
                        entry.readerLabel(),
                        entry.issuedOn(),
                        date(entry.issuedOn()),
                        entry.state()))
            .sorted(order)
            .toList();
    int number = Math.clamp(page, 1, Math.max(1, (entries.size() + size - 1) / size));
    return new HistoryPage(
        entries.stream().skip((long) (number - 1) * size).limit(size).toList(),
        Map.copyOf(books),
        entries.size(),
        number,
        size,
        "");
  }

  private static void simulateLoading(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
    }
  }
}
