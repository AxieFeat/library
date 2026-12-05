package ru.library.circulation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class Reports {
  public record BookStock(long bookId, long total, long available, LocalDate nearestDue) {}

  public record Stock(long total, long available, long overdue) {}

  public record Day(LocalDateTime day, long issued, long returned, boolean hourly) {}

  public record PopularBook(long bookId, long issued) {}

  public record Statistics(Stock stock, List<Day> days, List<PopularBook> popular, long untimed) {}

  public record ReaderDay(LocalDate day, long issued, long returned, long overdue, long due) {}

  public record ReaderStatistics(
      List<ReaderDay> days, long issued, long returned, long overdue, long due) {}

  @GetMapping("/readers/{id}/statistics")
  @Transactional(readOnly = true)
  public ReaderStatistics readerStatistics(
      @org.springframework.web.bind.annotation.PathVariable @Positive long id,
      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime fromTime,
      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime toTime,
      @RequestParam(required = false) String zone) {
    String timezone = zone(zone);
    if (fromTime.isAfter(toTime)
        || toTime.toLocalDate().isAfter(LocalDate.now(ZoneId.of(timezone)))
        || fromTime.toLocalDate().plusDays(365).isBefore(toTime.toLocalDate()))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректный диапазон дат.");
    var days =
        db.sql(
                """
        with reader_loans as (
          select * from loans where reader_id=:id
        ), events as (
          select v.kind, coalesce(v.event_at at time zone :zone, v.event_date::timestamp)::date as day
          from reader_loans l cross join lateral (values
            ('issued', l.issued_at, l.issued_on), ('returned', l.returned_at, l.returned_on)
          ) v(kind, event_at, event_date)
          where (v.event_at is not null and v.event_at at time zone :zone >= :start
            and v.event_at at time zone :zone < :end)
            or (v.event_at is null and v.event_date between :fullFrom and :fullTo)
          union all
          select v.kind, l.due_on + 1
          from reader_loans l cross join lateral (values
            ('due', true), ('overdue', l.returned_on is null or l.returned_on > l.due_on)
          ) v(kind, included)
          where v.included and (l.due_on + 1)::timestamp >= :start
            and (l.due_on + 1)::timestamp < :end
            and l.due_on < (now() at time zone :zone)::date
        ), totals as (
          select day, count(*) filter (where kind='issued') as issued,
            count(*) filter (where kind='returned') as returned,
            count(*) filter (where kind='overdue') as overdue,
            count(*) filter (where kind='due') as due
          from events group by day
        )
        select calendar.day::date as day, coalesce(t.issued,0) as issued,
          coalesce(t.returned,0) as returned, coalesce(t.overdue,0) as overdue,
          coalesce(t.due,0) as due
        from generate_series(cast(:fromDate as timestamp), cast(:toDate as timestamp),
          interval '1 day') calendar(day)
        left join totals t on t.day=calendar.day::date order by calendar.day
        """)
            .param("id", id)
            .param("zone", timezone)
            .param("start", fromTime)
            .param("end", toTime.plusMinutes(1))
            .param("fullFrom", fullFrom(fromTime))
            .param("fullTo", fullTo(toTime))
            .param("fromDate", fromTime.toLocalDate())
            .param("toDate", toTime.toLocalDate())
            .query(ReaderDay.class)
            .list();
    return new ReaderStatistics(
        days,
        days.stream().mapToLong(ReaderDay::issued).sum(),
        days.stream().mapToLong(ReaderDay::returned).sum(),
        days.stream().mapToLong(ReaderDay::overdue).sum(),
        days.stream().mapToLong(ReaderDay::due).sum());
  }

  public record Entry(
      long id,
      long bookId,
      String inventory,
      String ticket,
      LocalDate issuedOn,
      LocalDate dueOn,
      LocalDate returnedOn,
      Long readerId,
      String readerName) {}

  public enum LoanStatus {
    ALL,
    OPEN,
    OVERDUE,
    RETURNED
  }

  public enum HistoryField {
    BOOK,
    INVENTORY,
    READER,
    ISSUED,
    DUE,
    RETURNED,
    STATUS
  }

  public record HistorySort(@NotNull HistoryField field, boolean ascending) {}

  public record HistoryQuery(
      Long bookId,
      Long readerId,
      @NotNull LoanStatus status,
      LocalDate from,
      LocalDate to,
      LocalDateTime fromTime,
      LocalDateTime toTime,
      String zone,
      @NotNull @Size(max = 240) String q,
      @NotNull List<Long> bookIds,
      @Min(1) int page,
      @Min(1) @Max(100) int size,
      @Size(max = 7) List<@NotNull @Valid HistorySort> sorting,
      List<@NotNull @Positive Long> bookOrder) {}

  public record HistoryPage(List<Entry> entries, long total, int page, int size) {}

  @PostMapping("/history/page")
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public HistoryPage paged(@Valid @RequestBody HistoryQuery query) {
    if ((query.from() == null) != (query.to() == null)
        || (query.from() != null && query.from().isAfter(query.to()))
        || (query.fromTime() == null) != (query.toTime() == null)
        || (query.fromTime() != null && query.fromTime().isAfter(query.toTime())))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректный диапазон дат.");
    String joins =
        """
        from loans l join copies c on c.id=l.copy_id
        left join readers r on r.id=l.reader_id
        """;
    String conditions =
        """
        where (:bookId is null or c.book_id=:bookId)
          and (:readerId is null or l.reader_id=:readerId)
          and (:fromDate is null or l.issued_on >= :fromDate)
          and (:toDate is null or l.issued_on <= :toDate)
          and (cast(:fromTime as timestamp) is null or
              (l.issued_at is not null and l.issued_at at time zone :zone >= cast(:fromTime as timestamp)
                  and l.issued_at at time zone :zone < cast(:toTime as timestamp))
              or (l.issued_at is null and l.issued_on between :fullFrom and :fullTo))
          and (:q = '' or c.book_id in (:bookIds) or
              not exists (
                  select 1 from regexp_split_to_table(lower(:q), '[[:space:]]+') as word(token)
                  where word.token <> '' and strpos(replace(lower(concat_ws(' ',c.inventory,l.ticket,r.full_name,
                    l.issued_on::text,l.due_on::text,l.returned_on::text,
                    to_char(l.issued_on,'DD.MM.YYYY'),to_char(l.due_on,'DD.MM.YYYY'),
                    to_char(l.returned_on,'DD.MM.YYYY'), case when l.returned_on is not null then 'Возвращён'
                    when l.due_on < current_date then 'Просрочен' else 'На руках' end)), 'ё', 'е'), replace(word.token, 'ё', 'е'))=0
              ))
          and case :status when 'OPEN' then l.returned_on is null
            when 'OVERDUE' then l.returned_on is null and l.due_on < current_date
            when 'RETURNED' then l.returned_on is not null else true end
        """;
    var count =
        bindHistory(db.sql("select count(*) " + joins + conditions), query)
            .query(Long.class)
            .single();
    int last =
        Math.max(1, (int) Math.min(Integer.MAX_VALUE, (count + query.size() - 1) / query.size()));
    int page = Math.min(query.page(), last);
    var sorting = query.sorting() == null ? List.<HistorySort>of() : query.sorting();
    boolean byBook = sorting.stream().anyMatch(sort -> sort.field() == HistoryField.BOOK);
    String bookJoin =
        byBook
            ? "left join unnest(cast(:bookOrder as bigint[])) with ordinality "
                + "as book_rank(book_id, rank) on book_rank.book_id = c.book_id\n"
            : "";
    var statement =
        bindHistory(
                db.sql(
                    """
        select l.id, c.book_id, c.inventory, l.ticket, l.issued_on, l.due_on, l.returned_on,
               l.reader_id, r.full_name as reader_name
        """
                        + joins
                        + bookJoin
                        + conditions
                        + " order by "
                        + historyOrder(sorting)
                        + " limit :size offset :offset"),
                query)
            .param("size", query.size())
            .param("offset", (long) (page - 1) * query.size());
    if (byBook) {
      var ids = query.bookOrder() == null ? List.<Long>of() : query.bookOrder();
      statement.param(
          "bookOrder",
          ids.stream()
              .distinct()
              .map(String::valueOf)
              .collect(java.util.stream.Collectors.joining(",", "{", "}")));
    }
    var items = statement.query(Entry.class).list();
    return new HistoryPage(items, count, page, query.size());
  }

  private static String historyOrder(List<HistorySort> sorting) {
    var order = new java.util.ArrayList<String>();
    for (var sort : sorting) {
      String direction = sort.ascending() ? " asc" : " desc";
      // Only fixed SQL expressions from the enum are interpolated.
      String expression =
          switch (sort.field()) {
            case BOOK -> "book_rank.rank";
            case INVENTORY -> "lower(c.inventory)";
            case READER -> "lower(coalesce(r.full_name || ' · № ' || l.reader_id, l.ticket))";
            case ISSUED -> "l.issued_on";
            case DUE -> "l.due_on";
            case RETURNED -> "l.returned_on";
            case STATUS ->
                "case when l.returned_on is not null then 0 "
                    + "when l.due_on < current_date then 2 else 1 end";
          };
      order.add(
          expression
              + direction
              + (sort.field() == HistoryField.BOOK
                  ? " nulls last"
                  : sort.ascending() ? " nulls first" : " nulls last"));
      if (sort.field() == HistoryField.BOOK) order.add("c.book_id" + direction);
    }
    order.add("l.id desc");
    return String.join(", ", order);
  }

  private static JdbcClient.StatementSpec bindHistory(
      JdbcClient.StatementSpec statement, HistoryQuery query) {
    return statement
        .param("bookId", query.bookId(), java.sql.Types.BIGINT)
        .param("readerId", query.readerId(), java.sql.Types.BIGINT)
        .param("fromDate", query.from(), java.sql.Types.DATE)
        .param("toDate", query.to(), java.sql.Types.DATE)
        .param("fromTime", query.fromTime(), java.sql.Types.TIMESTAMP)
        .param(
            "toTime",
            query.toTime() == null ? null : query.toTime().plusMinutes(1),
            java.sql.Types.TIMESTAMP)
        .param("zone", zone(query.zone()))
        .param(
            "fullFrom",
            query.fromTime() == null ? null : fullFrom(query.fromTime()),
            java.sql.Types.DATE)
        .param(
            "fullTo", query.toTime() == null ? null : fullTo(query.toTime()), java.sql.Types.DATE)
        .param("q", query.q().strip())
        .param("bookIds", query.bookIds().isEmpty() ? List.of(-1L) : query.bookIds())
        .param("status", query.status().name());
  }

  private final JdbcClient db;

  public Reports(JdbcClient db) {
    this.db = db;
  }

  @GetMapping("/stock/by-book")
  public List<BookStock> byBook() {
    return db.sql(
            """
            select c.book_id, count(*) as total,
                count(*) filter (where l.id is null) as available,
                min(l.due_on) as nearest_due
            from copies c left join loans l on c.id=l.copy_id and l.returned_on is null
            where not c.archived
            group by c.book_id order by c.book_id
            """)
        .query(BookStock.class)
        .list();
  }

  @GetMapping("/statistics")
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Statistics statistics(
      @RequestParam(defaultValue = "7") @Min(1) @Max(90) int days,
      @RequestParam(required = false) LocalDate from,
      @RequestParam(required = false) LocalDate to,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
          LocalDateTime fromTime,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
          LocalDateTime toTime,
      @RequestParam(required = false) String zone,
      @RequestParam(defaultValue = "true") boolean includePopular) {
    if ((from == null) != (to == null))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите обе даты.");
    if ((fromTime == null) != (toTime == null))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите обе границы периода.");
    String timezone = zone(zone);
    if (fromTime != null) {
      from = fromTime.toLocalDate();
      to = toTime.toLocalDate();
    } else if (from == null) {
      to = LocalDate.now();
      from = to.minusDays(days - 1);
    }
    boolean precise = fromTime != null;
    if (fromTime == null) {
      fromTime = from.atStartOfDay();
      toTime = to.atTime(23, 59);
    }
    if (fromTime.isAfter(toTime)
        || to.isAfter(LocalDate.now(ZoneId.of(timezone)))
        || from.plusDays(365).isBefore(to))
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Некорректный диапазон дат (до 366 дней).");
    var stock =
        db.sql(
                """
            select count(*) as total, count(*) filter (where l.id is null) as available,
                count(*) filter (where l.due_on < current_date) as overdue
            from copies c left join loans l on c.id=l.copy_id and l.returned_on is null
            where not c.archived
            """)
            .query(Stock.class)
            .single();
    boolean hourly =
        precise && java.time.Duration.between(fromTime, toTime).toMinutes() <= 7 * 24 * 60;
    var trend =
        db.sql(
                """
            with events as (
                select v.kind, date_trunc(:unit, coalesce(v.event_at at time zone :zone, v.event_date::timestamp)) as bucket
                from loans l cross join lateral (values
                    ('issued', l.issued_at, l.issued_on), ('returned', l.returned_at, l.returned_on)
                ) v(kind, event_at, event_date)
                where (v.event_at is not null and v.event_at at time zone :zone >= :start
                    and v.event_at at time zone :zone < :end)
                  or (not :hourly and v.event_at is null and v.event_date between :fullFrom and :fullTo)
            ), totals as (
                select bucket, count(*) filter (where kind='issued') as issued,
                    count(*) filter (where kind='returned') as returned from events group by bucket
            )
            select calendar.day, coalesce(totals.issued, 0) as issued,
                coalesce(totals.returned, 0) as returned, :hourly as hourly
            from generate_series(date_trunc(:unit, cast(:start as timestamp)),
                date_trunc(:unit, cast(:last as timestamp)),
                case when :hourly then interval '1 hour' else interval '1 day' end) calendar(day)
            left join totals on totals.bucket=calendar.day order by calendar.day
            """)
            .param("unit", hourly ? "hour" : "day")
            .param("zone", timezone)
            .param("start", fromTime)
            .param("end", toTime.plusMinutes(1))
            .param("last", toTime)
            .param("hourly", hourly)
            .param("fullFrom", fullFrom(fromTime))
            .param("fullTo", fullTo(toTime))
            .query(Day.class)
            .list();
    var popular =
        includePopular
            ? db.sql(
                    """
            select c.book_id, count(*) as issued from loans l join copies c on c.id=l.copy_id
            where (l.issued_at is not null and l.issued_at at time zone :zone >= :start
              and l.issued_at at time zone :zone < :end)
              or (l.issued_at is null and l.issued_on between :from and :to)
            group by c.book_id order by issued desc, c.book_id
            """)
                .param("zone", timezone)
                .param("start", fromTime)
                .param("end", toTime.plusMinutes(1))
                .param("from", fullFrom(fromTime))
                .param("to", fullTo(toTime))
                .query(PopularBook.class)
                .list()
            : List.<PopularBook>of();
    long untimed =
        hourly
            ? db.sql(
                    """
        select count(*) filter (where issued_at is null and issued_on between :from and :to)
             + count(*) filter (where returned_at is null and returned_on between :from and :to)
        from loans
        """)
                .param("from", from)
                .param("to", to)
                .query(Long.class)
                .single()
            : 0;
    return new Statistics(stock, trend, popular, untimed);
  }

  private static String zone(String value) {
    try {
      return value == null ? ZoneId.systemDefault().getId() : ZoneId.of(value).getId();
    } catch (RuntimeException invalid) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректный часовой пояс.");
    }
  }

  private static LocalDate fullFrom(LocalDateTime value) {
    return value.toLocalTime().equals(LocalTime.MIDNIGHT)
        ? value.toLocalDate()
        : value.toLocalDate().plusDays(1);
  }

  private static LocalDate fullTo(LocalDateTime value) {
    return value.toLocalTime().compareTo(LocalTime.of(23, 59)) >= 0
        ? value.toLocalDate()
        : value.toLocalDate().minusDays(1);
  }

  @GetMapping("/history")
  public List<Entry> history(
      @RequestParam(required = false) @Positive Long bookId,
      @RequestParam(required = false) @Positive Long readerId,
      @RequestParam(defaultValue = "ALL") LoanStatus status,
      @RequestParam(required = false) @Positive Long beforeId,
      @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
    return db.sql(
            """
            select l.id, c.book_id, c.inventory, l.ticket, l.issued_on, l.due_on, l.returned_on,
                   l.reader_id, r.full_name as reader_name
            from loans l join copies c on c.id=l.copy_id
            left join readers r on r.id=l.reader_id
            where (:bookId is null or c.book_id = :bookId)
                and (:readerId is null or l.reader_id = :readerId)
                and (:beforeId is null or l.id < :beforeId)
                and case :status
                    when 'OPEN' then l.returned_on is null
                    when 'OVERDUE' then l.returned_on is null and l.due_on < current_date
                    when 'RETURNED' then l.returned_on is not null
                    else true
                end
            order by l.id desc limit :limit
            """)
        .param("bookId", bookId, java.sql.Types.BIGINT)
        .param("readerId", readerId, java.sql.Types.BIGINT)
        .param("beforeId", beforeId, java.sql.Types.BIGINT)
        .param("status", status.name())
        .param("limit", limit)
        .query(Entry.class)
        .list();
  }
}
