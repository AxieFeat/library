package ru.library.catalog;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/books")
public class Books {
  public record Book(
      long id, String title, String author, String genre, boolean archived, long version) {}

  public record Details(
      @NotBlank @Size(max = 180) String title,
      @NotBlank @Size(max = 120) String author,
      @NotBlank @Size(max = 60) String genre) {}

  public record Edit(@NotNull @PositiveOrZero Long version, @Valid @NotNull Details details) {}

  private final JdbcClient db;

  public Books(JdbcClient db) {
    this.db = db;
  }

  @GetMapping
  public List<Book> list(
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "") String genre,
      @RequestParam(defaultValue = "false") boolean archived) {
    return db.sql(
            """
                select * from books where archived = :archive
                and (:genre = '' or lower(genre) = lower(:genre))
                and (strpos(lower(title), lower(:query)) > 0 or strpos(lower(author), lower(:query)) > 0)
                order by lower(title), id
                """)
        .param("archive", archived)
        .param("genre", genre.strip())
        .param("query", q.strip())
        .query(Book.class)
        .list();
  }

  @GetMapping("/{id}")
  public Book get(@PathVariable long id) {
    return db.sql("select * from books where id=?")
        .param(id)
        .query(Book.class)
        .optional()
        .orElseThrow(Books::missing);
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public Book create(@Valid @RequestBody Details input) {
    return db.sql("insert into books(title,author,genre) values(?,?,?) returning *")
        .params(input.title().strip(), input.author().strip(), input.genre().strip())
        .query(Book.class)
        .single();
  }

  @PutMapping("/{id}")
  public Book edit(@PathVariable long id, @Valid @RequestBody Edit input) {
    Details details = input.details();
    return db.sql(
            """
                update books set title=?, author=?, genre=?, version=version+1
                where id=? and version=? and not archived returning *
                """)
        .params(
            details.title().strip(),
            details.author().strip(),
            details.genre().strip(),
            id,
            input.version())
        .query(Book.class)
        .optional()
        .orElseThrow(() -> changed(id));
  }

  @PostMapping("/{id}/archive")
  public Book archive(@PathVariable long id, @RequestParam long version) {
    return db.sql(
            "update books set archived=true, version=version+1 where id=? and version=? and not archived returning *")
        .params(id, version)
        .query(Book.class)
        .optional()
        .orElseThrow(() -> changed(id));
  }

  private ResponseStatusException changed(long id) {
    get(id);
    return new ResponseStatusException(
        HttpStatus.CONFLICT, "Карточка изменилась или находится в архиве. Обновите список.");
  }

  private static ResponseStatusException missing() {
    return new ResponseStatusException(HttpStatus.NOT_FOUND, "Книга не найдена.");
  }
}
