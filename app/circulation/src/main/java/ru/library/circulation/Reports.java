package ru.library.circulation;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class Reports {
  public record BookStock(long bookId, long total, long available, LocalDate nearestDue) {}

  public record Stock(long total, long available, long overdue) {}

  public record Day(LocalDate day, long issued, long returned) {}

  public record PopularBook(long bookId, long issued) {}

  public record Statistics(Stock stock, List<Day> days, List<PopularBook> popular) {}

  public record Entry(
      long id,
      long bookId,
      String inventory,
      String ticket,
      LocalDate issuedOn,
      LocalDate dueOn,
      LocalDate returnedOn) {}

  public enum LoanStatus {
    ALL,
    OPEN,
    OVERDUE,
    RETURNED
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
                count(*) filter (where l.id is null) as available, min(l.due_on) as nearest_due
            from copies c left join loans l on c.id=l.copy_id and l.returned_on is null
            group by c.book_id order by c.book_id
            """)
        .query(BookStock.class)
        .list();
  }

  @GetMapping("/statistics")
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Statistics statistics(@RequestParam(defaultValue = "7") @Min(1) @Max(90) int days) {
    var stock =
        db.sql(
                """
            select count(*) as total, count(*) filter (where l.id is null) as available,
                count(*) filter (where l.due_on < current_date) as overdue
            from copies c left join loans l on c.id=l.copy_id and l.returned_on is null
            """)
            .query(Stock.class)
            .single();
    var trend =
        db.sql(
                """
            with issued as (
                select issued_on as day, count(*) as amount from loans
                where issued_on between current_date - :offset and current_date group by issued_on
            ), returned as (
                select returned_on as day, count(*) as amount from loans
                where returned_on between current_date - :offset and current_date group by returned_on
            )
            select current_date - calendar.ago as day,
                coalesce(issued.amount, 0) as issued, coalesce(returned.amount, 0) as returned
            from generate_series(:offset, 0, -1) as calendar(ago)
            left join issued on issued.day = current_date - calendar.ago
            left join returned on returned.day = current_date - calendar.ago
            order by day
            """)
            .param("offset", days - 1)
            .query(Day.class)
            .list();
    var popular =
        db.sql(
                """
            select c.book_id, count(*) as issued from loans l join copies c on c.id=l.copy_id
            where l.issued_on between current_date - :offset and current_date
            group by c.book_id order by issued desc, c.book_id limit 8
            """)
            .param("offset", days - 1)
            .query(PopularBook.class)
            .list();
    return new Statistics(stock, trend, popular);
  }

  @GetMapping("/history")
  public List<Entry> history(
      @RequestParam(required = false) @Positive Long bookId,
      @RequestParam(defaultValue = "ALL") LoanStatus status,
      @RequestParam(required = false) @Positive Long beforeId,
      @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
    return db.sql(
            """
            select l.id, c.book_id, c.inventory, l.ticket, l.issued_on, l.due_on, l.returned_on
            from loans l join copies c on c.id=l.copy_id
            where (:bookId is null or c.book_id = :bookId)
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
        .param("beforeId", beforeId, java.sql.Types.BIGINT)
        .param("status", status.name())
        .param("limit", limit)
        .query(Entry.class)
        .list();
  }
}
