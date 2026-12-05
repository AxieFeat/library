package ru.library.circulation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/readers")
public class Readers {
  public record Reader(
      long id,
      String fullName,
      LocalDate birthDate,
      String passportSeries,
      String passportNumber,
      String phone,
      LocalDate registeredOn,
      boolean archived) {}

  public record Summary(
      long id,
      String fullName,
      LocalDate birthDate,
      LocalDate registeredOn,
      long issued,
      long returned,
      long overdue) {}

  public record Registration(
      @NotBlank @Size(max = 180) String fullName,
      @NotNull @Past LocalDate birthDate,
      @NotBlank @Pattern(regexp = "[0-9]{4}") String passportSeries,
      @NotBlank @Pattern(regexp = "[0-9]{6}") String passportNumber,
      @NotBlank @Size(max = 30) String phone) {}

  public record Update(
      @NotBlank @Size(max = 180) String fullName,
      @NotNull @Past LocalDate birthDate,
      @NotBlank @Pattern(regexp = "[0-9]{4}") String passportSeries,
      @NotBlank @Pattern(regexp = "[0-9]{6}") String passportNumber,
      @NotBlank @Size(max = 30) String phone) {}

  private final JdbcClient db;

  public Readers(JdbcClient db) {
    this.db = db;
  }

  @GetMapping
  public List<Summary> search(
      @RequestParam(defaultValue = "") @Size(max = 180) String q,
      @RequestParam(defaultValue = "100") @Min(1) @Max(200) int limit,
      @RequestParam(required = false) @Positive Long afterId) {
    return db.sql(
            """
        select r.id, r.full_name, r.birth_date, r.registered_on,
          stats.issued, stats.returned, stats.overdue
        from readers r
        cross join lateral (
          select count(*) as issued,
            count(*) filter (where l.returned_on is not null) as returned,
            count(*) filter (where l.returned_on > l.due_on
              or (l.returned_on is null and l.due_on < current_date)) as overdue
          from loans l where l.reader_id=r.id
        ) stats
        where not r.archived and (:afterId is null or r.id > :afterId)
          and (r.id::text = :query or not exists (
            select 1 from regexp_split_to_table(lower(:query), '[[:space:]]+') as word(token)
            where word.token <> '' and strpos(lower(r.full_name), word.token) = 0
          ))
        order by r.id limit :limit
        """)
        .param("query", q.strip())
        .param("afterId", afterId, java.sql.Types.BIGINT)
        .param("limit", limit)
        .query(Summary.class)
        .list();
  }

  @GetMapping("/{id}")
  public Reader get(@PathVariable @Positive long id) {
    return db.sql("select * from readers where id=?")
        .param(id)
        .query(Reader.class)
        .optional()
        .orElseThrow(
            () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Читатель не найден."));
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public Reader register(@Valid @RequestBody Registration input) {
    String phone = normalizePhone(input.phone());
    String fullName = input.fullName().strip().replaceAll("\\s+", " ");
    return db.sql(
            """
        insert into readers(full_name, birth_date, passport_series, passport_number, phone)
        values(?,?,?,?,?)
        on conflict (passport_series, passport_number) do nothing returning *
        """)
        .params(fullName, input.birthDate(), input.passportSeries(), input.passportNumber(), phone)
        .query(Reader.class)
        .optional()
        .orElseThrow(
            () ->
                new ResponseStatusException(
                    HttpStatus.CONFLICT, "Читатель с таким паспортом уже зарегистрирован."));
  }

  @DeleteMapping("/{id}")
  public Reader archive(@PathVariable @Positive long id) {
    return db.sql("update readers set archived=true where id=? and not archived returning *")
        .param(id)
        .query(Reader.class)
        .optional()
        .orElseThrow(
            () ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Действующий билет не найден."));
  }

  @PutMapping("/{id}")
  public Reader update(@PathVariable @Positive long id, @Valid @RequestBody Update input) {
    try {
      return db.sql(
              """
          update readers set full_name=?, birth_date=?, passport_series=?, passport_number=?, phone=?
          where id=? and not archived returning *
          """)
          .params(
              input.fullName().strip().replaceAll("\\s+", " "),
              input.birthDate(),
              input.passportSeries(),
              input.passportNumber(),
              normalizePhone(input.phone()),
              id)
          .query(Reader.class)
          .optional()
          .orElseThrow(
              () ->
                  new ResponseStatusException(
                      HttpStatus.NOT_FOUND, "Действующий билет не найден."));
    } catch (org.springframework.dao.DuplicateKeyException duplicate) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Читатель с таким паспортом уже зарегистрирован.");
    }
  }

  static String normalizePhone(String value) {
    if (!value.matches("[+0-9() .-]+"))
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Укажите российский номер телефона.");
    String digits = value.replaceAll("[^0-9]", "");
    if (digits.length() == 10) return "+7" + digits;
    if (digits.length() == 11 && (digits.startsWith("7") || digits.startsWith("8")))
      return "+7" + digits.substring(1);
    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите российский номер телефона.");
  }
}
