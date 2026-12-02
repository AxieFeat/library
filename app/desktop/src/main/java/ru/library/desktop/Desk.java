package ru.library.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.*;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;

public class Desk extends Application {
  private final Api catalog =
      new Api(System.getenv().getOrDefault("CATALOG_URL", "http://127.0.0.1:8081"));
  private final Api circulation =
      new Api(System.getenv().getOrDefault("CIRCULATION_URL", "http://127.0.0.1:8082"));
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private final TextField search = new TextField(), genre = new TextField();
  private final CheckBox archive = new CheckBox("Архив");
  private final Label count = label("—", "metric"),
      total = label("Экземпляров в фонде: —", "muted");
  private final Label status = label("Подключение…", "state"), note = label("", "muted");
  private final Label selection = label("Выберите книгу", "section"), author = label("", "muted");
  private final ProgressBar occupancy = new ProgressBar(0);
  private final ListView<JsonNode> books = new ListView<>(),
      copies = new ListView<>(),
      history = new ListView<>();
  private final GridPane grid = new GridPane();
  private final ColumnConstraints left = new ColumnConstraints(), right = new ColumnConstraints();
  private Stage stage;
  private VBox catalogColumn, circulationColumn;
  private Button edit, remove, register, issue, receive;
  private boolean applying;

  @Override
  public void start(Stage window) {
    stage = window;
    var heading = label("Библиотека", "brand");
    Region space = new Region();
    HBox.setHgrow(space, Priority.ALWAYS);
    status.setId("status");
    var header = new HBox(12, heading, space, status);
    header.getStyleClass().add("header");
    header.setAlignment(Pos.CENTER_LEFT);

    count.setId("available");
    occupancy.setMaxWidth(Double.MAX_VALUE);
    var metric = card(label("Доступно для выдачи", "section"), count, occupancy, total);
    search.setPromptText("Название или автор");
    search.setId("query");
    genre.setPromptText("Жанр");
    genre.setPrefColumnCount(9);
    genre.setId("genreFilter");
    archive.setId("archiveFilter");
    var apply = button("Найти", "search", this::reload);
    search.setOnAction(e -> reload());
    genre.setOnAction(e -> reload());
    archive.setOnAction(e -> reload());
    var filters = new HBox(8, search, genre, apply);
    HBox.setHgrow(search, Priority.ALWAYS);
    var add = button("Новая книга", "newBook", () -> bookForm(false));
    add.getStyleClass().add("primary");
    edit = button("Изменить", "editBook", () -> bookForm(true));
    remove = button("В архив", "archiveBook", this::archiveBook);
    setupList(
        books,
        "books",
        "Книг по этим условиям нет",
        235,
        b -> b.path("title").asText(),
        b -> b.path("author").asText() + "   ·   " + b.path("genre").asText());
    catalogColumn =
        new VBox(
            16,
            metric,
            card(label("Каталог", "section"), filters, archive, books, actions(add, edit, remove)));

    setupList(
        copies,
        "copies",
        "У книги пока нет экземпляров",
        155,
        c -> c.path("inventory").asText(),
        c -> free(c) ? "Доступен" : "Выдан · до " + c.path("dueOn").asText());
    register = button("Добавить экземпляр", "newCopy", this::copyForm);
    issue = button("Выдать", "issue", this::loanForm);
    issue.getStyleClass().add("primary");
    receive = button("Принять возврат", "receive", this::returnLoan);
    setupList(
        history,
        "history",
        "Выдач этого экземпляра пока нет",
        145,
        l -> "Билет " + l.path("ticket").asText() + "   ·   " + l.path("issuedOn").asText(),
        l ->
            l.path("returnedOn").isNull()
                ? "На руках · до " + l.path("dueOn").asText()
                : "Возвращён " + l.path("returnedOn").asText());
    circulationColumn =
        new VBox(
            16,
            card(
                selection,
                author,
                label("Экземпляры", "link"),
                copies,
                actions(register, issue, receive)),
            card(label("История экземпляра", "section"), history));
    grid.setPadding(new Insets(0, 24, 24, 24));
    grid.setHgap(16);
    grid.setVgap(16);
    grid.getColumnConstraints().addAll(left, right);
    var retry = button("Обновить", "retry", this::reload);
    note.setWrapText(true);
    var strip = new HBox(10, retry, note);
    strip.setAlignment(Pos.CENTER_LEFT);
    strip.setPadding(new Insets(10, 24, 10, 24));
    var page = new VBox(strip, grid);
    var scroll = new ScrollPane(page);
    scroll.setFitToWidth(true);
    scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    var root = new BorderPane(scroll, header, null, null, null);
    var scene = new Scene(root, 1100, 760);
    scene
        .getStylesheets()
        .add(Objects.requireNonNull(getClass().getResource("/desk.css")).toExternalForm());
    window.setTitle("Библиотека · Рабочее место библиотекаря");
    window.setMinWidth(500);
    window.setMinHeight(480);
    window.setScene(scene);
    scene.widthProperty().addListener((o, a, b) -> layout(b.doubleValue()));
    layout(scene.getWidth());
    books
        .getSelectionModel()
        .selectedItemProperty()
        .addListener(
            (o, a, b) -> {
              if (!applying && b != null) load(id(b), 0);
            });
    copies
        .getSelectionModel()
        .selectedItemProperty()
        .addListener(
            (o, a, b) -> {
              if (!applying && b != null) load(selectedBook(), id(b));
            });
    window.show();
    reload();
  }

  private void layout(double width) {
    grid.getChildren().clear();
    boolean wide = width >= 920;
    left.setPercentWidth(wide ? 55 : 100);
    right.setPercentWidth(wide ? 45 : 0);
    grid.add(catalogColumn, 0, 0);
    grid.add(circulationColumn, wide ? 1 : 0, wide ? 0 : 1);
  }

  private record View(
      JsonNode books,
      JsonNode book,
      JsonNode copies,
      JsonNode copy,
      JsonNode history,
      JsonNode stock) {}

  private void reload() {
    load(selectedBook(), id(copies.getSelectionModel().getSelectedItem()));
  }

  private void load(long bookId, long copyId) {
    String path =
        "/books?q="
            + Api.encode(search.getText())
            + "&genre="
            + Api.encode(genre.getText())
            + "&archived="
            + archive.isSelected();
    run(
        () -> {
          var list = catalog.get(path);
          var book = choose(list, bookId);
          var inventory =
              book == null
                  ? Api.JSON.createArrayNode()
                  : circulation.get("/copies?bookId=" + id(book));
          var copy = choose(inventory, copyId);
          var events =
              copy == null
                  ? Api.JSON.createArrayNode()
                  : circulation.get("/loans?copyId=" + id(copy));
          return new View(list, book, inventory, copy, events, circulation.get("/stock"));
        },
        this::show);
  }

  private void show(View view) {
    applying = true;
    try {
      fill(books, view.books(), view.book());
      fill(copies, view.copies(), view.copy());
      fill(history, view.history(), null);
      JsonNode book = view.book(), copy = view.copy();
      boolean active = book != null && !book.path("archived").asBoolean();
      selection.setText(book == null ? "Выберите книгу" : book.path("title").asText());
      selection.setWrapText(true);
      author.setText(
          book == null
              ? ""
              : book.path("author").asText() + "   ·   " + book.path("genre").asText());
      edit.setDisable(!active);
      remove.setDisable(!active);
      register.setDisable(!active);
      issue.setDisable(copy == null || !free(copy));
      receive.setDisable(copy == null || free(copy));
      long available = view.stock().path("available").asLong(),
          all = view.stock().path("total").asLong();
      count.setText(Long.toString(available));
      total.setText("Экземпляров в фонде: " + all);
      occupancy.setProgress(all == 0 ? 0 : (double) available / all);
      note.setText("Книг в выборке: " + view.books().size());
      status.setText("●  На связи");
      status.getStyleClass().setAll("label", "state");
    } finally {
      applying = false;
    }
  }

  private void bookForm(boolean editing) {
    var book = books.getSelectionModel().getSelectedItem();
    var labels = new LinkedHashMap<String, String>();
    labels.put("title", "Название");
    labels.put("author", "Автор");
    labels.put("genre", "Жанр");
    Map<String, String> initial = new HashMap<>();
    if (editing) labels.keySet().forEach(k -> initial.put(k, book.path(k).asText()));
    Forms.fields(
            stage,
            editing ? "Изменить карточку" : "Новая книга",
            "Сохранить",
            labels,
            initial,
            Map.of("title", 180, "author", 120, "genre", 60),
            false)
        .ifPresent(
            details ->
                run(
                    () ->
                        editing
                            ? catalog.request(
                                "PUT",
                                "/books/" + id(book),
                                Map.of(
                                    "version", book.path("version").asLong(), "details", details))
                            : catalog.request("POST", "/books", details),
                    saved -> {
                      archive.setSelected(false);
                      search.clear();
                      genre.clear();
                      load(id(saved), 0);
                    }));
  }

  private void archiveBook() {
    var book = books.getSelectionModel().getSelectedItem();
    if (confirm(
        "Переместить в архив?",
        book.path("title").asText() + "\nЭкземпляры и история выдач сохранятся."))
      run(
          () ->
              catalog.request(
                  "POST",
                  "/books/" + id(book) + "/archive?version=" + book.path("version").asLong(),
                  null),
          result -> reload());
  }

  private void copyForm() {
    long bookId = selectedBook();
    Forms.fields(
            stage,
            "Добавить экземпляр",
            "Добавить",
            Map.of("inventory", "Инвентарный номер"),
            Map.of(),
            Map.of("inventory", 32),
            false)
        .ifPresent(
            values ->
                run(
                    () ->
                        circulation.request(
                            "POST",
                            "/copies",
                            Map.of("bookId", bookId, "inventory", values.get("inventory"))),
                    result -> load(bookId, id(result))));
  }

  private void loanForm() {
    long bookId = selectedBook(), copyId = id(copies.getSelectionModel().getSelectedItem());
    Forms.fields(
            stage,
            "Выдача экземпляра",
            "Выдать",
            Map.of("ticket", "Номер билета"),
            Map.of(),
            Map.of("ticket", 32),
            true)
        .ifPresent(
            values ->
                run(
                    () ->
                        circulation.request(
                            "POST",
                            "/loans",
                            Map.of(
                                "copyId",
                                copyId,
                                "ticket",
                                values.get("ticket"),
                                "dueOn",
                                values.get("dueOn"))),
                    result -> load(bookId, copyId)));
  }

  private void returnLoan() {
    JsonNode copy = copies.getSelectionModel().getSelectedItem();
    if (confirm(
        "Принять возврат?",
        copy.path("inventory").asText() + " · билет " + copy.path("ticket").asText()))
      run(
          () ->
              circulation.request(
                  "POST", "/loans/" + copy.path("loanId").asLong() + "/return", null),
          r -> reload());
  }

  private boolean confirm(String title, String message) {
    var dialog = new Alert(Alert.AlertType.CONFIRMATION, message, ButtonType.OK, ButtonType.CANCEL);
    dialog.initOwner(stage);
    dialog.setTitle(title);
    dialog.setHeaderText(title);
    ((Button) dialog.getDialogPane().lookupButton(ButtonType.CANCEL)).setText("Отмена");
    return dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
  }

  private long revision;

  private <T> void run(Callable<T> work, Consumer<T> success) {
    long current = ++revision;
    grid.setDisable(true);
    note.setText("Загрузка данных…");
    status.setText("●  Обмен данными");
    io.submit(
        () -> {
          try {
            T result = work.call();
            Platform.runLater(
                () -> {
                  if (current != revision) return;
                  grid.setDisable(false);
                  success.accept(result);
                });
          } catch (Exception ex) {
            Platform.runLater(
                () -> {
                  if (current != revision) return;
                  status.setText("●  Требуется обновление");
                  status.getStyleClass().setAll("label", "warning");
                  count.setText("—");
                  occupancy.setProgress(0);
                  total.setText("Экземпляров в фонде: —");
                  note.setText(ex.getMessage() + " Нажмите «Обновить».");
                });
          }
        });
  }

  private long selectedBook() {
    return id(books.getSelectionModel().getSelectedItem());
  }

  private static long id(JsonNode node) {
    return node == null ? 0 : node.path("id").asLong();
  }

  private static boolean free(JsonNode copy) {
    return copy.path("loanId").isNull();
  }

  private static JsonNode choose(JsonNode list, long wanted) {
    for (var n : list) if (id(n) == wanted) return n;
    return list.isEmpty() ? null : list.get(0);
  }

  private static void fill(ListView<JsonNode> list, JsonNode data, JsonNode selected) {
    list.getItems().clear();
    data.forEach(list.getItems()::add);
    if (selected != null) list.getSelectionModel().select(selected);
  }

  private static void setupList(
      ListView<JsonNode> list,
      String id,
      String empty,
      int height,
      Function<JsonNode, String> first,
      Function<JsonNode, String> second) {
    list.setId(id);
    list.setPrefHeight(height);
    list.setPlaceholder(label(empty, "muted"));
    list.setCellFactory(
        v ->
            new ListCell<>() {
              @Override
              protected void updateItem(JsonNode item, boolean emptyCell) {
                super.updateItem(item, emptyCell);
                setGraphic(
                    emptyCell || item == null
                        ? null
                        : new VBox(
                            3,
                            label(first.apply(item), "item-head"),
                            label(second.apply(item), "muted")));
              }
            });
  }

  private static Label label(String text, String style) {
    var label = new Label(text);
    label.getStyleClass().add(style);
    return label;
  }

  private static Button button(String text, String id, Runnable action) {
    var button = new Button(text);
    button.setId(id);
    button.setOnAction(e -> action.run());
    return button;
  }

  private static VBox card(Node... content) {
    var box = new VBox(10, content);
    box.getStyleClass().add("card");
    return box;
  }

  private static FlowPane actions(Node... nodes) {
    return new FlowPane(8, 6, nodes);
  }

  @Override
  public void stop() {
    io.shutdownNow();
  }
}
