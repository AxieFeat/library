package ru.library.desktop;

import static ru.library.desktop.LibraryData.*;

import java.util.*;
import java.util.function.LongConsumer;
import javafx.animation.FadeTransition;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.control.skin.VirtualFlow;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.scene.shape.SVGPath;
import javafx.stage.Popup;
import javafx.stage.PopupWindow;
import javafx.util.Duration;

final class BookSearch {
  record Criteria(String query, String genre, boolean archived) {}

  private record Row(Match match) {}

  private final TextField query = new TextField();
  private final ToggleButton archive = new ToggleButton("Архив");
  private final TableView<Row> matches =
      TableStyle.configure(new TableView<>(), "Ничего не найдено", 48);
  private final ListView<Row> suggestions = new ListView<>();
  private final Popup popup = new Popup();
  private final VBox popupPane = new VBox();
  private final VBox popupBody = new VBox(8);
  private final HBox keyboardFooter =
      new HBox(
          5,
          Desk.label("↑", "keyboard-key"),
          Desk.label("↓", "keyboard-key"),
          Desk.label("навигация", "search-keyboard-text"),
          new Region(),
          Desk.label("↵", "keyboard-key"),
          Desk.label("выбрать", "search-keyboard-text"));
  private final List<Button> recentButtons = new ArrayList<>();
  private final Button clearRecent =
      Desk.button("Очистить историю", "clearSearchHistory", () -> clearHistory());
  private List<String> renderedRecent = List.of();
  private boolean recentView;
  private int recentIndex = -1;
  private final SmoothListScroll scrolling = new SmoothListScroll(suggestions);
  private final Label count = Desk.label("", "muted");
  private final Label notice = Desk.label("", "notice");
  private final Deque<String> recent = new ArrayDeque<>();
  private final Runnable load;
  private final LongConsumer open;
  private HBox field;
  private Search result;
  private boolean catalog;
  private boolean failed;
  private boolean closing;
  private boolean keepInputFocus;
  private final javafx.event.EventHandler<MouseEvent> outsideClick =
      event -> {
        if (!popup.isShowing()) return;
        Node target = event.getPickResult().getIntersectedNode();
        while (target != null && target != this.field) target = target.getParent();
        if (target == null) dismiss();
      };

  BookSearch(Runnable load, Runnable changed, LongConsumer open) {
    this.load = load;
    this.open = open;
    count.getStyleClass().add("table-count");
    query.setId("query");
    query.setPromptText("Поиск книг");
    query.setAccessibleText("Поиск по названию, автору, жанру и году");
    keyboardFooter.setAlignment(Pos.CENTER_LEFT);
    keyboardFooter.getStyleClass().add("search-keyboard-footer");
    clearRecent.getStyleClass().add("history-clear-link");
    clearRecent.setFocusTraversable(false);
    clearRecent.setVisible(false);
    clearRecent.managedProperty().bind(clearRecent.visibleProperty());
    keyboardFooter.getChildren().addAll(Desk.spacer(), clearRecent);
    popupBody.getStyleClass().add("search-popover-body");
    popupPane.getChildren().addAll(popupBody, keyboardFooter);
    query.setTextFormatter(
        new TextFormatter<>(c -> c.getControlNewText().length() <= 240 ? c : null));
    query
        .textProperty()
        .addListener(
            (o, a, b) -> {
              suggestions.getSelectionModel().clearSelection();
              if ((query.isFocused() || popup.isShowing()) && !closing) showPopup();
              refreshPopup();
              if (result != null) refreshRows();
              else changed.run();
            });
    query
        .focusedProperty()
        .addListener(
            (o, a, focused) -> {
              if (focused && !closing) showPopup();
            });
    query.setOnMouseClicked(e -> showPopup());
    query.addEventFilter(KeyEvent.KEY_PRESSED, this::handleKeys);
    archive.setId("archiveFilter");
    archive.getStyleClass().add("archive-toggle");
    archive.setOnAction(
        e -> {
          dismiss();
          result = null;
          load.run();
        });
    initTable();
    initSuggestions();
    suggestions.setFocusTraversable(false);
    popup.setAutoHide(true);
    popup.setAnchorLocation(PopupWindow.AnchorLocation.CONTENT_TOP_LEFT);
    popup.setConsumeAutoHidingEvents(false);
    popup.setHideOnEscape(true);
    popupPane.getStyleClass().add("search-popover");
    popup.getContent().add(popupPane);
    // PopupWindow redirects keys before delivering them to the owner's text field.
    // Handle only search navigation here; ordinary editing keys must remain unconsumed.
    popup.getScene().addEventFilter(KeyEvent.KEY_PRESSED, this::handleKeys);
    popup.setOnHidden(
        e -> {
          boolean retain = keepInputFocus;
          keepInputFocus = false;
          scrolling.stop();
          selectRecent(-1);
          closing = true;
          if (!retain) remember();
          if (field != null)
            field.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("open"), false);
          Platform.runLater(
              () -> {
                if (!popup.isShowing()) {
                  if (retain && query.getScene() != null) query.requestFocus();
                  else if (!retain) focusOutside();
                }
                closing = false;
              });
        });
  }

  private void handleKeys(KeyEvent e) {
    if (e.isConsumed()) return;
    if (e.getCode() == KeyCode.ESCAPE && popup.isShowing()) {
      dismiss();
      focusOutside();
      e.consume();
    } else if ((e.getCode() == KeyCode.DOWN || e.getCode() == KeyCode.UP) && popup.isShowing()) {
      int direction = e.getCode() == KeyCode.DOWN ? 1 : -1;
      if (query.getText().isBlank()) {
        if (!recentButtons.isEmpty()) {
          moveRecent(direction);
          e.consume();
        }
      } else if (!suggestions.getItems().isEmpty()) {
        int selected = suggestions.getSelectionModel().getSelectedIndex();
        moveSelection(
            direction,
            selected >= 0 ? selected : direction > 0 ? -1 : suggestions.getItems().size());
        e.consume();
      }
    } else if (e.getCode() == KeyCode.ENTER) {
      if (popup.isShowing()
          && query.getText().isBlank()
          && recentIndex >= 0
          && recentIndex < recentButtons.size()) {
        String selected = renderedRecent.get(recentIndex);
        query.setText(selected);
        query.positionCaret(selected.length());
        query.requestFocus();
        if (result == null) load.run();
        e.consume();
        return;
      }
      if (popup.isShowing() && !query.getText().isBlank() && !suggestions.getItems().isEmpty()) {
        var selected = suggestions.getSelectionModel().getSelectedItem();
        if (selected == null)
          selected =
              suggestions.getItems().stream()
                  .filter(row -> row.match != null)
                  .findFirst()
                  .orElse(null);
        if (selected != null && selected.match != null) {
          select(selected.match);
          e.consume();
          return;
        }
      }
      remember();
      if (result != null) refreshRows();
      else load.run();
      e.consume();
    }
  }

  Node view(boolean catalog) {
    dismiss();
    this.catalog = catalog;
    result = null;
    if (!catalog) archive.setSelected(false);
    field =
        SearchField.create(
            query,
            "search",
            "clearQuery",
            () -> {
              showPopup();
              remember();
              if (result != null) refreshRows();
              else load.run();
            },
            () ->
                Platform.runLater(
                    () -> {
                      if (!this.catalog && query.getScene() != null && query.getText().isBlank()) {
                        query.requestFocus();
                        showPopup();
                      }
                    }));
    field
        .sceneProperty()
        .addListener(
            (o, oldScene, newScene) -> {
              if (oldScene != null)
                oldScene.removeEventFilter(MouseEvent.MOUSE_PRESSED, outsideClick);
              if (newScene != null) newScene.addEventFilter(MouseEvent.MOUSE_PRESSED, outsideClick);
            });
    HBox.setHgrow(query, Priority.ALWAYS);
    if (!catalog) {
      var home = new VBox(field);
      home.getStyleClass().add("search-workspace");
      return home;
    }
    var toolbar = SearchField.toolbar(field, archive);
    var wrapper = new VBox(10, toolbar, notice, count, matches);
    wrapper.getStyleClass().add("search-catalog");
    VBox.setVgrow(wrapper, Priority.ALWAYS);
    return wrapper;
  }

  Criteria criteria() {
    return new Criteria("", "", catalog && archive.isSelected());
  }

  void focus() {
    query.requestFocus();
    query.selectAll();
    showPopup();
  }

  void dismiss() {
    if (popup.isShowing()) closing = true;
    popup.hide();
  }

  private void focusOutside() {
    if (field == null || field.getScene() == null) return;
    for (Node node = field.getParent(); node != null; node = node.getParent())
      if (node.isFocusTraversable()) {
        node.requestFocus();
        return;
      }
  }

  private void showPopup() {
    if (catalog) return;
    if (query.getText().isBlank() && recent.isEmpty()) {
      if (popup.isShowing()) keepInputFocus = true;
      dismiss();
      return;
    }
    if (field == null || field.getScene() == null || field.getScene().getWindow() == null) return;
    if (popup.isShowing()) return;
    refreshPopup();
    var bounds = field.localToScreen(field.getBoundsInLocal());
    if (bounds == null) return;
    popupPane.setPrefWidth(bounds.getWidth());
    popupPane.setMaxWidth(bounds.getWidth());
    popup.getScene().getStylesheets().setAll(field.getScene().getStylesheets());
    popup.show(field, bounds.getMinX(), bounds.getMaxY() + 6);
    popupPane.requestFocus();
    field.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("open"), true);
    var fade = new FadeTransition(Duration.millis(120), popupPane);
    fade.setFromValue(0);
    fade.setToValue(1);
    fade.play();
  }

  private void refreshPopup() {
    if (catalog) return;
    clearRecent.setVisible(query.getText().isBlank() && !recent.isEmpty());
    if (query.getText().isBlank()) {
      var snapshot = List.copyOf(recent);
      if (recentView && renderedRecent.equals(snapshot)) return;
      recentView = true;
      renderedRecent = snapshot;
      selectRecent(-1);
      recentButtons.clear();
      var items = new ArrayList<Node>();
      items.add(Desk.label("Недавние поиски", "popover-heading"));
      if (recent.isEmpty()) items.add(Desk.label("История пока пуста", "muted"));
      for (String value : recent) {
        var link =
            Desk.button(
                "↶  " + value,
                "",
                () -> {
                  query.setText(value);
                  query.requestFocus();
                  if (result == null) load.run();
                });
        link.getStyleClass().add("recent-query");
        link.setFocusTraversable(false);
        link.setMaxWidth(Double.MAX_VALUE);
        recentButtons.add(link);
        link.addEventFilter(
            KeyEvent.KEY_PRESSED,
            e -> {
              if (e.getCode() == KeyCode.ENTER) {
                link.fire();
                e.consume();
              } else if (e.getCode() == KeyCode.DOWN || e.getCode() == KeyCode.UP) {
                moveRecent(e.getCode() == KeyCode.DOWN ? 1 : -1);
                e.consume();
              }
            });
        items.add(link);
      }
      var compact = new VBox(1);
      compact.getStyleClass().add("search-recent-list");
      compact.getChildren().setAll(items.subList(1, items.size()));
      popupBody.getChildren().setAll(items.getFirst(), compact);
    } else {
      if (!recentView && popupBody.getChildren().contains(suggestions)) return;
      recentView = false;
      selectRecent(-1);
      popupBody
          .getChildren()
          .setAll(Desk.label("Результаты поиска", "popover-heading"), suggestions);
    }
  }

  private void clearHistory() {
    recent.clear();
    recentButtons.clear();
    renderedRecent = List.of();
    recentView = false;
    keepInputFocus = true;
    dismiss();
  }

  private void moveRecent(int direction) {
    if (recentButtons.isEmpty()) return;
    int next =
        recentIndex < 0
            ? (direction > 0 ? 0 : recentButtons.size() - 1)
            : Math.clamp(recentIndex + direction, -1, recentButtons.size() - 1);
    selectRecent(next);
  }

  private void selectRecent(int index) {
    recentIndex = index;
    var selected = javafx.css.PseudoClass.getPseudoClass("keyboard-selected");
    for (int i = 0; i < recentButtons.size(); i++)
      recentButtons.get(i).pseudoClassStateChanged(selected, i == index);
  }

  private void remember() {
    if (catalog) return;
    var value = query.getText().strip();
    if (value.isEmpty()) return;
    recent.remove(value);
    recent.addFirst(value);
    while (recent.size() > 5) recent.removeLast();
  }

  void loading(boolean clearRows) {
    if (failed) return;
    if (clearRows || result == null) {
      suggestions.getItems().clear();
    }
    suggestions.setPlaceholder(LoadingViews.bars());
    if (matches.getItems().isEmpty()) {
      LoadingViews.loadTable(matches, 5);
      count.setText("Загрузка…");
    }
    Desk.setNotice(notice, "", false);
  }

  void failure(String message) {
    result = null;
    failed = true;
    suggestions.getItems().clear();
    suggestions.setPlaceholder(Desk.label(message, "warning-text"));
    TableStyle.unavailable(matches, "Поиск недоступен");
    Desk.setNotice(notice, message, true);
  }

  void display(Search search) {
    failed = false;
    result = search;
    refreshRows();
    Desk.setNotice(notice, search.warning(), !search.warning().isEmpty());
  }

  private boolean matches(Match match) {
    var book = match.book();
    return UniversalSearch.matches(
        query.getText(),
        book.title(),
        book.author(),
        book.genre(),
        Objects.toString(book.publicationYear(), ""));
  }

  private void refreshRows() {
    if (result == null) return;
    var entries = result.matches().stream().filter(this::matches).toList();
    var comparator = matches.getComparator();
    Comparator<Match> sort =
        comparator == null
            ? Comparator.comparing(m -> m.book().title(), String.CASE_INSENSITIVE_ORDER)
            : (a, b) -> comparator.compare(new Row(a), new Row(b));
    boolean byAvailability =
        catalog
            && !matches.getSortOrder().isEmpty()
            && matches.getSortOrder().getFirst().getText().equals("Наличие");
    if (byAvailability) {
      boolean ascending =
          matches.getSortOrder().getFirst().getSortType() == TableColumn.SortType.ASCENDING;
      Comparator<Match> stockOrder =
          Comparator.comparingLong((Match m) -> m.stock() == null ? 0 : m.stock().available())
              .thenComparing(
                  m -> m.stock() == null ? null : m.stock().nearestDue(),
                  Comparator.nullsLast(Comparator.naturalOrder()));
      sort = (ascending ? stockOrder : stockOrder.reversed()).thenComparing(sort);
    }
    var ordered =
        entries.stream()
            .sorted(
                Comparator.comparingInt(
                        (Match m) ->
                            byAvailability
                                    && (m.availability() == Availability.EXPECTED
                                        || m.availability() == Availability.OVERDUE)
                                ? Availability.AVAILABLE.ordinal()
                                : m.availability().ordinal())
                    .thenComparing(sort))
            .toList();
    if (catalog) {
      TableStyle.updateRows(matches, rows(ordered));
      matches.setPlaceholder(Desk.label("Ничего не найдено", "chart-empty"));
      count.setText("Найдено " + entries.size());
      return;
    }
    scrolling.stop();
    suggestions.getItems().setAll(rows(ordered));
    // The list has a 1px border and 3px vertical padding on each side.
    // A nonempty short list must fit its rows exactly, without trailing empty space.
    int rowsHeight =
        suggestions.getItems().stream().mapToInt(row -> row.match == null ? 28 : 48).sum();
    suggestions.setPrefHeight(rowsHeight == 0 ? 70 : Math.min(344, rowsHeight + 8));
    suggestions.setPlaceholder(Desk.label("Ничего не найдено", "chart-empty"));
    matches.setPlaceholder(Desk.label("Ничего не найдено", "chart-empty"));
    count.setText("Найдено " + entries.size());
    suggestions.refresh();
    refreshPopup();
  }

  private static List<Row> rows(List<Match> entries) {
    var items = new ArrayList<Row>();
    boolean available = false, divided = false;
    for (var match : entries) {
      if (match.availability() == Availability.AVAILABLE
          || match.availability() == Availability.EXPECTED
          || match.availability() == Availability.OVERDUE) available = true;
      if (available && !divided && match.availability() == Availability.UNAVAILABLE) {
        items.add(new Row(null));
        divided = true;
      }
      items.add(new Row(match));
    }
    return items;
  }

  private void initTable() {
    TableStyle.rowFill(
        matches,
        row -> {
          if (row.match == null) return null;
          return switch (row.match.availability()) {
            case UNAVAILABLE -> "unavailable";
            case OVERDUE -> "overdue";
            default -> null;
          };
        });
    matches.setId("books");
    matches.getStyleClass().add("catalog-table");
    TableStyle.variableRows(matches, 48, row -> row.match == null ? 28 : 48);
    var title = catalogColumn("Название", m -> m.book().title(), 245, true);
    var author = catalogColumn("Автор", m -> m.book().author(), 200, false);
    var year =
        catalogColumn("Год", m -> Objects.toString(m.book().publicationYear(), "—"), 76, false);
    year.setComparator(Comparator.comparingInt(s -> s.equals("—") ? 0 : Integer.parseInt(s)));
    var genre = catalogColumn("Жанр", m -> m.book().genre(), 180, false);
    var available = catalogColumn("Наличие", BookSearch::availability, 180, false);
    matches.getColumns().addAll(title, author, year, genre, available);
    matches.setSortPolicy(
        table -> {
          refreshRows();
          return true;
        });
    matches.setRowFactory(
        table ->
            new TableRow<>() {
              private final HBox divider =
                  new HBox(9, Desk.label("Недоступные книги", "muted"), new Separator());

              {
                divider.setAlignment(Pos.CENTER_LEFT);
                divider.setManaged(false);
                divider.setMouseTransparent(true);
                HBox.setHgrow(divider.getChildren().getLast(), Priority.ALWAYS);
                divider.setVisible(false);
                getChildren().add(divider);
              }

              @Override
              protected void layoutChildren() {
                super.layoutChildren();
                boolean separator = getItem() != null && getItem().match == null && !isEmpty();
                divider.setVisible(separator);
                if (separator) {
                  if (!getChildren().contains(divider)) getChildren().add(divider);
                  divider.resizeRelocate(16, 0, Math.max(0, getWidth() - 34), getHeight());
                  divider.toFront();
                }
              }

              @Override
              protected void updateItem(Row row, boolean empty) {
                super.updateItem(row, empty);
                double height = !empty && row != null && row.match == null ? 28 : 48;
                setMinHeight(height);
                setPrefHeight(height);
                setMaxHeight(height);
                getStyleClass().removeAll("match-divider", "match-unavailable", "loan-overdue-row");
                if (!empty && row != null) {
                  if (row.match == null) getStyleClass().add("match-divider");
                  else if (row.match.availability() == Availability.UNAVAILABLE)
                    getStyleClass().add("match-unavailable");
                  else if (row.match.availability() == Availability.OVERDUE)
                    getStyleClass().add("loan-overdue-row");
                }
              }

              {
                addEventFilter(
                    MouseEvent.MOUSE_PRESSED,
                    e -> {
                      if (getItem() != null && getItem().match == null) e.consume();
                    });
                setOnMouseClicked(
                    e -> {
                      if (e.getClickCount() == 2 && getItem() != null && getItem().match != null)
                        select(getItem().match);
                    });
              }
            });
    matches
        .getSelectionModel()
        .selectedItemProperty()
        .addListener(
            (o, a, b) -> {
              if (b != null && b.match == null) matches.getSelectionModel().clearSelection();
            });
  }

  private TableColumn<Row, String> catalogColumn(
      String name, java.util.function.Function<Match, String> value, double width, boolean first) {
    var column =
        TableStyle.<Row>column(name, row -> row.match == null ? "" : value.apply(row.match), width);
    column.setCellFactory(
        ignored ->
            new TableCell<>() {
              private final javafx.beans.value.ChangeListener<String> changed =
                  (o, a, b) -> {
                    if (!name.equals("Наличие")) render();
                  };
              private Match displayedStatus;

              {
                query
                    .textProperty()
                    .addListener(new javafx.beans.value.WeakChangeListener<>(changed));
                setAlignment(Pos.CENTER_LEFT);
              }

              @Override
              protected void updateItem(String text, boolean empty) {
                super.updateItem(text, empty);
                render();
              }

              @Override
              public void updateIndex(int index) {
                super.updateIndex(index);
                if (name.equals("Наличие")) render();
              }

              private void render() {
                var row =
                    getIndex() >= 0
                            && getTableView() != null
                            && getIndex() < getTableView().getItems().size()
                        ? getTableView().getItems().get(getIndex())
                        : null;
                if (name.equals("Наличие")) {
                  var match = isEmpty() || row == null ? null : row.match;
                  if (Objects.equals(displayedStatus, match)) return;
                  displayedStatus = match;
                  setText(null);
                  setGraphic(match == null ? null : status(match, false));
                  setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
                  return;
                }
                setText(null);
                setGraphic(null);
                if (isEmpty() || getItem() == null || row == null) return;
                String text = getItem();
                if (row.match == null) {
                  setGraphic(null);
                } else {
                  setGraphic(
                      UniversalSearch.highlight(
                          text, query.getText(), first ? "book-title-link" : "item-title"));
                }
                setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
              }
            });
    return column;
  }

  private void initSuggestions() {
    suggestions.setId("searchResults");
    suggestions.getStyleClass().add("search-result-list");
    RoundedCorners.clip(suggestions, 6);
    suggestions.setCellFactory(
        view ->
            new ListCell<>() {
              private Row rendered;
              private String renderedQuery;
              private boolean renderedEmpty = true;

              @Override
              protected void updateItem(Row row, boolean empty) {
                super.updateItem(row, empty);
                var text = query.getText();
                if (renderedEmpty == empty
                    && Objects.equals(rendered, row)
                    && Objects.equals(renderedQuery, text)) {
                  updateGroupCorners();
                  return;
                }
                rendered = row;
                renderedQuery = text;
                renderedEmpty = empty;
                getStyleClass()
                    .removeAll(
                        "match-unavailable",
                        "loan-overdue-row",
                        "match-divider",
                        "unavailable-first",
                        "unavailable-last");
                setGraphic(null);
                setText(null);
                setMouseTransparent(!empty && row != null && row.match == null);
                if (empty || row == null) return;
                setAlignment(Pos.CENTER_LEFT);
                setMinHeight(row.match == null ? 28 : 48);
                setPrefHeight(row.match == null ? 28 : 48);
                if (row.match == null) {
                  getStyleClass().add("match-divider");
                  var line = new Separator();
                  HBox.setHgrow(line, Priority.ALWAYS);
                  var bar = new HBox(9, Desk.label("Недоступные", "muted"), line);
                  bar.setAlignment(Pos.CENTER_LEFT);
                  setGraphic(bar);
                } else {
                  var match = row.match;
                  if (match.availability() == Availability.UNAVAILABLE) {
                    getStyleClass().add("match-unavailable");
                    updateGroupCorners();
                  }
                  if (match.availability() == Availability.OVERDUE)
                    getStyleClass().add("loan-overdue-row");
                  var identity =
                      new VBox(
                          2,
                          UniversalSearch.highlight(
                              match.book().title(), query.getText(), "item-title"),
                          UniversalSearch.highlight(
                              match.book().subtitle(), query.getText(), "muted"));
                  HBox.setHgrow(identity, Priority.ALWAYS);
                  identity.setAlignment(Pos.CENTER_LEFT);
                  identity.setMinWidth(0);
                  var arrow = new SVGPath();
                  arrow.setContent("M2 7 H14 M8.7 1.7 L14 7 L8.7 12.3");
                  arrow.getStyleClass().add("search-result-arrow");
                  arrow.visibleProperty().bind(hoverProperty().or(selectedProperty()));
                  var arrowSlot = new StackPane(arrow);
                  arrowSlot.setMinSize(18, 18);
                  arrowSlot.setPrefSize(18, 18);
                  arrowSlot.setMaxSize(18, 18);
                  arrowSlot.setMouseTransparent(true);
                  var bar = new HBox(12, identity, status(match, true), arrowSlot);
                  bar.setAlignment(Pos.CENTER_LEFT);
                  bar.setFillHeight(false);
                  bar.setMinWidth(0);
                  bar.prefWidthProperty()
                      .bind(
                          Bindings.createDoubleBinding(
                              () ->
                                  Math.max(
                                      0,
                                      getWidth() - getInsets().getLeft() - getInsets().getRight()),
                              widthProperty(),
                              insetsProperty()));
                  setGraphic(bar);
                }
              }

              @Override
              public void updateIndex(int index) {
                super.updateIndex(index);
                updateGroupCorners();
              }

              private void updateGroupCorners() {
                int index = getIndex();
                boolean unavailable = unavailableAt(index);
                corner("unavailable-first", unavailable && !unavailableAt(index - 1));
                corner("unavailable-last", unavailable && !unavailableAt(index + 1));
              }

              private void corner(String style, boolean enabled) {
                if (enabled && !getStyleClass().contains(style)) getStyleClass().add(style);
                else if (!enabled) getStyleClass().remove(style);
              }

              private boolean unavailableAt(int index) {
                if (index < 0 || index >= view.getItems().size()) return false;
                var match = view.getItems().get(index).match;
                return match != null && match.availability() == Availability.UNAVAILABLE;
              }

              {
                addEventFilter(
                    MouseEvent.MOUSE_PRESSED,
                    e -> {
                      if (getItem() != null && getItem().match == null) e.consume();
                    });
                setOnMouseClicked(
                    e -> {
                      if (getItem() != null && getItem().match != null) select(getItem().match);
                    });
              }
            });
    suggestions
        .getSelectionModel()
        .selectedItemProperty()
        .addListener(
            (o, a, b) -> {
              if (b != null && b.match == null) suggestions.getSelectionModel().clearSelection();
            });
    suggestions.addEventFilter(
        KeyEvent.KEY_PRESSED,
        e -> {
          var selected = suggestions.getSelectionModel().getSelectedItem();
          if (e.getCode() == KeyCode.UP || e.getCode() == KeyCode.DOWN) {
            int direction = e.getCode() == KeyCode.DOWN ? 1 : -1;
            moveSelection(direction, suggestions.getSelectionModel().getSelectedIndex());
            e.consume();
          } else if (e.getCode() == KeyCode.ENTER && selected != null && selected.match != null) {
            select(selected.match);
            e.consume();
          }
        });
  }

  private void moveSelection(int direction, int index) {
    for (int next = index + direction;
        next >= 0 && next < suggestions.getItems().size();
        next += direction) {
      if (suggestions.getItems().get(next).match == null) continue;
      suggestions.getSelectionModel().select(next);
      if (suggestions.lookup(".virtual-flow") instanceof VirtualFlow<?> flow) {
        var cell = flow.getVisibleCell(next);
        var viewport = flow.localToScene(flow.getLayoutBounds());
        var bounds = cell == null ? null : cell.localToScene(cell.getLayoutBounds());
        if (bounds == null
            || bounds.getMinY() < viewport.getMinY() - .5
            || bounds.getMaxY() > viewport.getMaxY() + .5) flow.scrollTo(next);
      } else suggestions.scrollTo(next);
      return;
    }
    if (direction < 0) {
      suggestions.getSelectionModel().clearSelection();
      query.requestFocus();
    }
  }

  private static String availability(Match match) {
    return switch (match.availability()) {
      case UNKNOWN -> "Наличие неизвестно";
      case AVAILABLE -> "В наличии  " + match.stock().available() + " из " + match.stock().total();
      case EXPECTED, OVERDUE -> date(match.stock().nearestDue());
      case UNAVAILABLE -> "Нет в наличии";
    };
  }

  private Node status(Match match, boolean alignRight) {
    if (match.availability() == Availability.EXPECTED
        || match.availability() == Availability.OVERDUE) {
      var info = Desk.icon("M10 2 A8 8 0 1 0 10 18 A8 8 0 1 0 10 2 M10 9 V14 M10 6 V6.5");
      info.setScaleX(.7);
      info.setScaleY(.7);
      var chip = new HBox(4, Desk.label(availability(match), "loan-chip-text"), info);
      boolean overdue = match.availability() == Availability.OVERDUE;
      chip.getStyleClass()
          .addAll("loan-chip", overdue ? "loan-overdue" : "loan-open", "expected-return");
      chip.setAlignment(Pos.CENTER);
      chip.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
      var box = new StackPane(chip);
      box.setAlignment(alignRight ? Pos.CENTER : Pos.CENTER_LEFT);
      if (alignRight) box.setMinWidth(208);
      CursorHint.install(chip, expectedMessage(match));
      return box;
    }
    var box =
        new VBox(
            2,
            Desk.label(
                availability(match),
                match.availability() == Availability.AVAILABLE
                    ? "availability-chip"
                    : "unavailable-chip"));
    box.setAlignment(alignRight ? Pos.CENTER : Pos.CENTER_LEFT);
    if (alignRight) {
      box.setMinWidth(208);
      box.setPrefWidth(208);
      box.setMaxWidth(208);
    }
    box.setFillWidth(false);
    if (!alignRight) box.setMaxWidth(Region.USE_PREF_SIZE);
    return box;
  }

  private static String expectedMessage(Match match) {
    if (match.availability() == Availability.OVERDUE) {
      long days =
          java.time.temporal.ChronoUnit.DAYS.between(
              java.time.LocalDate.parse(match.stock().nearestDue()), java.time.LocalDate.now());
      String ending =
          days % 100 >= 11 && days % 100 <= 14
              ? "дней"
              : days % 10 == 1 ? "день" : days % 10 >= 2 && days % 10 <= 4 ? "дня" : "дней";
      return "Возврат книги просрочен на "
          + days
          + " "
          + ending
          + ". Плановая дата — "
          + availability(match)
          + ".";
    }
    return "Сейчас книга недоступна. Ближайший плановый возврат — " + availability(match) + ".";
  }

  private void select(Match match) {
    remember();
    dismiss();
    open.accept(match.book().id());
  }
}
