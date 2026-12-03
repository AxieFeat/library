package ru.library.desktop;

import static ru.library.desktop.LibraryData.*;

import java.util.Objects;
import java.util.function.LongConsumer;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

final class BookSearch {
  enum AvailabilityFilter {
    ALL("Все издания", null),
    AVAILABLE("В наличии", Availability.AVAILABLE),
    UNAVAILABLE("Нет в наличии", Availability.UNAVAILABLE);

    final String label;
    final Availability value;

    AvailabilityFilter(String label, Availability value) {
      this.label = label;
      this.value = value;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  record Criteria(String query, String genre, boolean archived) {}

  private record Row(Match match) {}

  private final TextField query = new TextField();
  private final TextField genre = new TextField();
  private final CheckBox archive = new CheckBox("Архив");
  private final ComboBox<AvailabilityFilter> filter =
      new ComboBox<>(FXCollections.observableArrayList(AvailabilityFilter.values()));
  private final Label count = Desk.label("", "muted");
  private final Label notice = Desk.label("", "notice");
  private final ListView<Row> matches = new ListView<>();
  private final Runnable load;
  private Search result;
  private boolean catalog;

  BookSearch(Runnable load, Runnable changed, LongConsumer open) {
    this.load = load;
    query.setId("query");
    query.setPromptText("Название, автор или год издания");
    query.setAccessibleText("Поиск по названию, автору и году издания");
    limit(query, 240);
    genre.setId("genreFilter");
    genre.setPromptText("Жанр");
    genre.setAccessibleText("Фильтр по жанру");
    limit(genre, 60);
    archive.setId("archiveFilter");
    filter.setId("availabilityFilter");
    filter.setAccessibleText("Фильтр наличия");
    filter.setValue(AvailabilityFilter.ALL);
    filter.setOnAction(
        e -> {
          if (result != null) display(result);
        });
    query.textProperty().addListener((o, a, b) -> changed.run());
    genre.textProperty().addListener((o, a, b) -> changed.run());
    archive.setOnAction(e -> load.run());
    query.setOnAction(e -> load.run());
    genre.setOnAction(e -> load.run());
    query.addEventFilter(
        KeyEvent.KEY_PRESSED,
        event -> {
          if (event.getCode() == KeyCode.ESCAPE && !query.getText().isEmpty()) {
            query.clear();
            event.consume();
          } else if (event.getCode() == KeyCode.DOWN && !matches.getItems().isEmpty()) {
            matches.requestFocus();
            matches.getSelectionModel().selectFirst();
            event.consume();
          }
        });
    notice.setWrapText(true);
    Desk.setNotice(notice, "", false);
    matches.setId("books");
    matches.setPlaceholder(Desk.label("Начните поиск по каталогу", "muted"));
    matches.setCellFactory(
        view ->
            new ListCell<>() {
              @Override
              protected void updateItem(Row row, boolean empty) {
                super.updateItem(row, empty);
                getStyleClass().removeAll("match-divider", "match-unavailable");
                setGraphic(null);
                setText(null);
                if (empty || row == null) return;
                double height = row.match == null ? 31 : 48;
                setMinHeight(height);
                setPrefHeight(height);
                if (row.match == null) {
                  getStyleClass().add("match-divider");
                  setGraphic(Desk.label("Недоступные издания", "muted"));
                } else {
                  if (row.match.availability() == Availability.UNAVAILABLE)
                    getStyleClass().add("match-unavailable");
                  setGraphic(matchNode(row.match));
                }
              }
            });
    matches.setOnMouseClicked(
        e -> {
          if (e.getButton() != MouseButton.PRIMARY) return;
          Node target = e.getPickResult().getIntersectedNode();
          while (target != null && !(target instanceof ListCell<?>)) target = target.getParent();
          if (target instanceof ListCell<?> cell
              && cell.getItem() instanceof Row row
              && row.match != null) {
            open.accept(row.match.book().id());
          }
        });
    matches.addEventFilter(
        KeyEvent.KEY_PRESSED,
        e -> {
          var selected = matches.getSelectionModel().getSelectedItem();
          if (e.getCode() == KeyCode.ENTER && selected != null && selected.match != null) {
            open.accept(selected.match.book().id());
            e.consume();
          }
        });
  }

  Node view(boolean catalog) {
    this.catalog = catalog;
    var searchIcon = Desk.icon("M8 3 A5 5 0 1 0 8 13 A5 5 0 1 0 8 3 M12 12 L17 17");
    var submit = Desk.button("Найти", "search", load);
    submit.getStyleClass().add("search-submit");
    var clear =
        Desk.button(
            "Сбросить",
            "clearQuery",
            () -> {
              query.clear();
              query.requestFocus();
            });
    clear.disableProperty().bind(query.textProperty().isEmpty());
    var field = new HBox(10, searchIcon, query, clear, submit);
    field.setAlignment(Pos.CENTER_LEFT);
    field.getStyleClass().add("search-field");
    HBox.setHgrow(query, Priority.ALWAYS);
    var filters = new FlowPane(10, 7, filter, genre, archive);
    filters.getStyleClass().add("search-filters");
    var controls = new HBox(12, filters, Desk.spacer(), count);
    controls.setAlignment(Pos.CENTER_LEFT);
    var labels =
        new HBox(
            10,
            Desk.label("Книга / издание", "column-label"),
            Desk.spacer(),
            Desk.label("Наличие", "column-label"));
    labels.getStyleClass().add("list-heading");
    var results = new VBox(0, labels, matches);
    results.getStyleClass().add("result-table");
    var wrapper = new VBox(13, field, controls, notice, results);
    wrapper.getStyleClass().add(catalog ? "search-catalog" : "search-workspace");
    return wrapper;
  }

  Criteria criteria() {
    return new Criteria(query.getText(), genre.getText(), archive.isSelected());
  }

  void focus() {
    query.requestFocus();
    query.selectAll();
  }

  void loading(boolean clearRows) {
    result = null;
    if (clearRows) matches.getItems().clear();
    matches.setPlaceholder(Desk.label("Поиск…", "muted"));
    count.setText("Поиск…");
    Desk.setNotice(notice, "", false);
  }

  void failure(String message) {
    loading(true);
    matches.setPrefHeight(95);
    matches.setPlaceholder(Desk.label("Поиск недоступен", "muted"));
    count.setText("");
    Desk.setNotice(notice, message, true);
  }

  void display(Search search) {
    result = search;
    var rows = FXCollections.<Row>observableArrayList();
    var choice = Objects.requireNonNullElse(filter.getValue(), AvailabilityFilter.ALL);
    int displayed = 0;
    boolean divided = false;
    for (var match : search.matches()) {
      if (choice.value != null && choice.value != match.availability()) continue;
      if (!divided && match.availability() == Availability.UNAVAILABLE) {
        if (!rows.isEmpty()) rows.add(new Row(null));
        divided = true;
      }
      rows.add(new Row(match));
      displayed++;
    }
    matches.setItems(rows);
    matches.getSelectionModel().clearSelection();
    int height = displayed * 48 + (rows.size() > displayed ? 31 : 0);
    matches.setPrefHeight(Math.clamp(height + 4, 82, catalog ? 490 : 236));
    matches.setPlaceholder(Desk.label("Ничего не найдено", "muted"));
    var suffix =
        choice != AvailabilityFilter.ALL && displayed != search.matches().size()
            ? " из " + search.matches().size()
            : "";
    count.setText("Найдено " + displayed + suffix);
    Desk.setNotice(notice, search.warning(), !search.warning().isEmpty());
  }

  private Node matchNode(Match match) {
    var book = match.book();
    var stock = match.stock();
    var identity =
        new VBox(2, Desk.label(book.title(), "item-title"), Desk.label(book.subtitle(), "muted"));
    identity.setMinWidth(0);
    HBox.setHgrow(identity, Priority.ALWAYS);
    var availability =
        switch (match.availability()) {
          case UNKNOWN -> new VBox(Desk.label("Наличие неизвестно", "muted"));
          case AVAILABLE ->
              new VBox(
                  Desk.label(
                      "В наличии  " + stock.available() + " из " + stock.total(),
                      "availability-chip"));
          case UNAVAILABLE -> {
            var box =
                new VBox(
                    2,
                    Desk.label(stock.total() == 0 ? "Нет экземпляров" : "Нет в наличии", "muted"));
            if (stock.nearestDue() != null)
              box.getChildren()
                  .add(Desk.label("Возврат по плану " + date(stock.nearestDue()), "muted"));
            yield box;
          }
        };
    availability.setAlignment(Pos.CENTER_RIGHT);
    var row = new HBox(13, identity, availability, Desk.label("›", "row-arrow"));
    row.setAlignment(Pos.CENTER_LEFT);
    row.setMinWidth(0);
    row.prefWidthProperty().bind(matches.widthProperty().subtract(45));
    return row;
  }

  private static void limit(TextField field, int limit) {
    field.setTextFormatter(
        new TextFormatter<>(
            change -> change.getControlNewText().length() <= limit ? change : null));
  }
}
