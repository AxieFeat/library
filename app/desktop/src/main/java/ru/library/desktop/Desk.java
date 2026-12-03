package ru.library.desktop;

import static ru.library.desktop.LibraryData.*;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.*;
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

  private final LibraryData data = new LibraryData();
  private final ExecutorService io = Executors.newFixedThreadPool(3);
  private final PauseTransition debounce = new PauseTransition(Duration.millis(260));
  private final VBox content = new VBox(17);
  private final ScrollPane scroll = new ScrollPane(content);
  private final Label notice = label("", "notice");
  private final VBox charts = new VBox(16);
  private final Label chartNotice = label("", "muted");
  private final BookSearch searchView =
      new BookSearch(this::loadSearch, this::scheduleSearch, this::openBook);
  private final Deque<Book> recent = new ArrayDeque<>();
  private final ConnectionMonitor connection =
      new ConnectionMonitor(data, this::onConnectionChange);
  private WorkspaceShell shell;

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
  private Future<?> pageTask;
  private Future<?> searchTask;
  private long pageRevision;
  private long searchRevision;
  private Stage stage;

  @Override
  public void start(Stage window) {
    stage = window;
    shell =
        new WorkspaceShell(
            content,
            scroll,
            () -> {
              connection.probe();
              reload();
            },
            this::focusSearch);
    addNavigation("Работа с фондом", Page.HOME, Page.CATALOG, Page.HISTORY);
    addNavigation("Аналитика", Page.STATS);
    shell.group("Действия");
    shell.addLink(
        "Добавить книгу",
        "navAddBook",
        "M4 10 H16 M10 4 V16",
        () -> {
          if (writing) return;
          go(Page.CATALOG);
          editBook(null);
        });
    shell.addLink(
        "Удалить книгу",
        "navDeleteBook",
        "M3 5 H17 M7 5 V3 H13 V5 M5 5 L6 17 H14 L15 5 M8 8 V14 M12 8 V14",
        () -> {
          if (writing) return;
          if (page == Page.DETAIL && activeBook != null && !activeBook.archived()) {
            removeBook(activeBook);
          } else {
            go(Page.CATALOG);
            showNotice("Откройте карточку книги, которую хотите удалить из каталога.", false);
          }
        });

    notice.setWrapText(true);
    notice.setId("notice");
    var scene = new Scene(shell, 1280, 850);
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
    debounce.setOnFinished(e -> loadSearch());
    window.show();
    render();
    connection.start();
  }

  private void addNavigation(String group, Page... pages) {
    shell.group(group);
    for (var destination : pages) {
      var link =
          shell.addLink(
              destination.title,
              "nav" + destination.name(),
              destination.icon,
              () -> go(destination));
      navigation.put(destination, link);
    }
  }

  private void onConnectionChange(
      ConnectionMonitor.State previous, ConnectionMonitor.State current) {
    if (!current.healthy()) {
      shell.showConnection(
          "Связь прервана", current.description() + " Проверка повторится автоматически.", true);
    } else if (previous != null && !previous.healthy()) {
      shell.showConnection("Связь восстановлена", "Данные текущего раздела обновляются.", false);
      if (!writing) reload();
    }
  }

  private void scheduleSearch() {
    if (page != Page.HOME && page != Page.CATALOG) return;
    cancelSearch();
    searchLoading = true;
    searchView.loading(true);
    refreshStatus();
    debounce.playFromStart();
  }

  private void focusSearch() {
    if (page != Page.HOME && page != Page.CATALOG) go(Page.HOME);
    searchView.focus();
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
    shell.location(page == Page.DETAIL ? detailOrigin.title + "  /  Карточка" : page.title);
    showNotice("", false);
    switch (page) {
      case HOME, CATALOG -> renderSearchPage();
      case STATS -> renderStatisticsPage();
      case HISTORY -> renderHistoryPage();
      case DETAIL -> renderDetailPage();
    }
  }

  private void renderSearchPage() {
    boolean home = page == Page.HOME;
    var title = label(home ? "Поиск по библиотеке" : "Каталог книг", "page-title");
    if (home) {
      var hero =
          new VBox(
              7, title, label("Ищите издания, проверяйте наличие и открывайте карточки.", "muted"));
      hero.getStyleClass().add("search-hero");
      hero.setAlignment(Pos.CENTER);
      content.getChildren().add(hero);
    } else {
      var heading =
          new HBox(
              12,
              title,
              spacer(),
              writeButton("Добавить книгу", "newBook", () -> editBook(null), true));
      heading.setAlignment(Pos.CENTER_LEFT);
      content.getChildren().add(heading);
    }
    content.getChildren().addAll(notice, searchView.view(!home));
    if (home) {
      charts.getChildren().clear();
      content.getChildren().addAll(analyticsHeader("Статистика фонда", true), chartNotice, charts);
      if (!recent.isEmpty()) content.getChildren().add(recentBooks());
      loadAnalytics();
    }
    loadSearch();
  }

  private VBox recentBooks() {
    var group = new VBox(9, label("Недавно открытые книги", "section-title"));
    var links = new FlowPane(8, 8);
    for (var book : recent) {
      var title = LibraryData.editionTitle(Map.of(book.id(), book), book.id());
      var link = button(title + "  ›", "recentBook" + book.id(), () -> openBook(book.id()));
      link.getStyleClass().add("recent-book");
      links.getChildren().add(link);
    }
    group.getChildren().add(links);
    return group;
  }

  private void loadSearch() {
    debounce.stop();
    if (page != Page.HOME && page != Page.CATALOG) return;
    cancelSearch();
    long revision = searchRevision;
    var criteria = searchView.criteria();
    searchLoading = true;
    searchView.loading(false);
    refreshStatus();
    searchTask =
        io.submit(
            () -> {
              try {
                var result = data.search(criteria.query(), criteria.genre(), criteria.archived());
                Platform.runLater(
                    () -> {
                      if (revision != searchRevision) return;
                      searchLoading = false;
                      searchView.display(result);
                      refreshStatus();
                    });
              } catch (Exception ex) {
                Platform.runLater(
                    () -> {
                      if (revision != searchRevision) return;
                      searchLoading = false;
                      searchView.failure(message(ex));
                      refreshStatus();
                    });
              }
            });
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
          var stats = result.statistics();
          var chartGrid =
              new ResponsiveColumns(
                  DashboardCharts.trend(stats.days()),
                  DashboardCharts.stock(stats.stock()),
                  62,
                  710);
          chartGrid.setId("chartGrid");
          charts.getChildren().setAll(chartGrid);
          if (complete) {
            var popular = card(label("Чаще всего выдавали", "section-title"));
            popular.setId("popularBooks");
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
    if (detailOrigin != Page.DETAIL) {
      recent.removeIf(item -> item.id() == book.id());
      recent.addFirst(book);
      if (recent.size() > 5) recent.removeLast();
    }
    shell.location(detailOrigin.title + "  /  " + book.title());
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
    panel.getChildren().add(new ResponsiveColumns(inventory, history, 57, 840));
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
    showNotice(history.warning(), !history.warning().isEmpty());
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
    searchLoading = false;
  }

  private void cancelPage() {
    ++pageRevision;
    if (pageTask != null) pageTask.cancel(true);
    pageLoading = false;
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
                      failure.accept(message(ex));
                      refreshStatus();
                    });
              }
            });
  }

  private <T> void write(Callable<T> work, Consumer<T> success, String completion) {
    if (writing) return;
    writing = true;
    refreshStatus();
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
    shell.setBusy(pageLoading || searchLoading || writing);
  }

  private void showNotice(String message, boolean warning) {
    setNotice(notice, message, warning);
  }

  static void setNotice(Label label, String message, boolean warning) {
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

  static SVGPath icon(String path) {
    var icon = new SVGPath();
    icon.setContent(path);
    icon.getStyleClass().add("glyph");
    return icon;
  }

  static Button button(String text, String id, Runnable action) {
    var button = new Button(text);
    if (!id.isEmpty()) button.setId(id);
    button.setOnAction(e -> action.run());
    return button;
  }

  @Override
  public void stop() {
    debounce.stop();
    connection.close();
    io.shutdownNow();
  }
}
