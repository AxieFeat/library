package ru.library.circulation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class Circulation {
  public record Copy(
      long id,
      long bookId,
      String inventory,
      Long loanId,
      String ticket,
      LocalDate dueOn,
      Long readerId,
      String readerName) {}

  public record Loan(
      long id,
      long copyId,
      String ticket,
      LocalDate issuedOn,
      LocalDate dueOn,
      LocalDate returnedOn,
      Long readerId) {}

  public record Registration(@Positive long bookId, @NotBlank @Size(max = 32) String inventory) {}

  public record Issue(
      @Positive long copyId,
      @NotNull @Positive Long readerId,
      @NotNull @FutureOrPresent LocalDate dueOn) {}

  public record Summary(long total, long available) {}

  private final JdbcClient db;
  private final CatalogLookup catalog;

  public Circulation(JdbcClient db, CatalogLookup catalog) {
    this.db = db;
    this.catalog = catalog;
  }

  @GetMapping("/stock")
  public Summary stock() {
    return db.sql(
            """
                select count(*) as total, count(*) filter (where l.id is null) as available from copies c
                left join loans l on c.id=l.copy_id and l.returned_on is null
                where not c.archived
                """)
        .query(Summary.class)
        .single();
  }

  @GetMapping("/copies")
  public List<Copy> copies(@RequestParam long bookId) {
    return db.sql(
            """
                select c.id,c.book_id,c.inventory,l.id as loan_id,l.ticket,l.due_on,
                       l.reader_id,r.full_name as reader_name from copies c
                left join loans l on c.id=l.copy_id and l.returned_on is null
                left join readers r on r.id=l.reader_id
                where c.book_id=? and not c.archived order by c.inventory,c.id
                """)
        .param(bookId)
        .query(Copy.class)
        .list();
  }

  @PostMapping("/copies")
  @ResponseStatus(HttpStatus.CREATED)
  public Copy register(@Valid @RequestBody Registration input) {
    catalog.requireActive(input.bookId());
    String code = input.inventory().strip().toUpperCase(Locale.ROOT);
    if (code.length() > 32)
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "Инвентарный номер после приведения к верхнему регистру превышает 32 знака.");
    long id =
        db.sql("insert into copies(book_id,inventory) values(?,?) returning id")
            .params(input.bookId(), code)
            .query(Long.class)
            .single();
    return new Copy(id, input.bookId(), code, null, null, null, null, null);
  }

  @GetMapping("/loans")
  public List<Loan> history(@RequestParam long copyId) {
    return db.sql("select * from loans where copy_id=? order by id desc")
        .param(copyId)
        .query(Loan.class)
        .list();
  }

  @DeleteMapping("/copies/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @Transactional
  public void archiveCopy(@PathVariable @Positive long id) {
    if (db.sql("select id from copies where id=? and not archived for update")
        .param(id)
        .query(Long.class)
        .optional()
        .isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Экземпляр не найден.");
    if (db.sql("select exists(select 1 from loans where copy_id=? and returned_on is null)")
        .param(id)
        .query(Boolean.class)
        .single())
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Сначала примите возврат экземпляра.");
    db.sql("update copies set archived=true where id=?").param(id).update();
  }

  @PostMapping("/loans")
  @ResponseStatus(HttpStatus.CREATED)
  @Transactional
  public Loan issue(@Valid @RequestBody Issue input) {
    if (db.sql("select id from readers where id=? and not archived for share")
        .param(input.readerId())
        .query(Long.class)
        .optional()
        .isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Читатель не найден.");
    long bookId =
        db.sql("select book_id from copies where id=? and not archived for update")
            .param(input.copyId())
            .query(Long.class)
            .optional()
            .orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Экземпляр не найден."));
    catalog.requireActive(bookId);
    return db.sql(
            """
                insert into loans(copy_id,ticket,due_on,reader_id) values(?,?,?,?)
                on conflict (copy_id) where returned_on is null do nothing returning *
                """)
        .params(input.copyId(), Long.toString(input.readerId()), input.dueOn(), input.readerId())
        .query(Loan.class)
        .optional()
        .orElseThrow(
            () -> new ResponseStatusException(HttpStatus.CONFLICT, "Экземпляр уже выдан."));
  }

  @PostMapping("/loans/{id}/return")
  @Transactional
  public Loan receive(@PathVariable long id) {
    var result =
        db.sql(
                "update loans set returned_on=current_date, returned_at=now() where id=? and returned_on is null returning *")
            .param(id)
            .query(Loan.class)
            .optional();
    if (result.isPresent()) return result.get();
    boolean exists =
        db.sql("select exists(select 1 from loans where id=?)")
            .param(id)
            .query(Boolean.class)
            .single();
    throw new ResponseStatusException(
        exists ? HttpStatus.CONFLICT : HttpStatus.NOT_FOUND,
        exists ? "Возврат уже зарегистрирован." : "Выдача не найдена.");
  }
}
