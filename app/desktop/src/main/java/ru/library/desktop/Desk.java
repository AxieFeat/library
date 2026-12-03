package ru.library.desktop;

import static ru.library.desktop.LibraryData.*;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.*;
import javafx.scene.shape.Circle;
import javafx.scene.shape.SVGPath;
import javafx.stage.Stage;
import javafx.util.Duration;

public class Desk extends Application {
  private enum Page {
    HOME("Обзор", "M2 9 L10 2 L18 9 M4 8 V18 H16 V8 M8 18 V12 H12 V18"),
    STATS("Статистика", "M3 17 H18 M5 13 V8 M10 13 V3 M15 13 V6"),
    CATALOG("Каталог", "M3 3 H8 V17 H3 Z M12 3 H16 V17 H12 Z"),
    HISTORY("История выдач", "M4 5 A7 7 0 1 1 4 15 M4 5 V10 H9 M10 5 V10 L13 12"),
    DETAIL("", "");

    final String title;
    final String icon;

    Page(String title, String icon) {
      this.title = title;
      this.icon = icon;
    }
  }

  private enum HistoryFilter {
    ALL("Все операции"),
    OPEN("На руках"),
    OVERDUE("Просроченные"),
    RETURNED("Возвращённые");
    final String label;

    HistoryFilter(String label) {
      this.label = label;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  private record Row(Match match) {}

  private final LibraryData data = new LibraryData();
  private final ExecutorService io = Executors.newFixedThreadPool(3);
  private final PauseTransition debounce = new PauseTransition(Duration.millis(260));
  private final VBox sidebar = new VBox(7);
  private final VBox content = new VBox(16);
  private final ScrollPane scroll = new ScrollPane(content);
  private final Label status = label("Подключение", "connection");
  private final Circle statusDot = new Circle(3.5);
  private final Label notice = label("", "notice");
  private final Label searchNotice = label("", "notice");
  private final TextField query = new TextField();
  private final TextField genre = new TextField();
  private final CheckBox archive = new CheckBox("Архив");
  private final ListView<Row> matches = new ListView<>();
  private final Label matchCount = label("", "muted");
  private final VBox charts = new VBox(16);
  private final Label chartNotice = label("", "muted");
  private final Deque<Long> historyPages = new ArrayDeque<>();
  private final Map<Page, Button> navigation = new LinkedHashMap<>();
  private Page page = Page.HOME;
  private Page detailOrigin = Page.HOME;
  private Book activeBook;
  private HistoryFilter historyFilter = HistoryFilter.ALL;
  private long detailId;
  private long detailCopyId;
  private long historyBookId;
  private String historyBookTitle = "";
  private long historyBefore;
  private int days = 7;
  private boolean writing;
  private boolean pageLoading;
  private boolean searchLoading;
  private boolean pageFailed;
  private boolean searchFailed;
  private Future<?> pageTask;
  private Future<?> searchTask;
  private long pageRevision;
  private long searchRevision;
  private Stage stage;

  @Override
  public void start(Stage window) {
    stage = window;
    var title = label("Библиотека", "brand");
    var mark =
        new StackPane(icon("M2 4 Q6 3 10 6 Q14 3 18 4 V15 Q14 14 10 17 Q6 14 2 15 Z M10 6 V17"));
    mark.getStyleClass().add("brand-mark");
    mark.setMinSize(36, 36);
    mark.setMaxSize(36, 36);
    statusDot.getStyleClass().add("status-dot");
    status.setGraphic(statusDot);
    status.setId("status");
    var refresh = button("Обновить", "retry", this::reload);
    var header = new HBox(12, mark, title, spacer(), status, refresh);
    header.setAlignment(Pos.CENTER_LEFT);
    header.getStyleClass().add("header");

    for (var destination : List.of(Page.HOME, Page.STATS, Page.CATALOG, Page.HISTORY)) {
      var link = button(destination.title, "nav" + destination.name(), () -> go(destination));
      link.setGraphic(icon(destination.icon));
      link.setMaxWidth(Double.MAX_VALUE);
      link.getStyleClass().add("nav-link");
      sidebar.getChildren().add(link);
      navigation.put(destination, link);
    }
    sidebar.getStyleClass().add("sidebar");
    sidebar.getChildren().add(new Separator());
    sidebar
        .getChildren()
        .add(
            sideAction(
                "Добавить книгу",
                "navAddBook",
                "M4 10 H16 M10 4 V16",
                () -> {
                  if (writing) return;
                  go(Page.CATALOG);
                  editBook(null);
                }));
    sidebar
        .getChildren()
        .add(
            sideAction(
                "Удалить книгу",
                "navDeleteBook",
                "M3 5 H17 M7 5 V3 H13 V5 M5 5 L6 17 H14 L15 5 M8 8 V14 M12 8 V14",
                () -> {
                  if (writing) return;
                  if (page == Page.DETAIL && activeBook != null && !activeBook.archived()) {
                    removeBook(activeBook);
                  } else {
                    go(Page.CATALOG);
                    showNotice(
                        "Откройте карточку книги, которую хотите удалить из каталога.", false);
                  }
                }));
    sidebar.setPrefWidth(200);
    var frame = new BorderPane(scroll, header, null, null, sidebar);
    frame.getStyleClass().add("dashboard");
    scroll.getStyleClass().add("page-scroll");
    scroll.setFitToWidth(true);
    scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    content.getStyleClass().add("page");
    notice.setWrapText(true);
    searchNotice.setWrapText(true);
    notice.setId("notice");
    var scene = new Scene(frame, 1280, 850);
    scene
        .getStylesheets()
        .add(Objects.requireNonNull(getClass().getResource("/desk.css")).toExternalForm());
    scene
        .getAccelerators()
        .put(new KeyCodeCombination(KeyCode.K, KeyCombination.SHORTCUT_DOWN), this::focusSearch);
    scene.getAccelerators().put(new KeyCodeCombination(KeyCode.F5), this::reload);
    window.setTitle("Библиотека · Рабочее место библиотекаря");
    window.setMinWidth(650);
    window.setMinHeight(550);
    window.setScene(scene);
    scroll.viewportBoundsProperty().addListener((o, a, b) -> layoutPage(b.getWidth()));
    setupSearch();
    window.show();
    render();
  }

  private void layoutPage(double width) {
    sidebar.setPrefWidth(stage.getWidth() < 850 ? 166 : 200);
    double margin = Math.max(24, (width - 1060) / 2);
    content.setPadding(new Insets(25, margin, 28, margin));
  }

  private void setupSearch() {
    query.setId("query");
    query.setPromptText("Название, автор или год издания");
    query.setAccessibleText("Поиск по названию, автору и году издания");
    query.setTextFormatter(
        new TextFormatter<>(change -> change.getControlNewText().length() <= 240 ? change : null));
    genre.setId("genreFilter");
    genre.setPromptText("Жанр");
    genre.setTextFormatter(
        new TextFormatter<>(change -> change.getControlNewText().length() <= 60 ? change : null));
    archive.setId("archiveFilter");
    query.textProperty().addListener((o, a, b) -> scheduleSearch());
    genre.textProperty().addListener((o, a, b) -> scheduleSearch());
    archive.setOnAction(e -> loadSearch());
    query.setOnAction(e -> loadSearch());
    genre.setOnAction(e -> loadSearch());
    debounce.setOnFinished(e -> loadSearch());
    matches.setId("books");
    matches.setPlaceholder(label("Начните поиск по каталогу", "muted"));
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
                double height = row.match == null ? 34 : 60;
                setMinHeight(height);
                setPrefHeight(height);
                if (row.match == null) {
                  getStyleClass().add("match-divider");
                  var line = new Separator();
                  setGraphic(new VBox(5, line, label("Нет в наличии", "muted")));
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
              && row.match != null) openBook(row.match.book().id());
        });
    matches.addEventFilter(
        javafx.scene.input.KeyEvent.KEY_PRESSED,
        e -> {
          var selected = matches.getSelectionModel().getSelectedItem();
          if (e.getCode() == KeyCode.ENTER && selected != null && selected.match != null) {
            openBook(selected.match.book().id());
            e.consume();
          }
        });
  }

  private Node matchNode(Match match) {
    var book = match.book();
    var stock = match.stock();
    var identity = new VBox(3, label(book.title(), "item-title"), label(book.subtitle(), "muted"));
    identity.setMinWidth(0);
    HBox.setHgrow(identity, Priority.ALWAYS);
    var availability =
        switch (match.availability()) {
          case UNKNOWN -> new VBox(label("Наличие неизвестно", "muted"));
          case AVAILABLE ->
              new VBox(label("В наличии  " + stock.available() + " из " + stock.total(), "mint"));
          case UNAVAILABLE ->
              new VBox(
                  3,
                  label(stock.total() == 0 ? "Нет экземпляров" : "Нет в наличии", "muted"),
                  label(
                      stock.nearestDue() == null
                          ? ""
                          : "Возврат по плану " + date(stock.nearestDue()),
                      "muted"));
        };
    availability.setAlignment(Pos.CENTER_RIGHT);
    var row = new HBox(15, identity, availability, label("›", "row-arrow"));
    row.setAlignment(Pos.CENTER_LEFT);
    row.setMinWidth(0);
    row.prefWidthProperty().bind(matches.widthProperty().subtract(44));
    return row;
  }

  private void scheduleSearch() {
    if (page != Page.HOME && page != Page.CATALOG) return;
    cancelSearch();
    matches.getItems().clear();
    matches.setPlaceholder(label("Поиск…", "muted"));
    debounce.playFromStart();
  }

  private void focusSearch() {
    if (page != Page.HOME && page != Page.CATALOG) go(Page.HOME);
    query.requestFocus();
    query.selectAll();
  }

  private void go(Page destination) {
    if (destination == Page.HISTORY) resetHistory();
    page = destination;
    render();
  }

  private void openBook(long bookId) {
    if (page != Page.DETAIL) detailOrigin = page;
    if (page != Page.DETAIL || detailId != bookId) detailCopyId = 0;
    detailId = bookId;
    page = Page.DETAIL;
    render();
  }

  private void render() {
    debounce.stop();
    cancelSearch();
    cancelPage();
    content.getChildren().clear();
    activeBook = null;
    scroll.setVvalue(0);
    navigation.forEach(
        (destination, button) ->
            button.pseudoClassStateChanged(
                javafx.css.PseudoClass.getPseudoClass("current"),
                destination == (page == Page.DETAIL ? detailOrigin : page)));
    showNotice("", false);
    switch (page) {
      case HOME, CATALOG -> renderSearchPage();
      case STATS -> renderStatisticsPage();
      case HISTORY -> renderHistoryPage();
      case DETAIL -> renderDetailPage();
    }
  }

  private void renderSearchPage() {
    var home = page == Page.HOME;
    var title = label(home ? "Поиск по библиотеке" : "Каталог книг", "page-title");
    var heading = new HBox(12, title, spacer());
    heading.setAlignment(Pos.CENTER_LEFT);
    if (!home)
      heading
          .getChildren()
          .add(writeButton("Добавить книгу", "newBook", () -> editBook(null), true));
    var searchIcon = icon("M8 3 A5 5 0 1 0 8 13 A5 5 0 1 0 8 3 M12 12 L17 17");
    var find = button("Найти", "search", this::loadSearch);
    var keys = label("Ctrl K", "shortcut");
    var field = new HBox(11, searchIcon, query, keys, find);
    field.setAlignment(Pos.CENTER_LEFT);
    field.getStyleClass().add("search-field");
    HBox.setHgrow(query, Priority.ALWAYS);
    var filters = new HBox(12, genre, archive, spacer(), matchCount);
    filters.setAlignment(Pos.CENTER_LEFT);
    var panel = card(field, filters, searchNotice, matches);
    panel.getStyleClass().add("search-card");
    content.getChildren().addAll(heading, notice, panel);
    if (home) {
      charts.getChildren().clear();
      content.getChildren().addAll(analyticsHeader("Статистика фонда", true), chartNotice, charts);
      loadAnalytics();
    }
    loadSearch();
  }

  private void loadSearch() {
    debounce.stop();
    if (page != Page.HOME && page != Page.CATALOG) return;
    cancelSearch();
    long revision = searchRevision;
    String text = query.getText(), category = genre.getText();
    boolean archived = archive.isSelected();
    searchLoading = true;
    searchFailed = false;
    setNotice(searchNotice, "", false);
    refreshStatus();
    matchCount.setText("Поиск…");
    searchTask =
        io.submit(
            () -> {
              try {
                var result = data.search(text, category, archived);
                Platform.runLater(
                    () -> {
                      if (revision != searchRevision) return;
                      searchLoading = false;
                      searchFailed = !result.warning().isEmpty();
                      showMatches(result);
                      refreshStatus();
                    });
              } catch (Exception ex) {
                Platform.runLater(
                    () -> {
                      if (revision != searchRevision) return;
                      searchLoading = false;
                      searchFailed = true;
                      matches.getItems().clear();
                      matches.setPrefHeight(112);
                      matches.setPlaceholder(label("Поиск недоступен", "muted"));
                      matchCount.setText("");
                      setNotice(searchNotice, message(ex), true);
                      refreshStatus();
                    });
              }
            });
  }

  private void showMatches(Search search) {
    var rows = FXCollections.<Row>observableArrayList();
    boolean divided = false;
    for (var match : search.matches()) {
      if (!divided && match.availability() == Availability.UNAVAILABLE) {
        if (!rows.isEmpty()) rows.add(new Row(null));
        divided = true;
      }
      rows.add(new Row(match));
    }
    matches.setItems(rows);
    matches.getSelectionModel().clearSelection();
    int rowsHeight = search.matches().size() * 60;
    if (rows.size() > search.matches().size()) rowsHeight += 34;
    matches.setPrefHeight(Math.max(103, Math.min(244, rowsHeight + 4)));
    matches.setPlaceholder(label("Ничего не найдено", "muted"));
    matchCount.setText("Найдено  " + search.matches().size());
    setNotice(searchNotice, search.warning(), searchFailed);
  }

  private HBox analyticsHeader(String title, boolean overview) {
    var heading = new HBox(12, label(title, overview ? "section-title" : "page-title"), spacer());
    var period = new ComboBox<Integer>(FXCollections.observableArrayList(7, 30, 90));
    period.setId("period");
    period.setAccessibleText("Период статистики в днях");
    period.setConverter(
        new javafx.util.StringConverter<>() {
          @Override
          public String toString(Integer value) {
            return value == null ? "" : value + " дней";
          }

          @Override
          public Integer fromString(String value) {
            throw new UnsupportedOperationException();
          }
        });
    period.setValue(days);
    period.setOnAction(
        e -> {
          days = period.getValue();
          loadAnalytics();
        });
    heading.getChildren().add(period);
    if (overview) heading.getChildren().add(button("Подробнее", "allStats", () -> go(Page.STATS)));
    heading.setAlignment(Pos.CENTER_LEFT);
    return heading;
  }

  private void renderStatisticsPage() {
    charts.getChildren().clear();
    content.getChildren().addAll(analyticsHeader("Статистика", false), notice, chartNotice, charts);
    loadAnalytics();
  }

  private void loadAnalytics() {
    boolean complete = page == Page.STATS;
    int period = days;
    chartStatus("Загрузка статистики…");
    read(
        () -> data.statistics(period, complete),
        result -> {
          chartStatus(result.warning());
          pageFailed = !result.warning().isEmpty();
          var stats = result.statistics();
          var chartGrid = new GridPane();
          chartGrid.setId("chartGrid");
          chartGrid.setHgap(16);
          chartGrid.setVgap(16);
          var trend = DashboardCharts.trend(stats.days());
          var stock = DashboardCharts.stock(stats.stock());
          final Consumer<Boolean> arrange =
              wide -> {
                chartGrid.getChildren().clear();
                chartGrid.getColumnConstraints().setAll(column(wide ? 55 : 100));
                if (wide) chartGrid.getColumnConstraints().add(column(45));
                chartGrid.add(trend, 0, 0);
                chartGrid.add(stock, wide ? 1 : 0, wide ? 0 : 1);
              };
          chartGrid
              .widthProperty()
              .addListener(
                  (o, a, b) -> {
                    boolean wide = b.doubleValue() >= 710;
                    if (wide != (chartGrid.getColumnConstraints().size() == 2))
                      arrange.accept(wide);
                  });
          arrange.accept(
              content.getWidth() - content.getPadding().getLeft() - content.getPadding().getRight()
                  >= 710);
          charts.getChildren().setAll(chartGrid);
          if (complete) {
            var popular = card(label("Чаще всего выдавали", "section-title"));
            if (stats.popular().isEmpty())
              popular.getChildren().add(label("За этот период выдач не было", "muted"));
            for (var entry : stats.popular()) {
              var book = result.books().get(entry.bookId());
              var key = LibraryData.editionTitle(result.books(), entry.bookId());
              var line = DashboardCharts.keyValue(key, entry.issued(), "muted");
              if (book != null) {
                var open = button("Открыть", "", () -> openBook(book.id()));
                line.getChildren().add(open);
              }
              popular.getChildren().add(line);
            }
            charts.getChildren().add(popular);
          }
        },
        error -> {
          charts.getChildren().clear();
          chartStatus(error);
        });
  }

  private void chartStatus(String message) {
    chartNotice.setText(message);
    chartNotice.setWrapText(true);
    chartNotice.setVisible(!message.isEmpty());
    chartNotice.setManaged(!message.isEmpty());
  }

  private void renderDetailPage() {
    var back = button("‹  " + detailOrigin.title, "closeBook", () -> go(detailOrigin));
    var panel = new VBox(16, label("Загрузка карточки…", "muted"));
    content.getChildren().addAll(back, notice, panel);
    long id = detailId;
    read(
        () -> data.detail(id),
        info -> showDetail(panel, info),
        error -> {
          panel.getChildren().clear();
          showNotice(error, true);
        });
  }

  private void showDetail(VBox panel, Detail info) {
    var book = info.book();
    activeBook = book;
    var title = label(book.title(), "page-title");
    title.setWrapText(true);
    var bookHeader = card(title, label(book.subtitle(), "muted"));
    if (book.archived()) bookHeader.getChildren().add(label("В архиве", "muted"));
    else
      bookHeader
          .getChildren()
          .add(
              new HBox(
                  8,
                  writeButton("Изменить", "editBook", () -> editBook(book), false),
                  writeButton(
                      "Удалить из каталога", "archiveBook", () -> removeBook(book), false)));
    panel.getChildren().setAll(bookHeader);
    if (!info.warning().isEmpty()) {
      pageFailed = true;
      showNotice(info.warning(), true);
      return;
    }
    var copies = new ListView<Copy>(FXCollections.observableArrayList(info.copies()));
    copies.setId("copies");
    copies.setPlaceholder(label("Экземпляров пока нет", "muted"));
    copies.setFixedCellSize(47);
    copies.setPrefHeight(Math.max(100, Math.min(236, info.copies().size() * 47 + 4)));
    copies.setCellFactory(
        view ->
            new ListCell<>() {
              @Override
              protected void updateItem(Copy copy, boolean empty) {
                super.updateItem(copy, empty);
                if (empty || copy == null) {
                  setGraphic(null);
                  return;
                }
                var copyState = copy.free() ? "Доступен" : "На руках до " + date(copy.dueOn());
                setGraphic(
                    new VBox(
                        1,
                        label(copy.inventory(), "item-title"),
                        label(copyState, copy.free() ? "mint" : "muted")));
              }
            });
    var register = writeButton("Добавить экземпляр", "newCopy", () -> registerCopy(book), false);
    register.setDisable(book.archived() || writing);
    var issue =
        writeButton(
            "Выдать", "issue", () -> issue(copies.getSelectionModel().getSelectedItem()), true);
    var receive =
        writeButton(
            "Принять возврат",
            "receive",
            () -> receive(copies.getSelectionModel().getSelectedItem()),
            false);
    Runnable adjust =
        () -> {
          var copy = copies.getSelectionModel().getSelectedItem();
          issue.setDisable(writing || copy == null || !copy.free());
          receive.setDisable(writing || copy == null || copy.free());
        };
    copies
        .getSelectionModel()
        .selectedItemProperty()
        .addListener(
            (o, a, b) -> {
              if (b != null) detailCopyId = b.id();
              adjust.run();
            });
    var rememberedCopy = info.copies().stream().filter(c -> c.id() == detailCopyId).findFirst();
    if (rememberedCopy.isPresent()) copies.getSelectionModel().select(rememberedCopy.get());
    else copies.getSelectionModel().selectFirst();
    adjust.run();
    long free = info.copies().stream().filter(Copy::free).count();
    var inventory =
        card(
            new HBox(
                12,
                label("Экземпляры", "section-title"),
                spacer(),
                label("Доступно  " + free + " из " + info.copies().size(), "mint")),
            copies,
            new FlowPane(8, 8, register, issue, receive));
    var history =
        card(
            new HBox(
                12,
                label("Последние выдачи", "section-title"),
                spacer(),
                button(
                    "Вся история книги",
                    "bookHistory",
                    () -> {
                      resetHistory();
                      historyBookId = book.id();
                      historyBookTitle = book.title();
                      page = Page.HISTORY;
                      render();
                    })));
    if (info.history().isEmpty())
      history.getChildren().add(label("Выдач этой книги пока нет", "muted"));
    for (var entry : info.history())
      history
          .getChildren()
          .add(
              new HBox(
                  8,
                  label(
                      entry.inventory()
                          + "  ·  Билет "
                          + entry.ticket()
                          + "  ·  "
                          + date(entry.issuedOn()),
                      "muted"),
                  spacer(),
                  label(
                      entry.state(),
                      entry.state().equals("Просрочен") ? "warning-text" : "strong")));
    panel.getChildren().addAll(inventory, history);
  }

  private void renderHistoryPage() {
    var filters = new ComboBox<>(FXCollections.observableArrayList(HistoryFilter.values()));
    filters.setId("historyFilter");
    filters.setAccessibleText("Состояние выдачи");
    filters.setValue(historyFilter);
    filters.setOnAction(
        e -> {
          historyFilter = filters.getValue();
          historyBefore = 0;
          historyPages.clear();
          render();
        });
    var heading = new HBox(12, label("История выдач", "page-title"), spacer(), filters);
    heading.setAlignment(Pos.CENTER_LEFT);
    content.getChildren().addAll(heading, notice);
    if (historyBookId != 0)
      content
          .getChildren()
          .add(
              card(
                  new HBox(
                      10,
                      label(historyBookTitle, "section-title"),
                      spacer(),
                      button("Все книги", "clearHistoryBook", () -> go(Page.HISTORY)))));
    var tablePanel = card(label("Загрузка истории…", "muted"));
    content.getChildren().add(tablePanel);
    long bookId = historyBookId, cursor = historyBefore;
    var filter = historyFilter.name();
    read(
        () -> data.history(bookId, filter, cursor),
        result -> showHistory(tablePanel, result),
        error -> {
          tablePanel.getChildren().setAll(label("История недоступна", "muted"));
          showNotice(error, true);
        });
  }

  private void showHistory(VBox panel, History history) {
    pageFailed = !history.warning().isEmpty();
    showNotice(history.warning(), pageFailed);
    var table = new TableView<>(FXCollections.observableArrayList(history.entries()));
    table.setId("loanHistory");
    table.setPlaceholder(label("Выдач по этим условиям нет", "muted"));
    table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
    table.setFixedCellSize(37);
    table.setPrefHeight(Math.clamp(31 + history.entries().size() * 37 + 4, 146, 475));
    table
        .getColumns()
        .add(
            historyColumn(
                "Книга", entry -> LibraryData.editionTitle(history.books(), entry.bookId()), 160));
    table.getColumns().add(historyColumn("Экземпляр", Entry::inventory, 70));
    table.getColumns().add(historyColumn("Билет", Entry::ticket, 62));
    table.getColumns().add(historyColumn("Выдача", e -> date(e.issuedOn()), 79));
    table.getColumns().add(historyColumn("Вернуть до", e -> date(e.dueOn()), 79));
    table.getColumns().add(historyColumn("Возврат", e -> date(e.returnedOn()), 79));
    table.getColumns().add(historyColumn("Статус", Entry::state, 92));
    table.setRowFactory(
        ignored -> {
          var row = new TableRow<Entry>();
          row.setOnMouseClicked(
              e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) openBook(row.getItem().bookId());
              });
          return row;
        });
    var previous =
        button(
            "Назад",
            "previousHistory",
            () -> {
              historyBefore = historyPages.pop();
              render();
            });
    previous.setDisable(historyPages.isEmpty());
    var next =
        button(
            "Далее",
            "nextHistory",
            () -> {
              historyPages.push(historyBefore);
              historyBefore = history.entries().getLast().id();
              render();
            });
    next.setDisable(!history.hasMore());
    panel
        .getChildren()
        .setAll(
            table,
            new HBox(8, previous, label("Страница " + (historyPages.size() + 1), "muted"), next));
  }

  private static TableColumn<Entry, String> historyColumn(
      String name, java.util.function.Function<Entry, String> value, double width) {
    var column = new TableColumn<Entry, String>(name);
    column.setPrefWidth(width);
    column.setSortable(false);
    column.setCellValueFactory(e -> new ReadOnlyStringWrapper(value.apply(e.getValue())));
    return column;
  }

  private void resetHistory() {
    historyBookId = 0;
    historyBefore = 0;
    historyPages.clear();
    historyFilter = HistoryFilter.ALL;
  }

  private void editBook(Book book) {
    var fields = new LinkedHashMap<String, String>();
    fields.put("title", "Название");
    fields.put("author", "Автор");
    fields.put("publicationYear", "Год издания");
    fields.put("genre", "Жанр");
    var initial =
        book == null
            ? Map.<String, String>of()
            : Map.of(
                "title",
                book.title(),
                "author",
                book.author(),
                "genre",
                book.genre(),
                "publicationYear",
                Objects.toString(book.publicationYear(), ""));
    Forms.fields(
            stage,
            book == null ? "Добавить книгу" : "Изменить карточку",
            "Сохранить",
            fields,
            initial,
            Map.of("title", 180, "author", 120, "publicationYear", 4, "genre", 60),
            false)
        .ifPresent(
            values -> {
              var details = new HashMap<String, Object>(values);
              var year = values.get("publicationYear");
              details.put("publicationYear", year.isEmpty() ? null : Integer.valueOf(year));
              write(
                  () -> data.save(book, details),
                  saved -> openBook(saved.id()),
                  "Карточка сохранена");
            });
  }

  private void removeBook(Book book) {
    if (confirm(
        "Удалить книгу из каталога?",
        "«" + book.title() + "» будет перемещена в архив. Экземпляры и история выдач сохранятся."))
      write(() -> data.archive(book), ignored -> render(), "Карточка перемещена в архив");
  }

  private void registerCopy(Book book) {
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
                write(
                    () -> data.register(book, values.get("inventory")),
                    ignored -> render(),
                    "Экземпляр добавлен"));
  }

  private void issue(Copy copy) {
    Forms.fields(
            stage,
            "Выдать экземпляр " + copy.inventory(),
            "Выдать",
            Map.of("ticket", "Номер билета"),
            Map.of(),
            Map.of("ticket", 32),
            true)
        .ifPresent(
            fields ->
                write(() -> data.issue(copy, fields), ignored -> render(), "Выдача оформлена"));
  }

  private void receive(Copy copy) {
    if (confirm("Принять возврат?", copy.inventory() + "  ·  Билет " + copy.ticket()))
      write(() -> data.receive(copy), ignored -> render(), "Возврат зарегистрирован");
  }

  private boolean confirm(String title, String message) {
    var dialog = new Alert(Alert.AlertType.CONFIRMATION, message, ButtonType.OK, ButtonType.CANCEL);
    dialog.initOwner(stage);
    dialog.setHeaderText(title);
    dialog.setTitle(title);
    Forms.style(dialog.getDialogPane(), stage);
    ((Button) dialog.getDialogPane().lookupButton(ButtonType.CANCEL)).setText("Отмена");
    ((Button) dialog.getDialogPane().lookupButton(ButtonType.OK)).setText("Подтвердить");
    return dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
  }

  private void reload() {
    if (page == Page.HOME || page == Page.CATALOG) {
      loadSearch();
      if (page == Page.HOME) loadAnalytics();
    } else render();
  }

  private void cancelSearch() {
    ++searchRevision;
    if (searchTask != null) searchTask.cancel(true);
    searchLoading = searchFailed = false;
  }

  private void cancelPage() {
    ++pageRevision;
    if (pageTask != null) pageTask.cancel(true);
    pageLoading = pageFailed = false;
  }

  private <T> void read(Callable<T> work, Consumer<T> success, Consumer<String> failure) {
    cancelPage();
    long revision = pageRevision;
    pageLoading = true;
    refreshStatus();
    pageTask =
        io.submit(
            () -> {
              try {
                var result = work.call();
                Platform.runLater(
                    () -> {
                      if (revision != pageRevision) return;
                      pageLoading = false;
                      success.accept(result);
                      refreshStatus();
                    });
              } catch (Exception ex) {
                Platform.runLater(
                    () -> {
                      if (revision != pageRevision) return;
                      pageLoading = false;
                      pageFailed = true;
                      failure.accept(message(ex));
                      refreshStatus();
                    });
              }
            });
  }

  private <T> void write(Callable<T> work, Consumer<T> success, String completion) {
    if (writing) return;
    writing = true;
    var origin = page;
    var bookId = detailId;
    showNotice("Сохранение…", false);
    setWritesDisabled(true);
    io.submit(
        () -> {
          try {
            var result = work.call();
            Platform.runLater(
                () -> {
                  writing = false;
                  if (page == origin && (page != Page.DETAIL || detailId == bookId))
                    success.accept(result);
                  else reload();
                  showNotice(completion, false);
                });
          } catch (Exception ex) {
            Platform.runLater(
                () -> {
                  writing = false;
                  reload();
                  showNotice(message(ex) + " Проверьте обновлённые данные перед повтором.", true);
                });
          }
        });
  }

  private void setWritesDisabled(boolean disabled) {
    content.lookupAll(".write-action").forEach(control -> control.setDisable(disabled));
  }

  private void refreshStatus() {
    var partial = pageFailed || searchFailed;
    status.setText(
        pageLoading || searchLoading ? "Обмен данными" : partial ? "Проверьте связь" : "На связи");
    status.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("offline"), partial);
  }

  private void showNotice(String message, boolean warning) {
    setNotice(notice, message, warning);
  }

  private static void setNotice(Label label, String message, boolean warning) {
    label.setText(message);
    label.setVisible(!message.isEmpty());
    label.setManaged(!message.isEmpty());
    label.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("warning"), warning);
  }

  private static String message(Exception ex) {
    return ex.getMessage() == null ? "Не удалось получить ответ сервиса." : ex.getMessage();
  }

  private Button writeButton(String text, String id, Runnable work, boolean primary) {
    var button = button(text, id, work);
    button.getStyleClass().add("write-action");
    if (primary) button.getStyleClass().add("primary");
    button.setDisable(writing);
    return button;
  }

  static Label label(String text, String style) {
    var label = new Label(text);
    label.getStyleClass().add(style);
    return label;
  }

  static Region spacer() {
    var space = new Region();
    HBox.setHgrow(space, Priority.ALWAYS);
    return space;
  }

  static VBox card(Node... children) {
    var card = new VBox(10, children);
    card.getStyleClass().add("card");
    card.setMinWidth(0);
    return card;
  }

  private static ColumnConstraints column(double percent) {
    var column = new ColumnConstraints();
    column.setMinWidth(0);
    column.setPercentWidth(percent);
    return column;
  }

  private static SVGPath icon(String path) {
    var icon = new SVGPath();
    icon.setContent(path);
    icon.getStyleClass().add("glyph");
    return icon;
  }

  private static Button sideAction(String text, String id, String path, Runnable action) {
    var link = button(text, id, action);
    link.setGraphic(icon(path));
    link.getStyleClass().add("nav-link");
    link.setMaxWidth(Double.MAX_VALUE);
    return link;
  }

  private static Button button(String text, String id, Runnable action) {
    var button = new Button(text);
    if (!id.isEmpty()) button.setId(id);
    button.setOnAction(e -> action.run());
    return button;
  }

  @Override
  public void stop() {
    debounce.stop();
    io.shutdownNow();
  }
}
