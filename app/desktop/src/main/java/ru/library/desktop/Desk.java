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
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.ParallelTransition;
import javafx.animation.PauseTransition;
import javafx.animation.TranslateTransition;
import javafx.application.Application;
import javafx.application.Platform;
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
    HOME("Обзор", Icons.HOME),
    STATS("Статистика", Icons.STATS),
    CATALOG("Каталог", Icons.CATALOG),
    HISTORY("История выдач", Icons.CLOCK),
    READERS("Читатели", Icons.USER),
    READER_DETAIL("Читательский билет", ""),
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

  private final LibraryBackend data;
  private final ExecutorService io = Executors.newFixedThreadPool(3);
  private final PauseTransition debounce = new PauseTransition(Duration.millis(260));
  private final VBox content = new VBox(24);
  private final ScrollPane scroll = new ScrollPane(content);
  private final SmoothPageScroll pageScroll = new SmoothPageScroll(scroll);
  private final Label notice = label("", "notice");
  private final VBox charts = new VBox(16);
  private final VBox stockPanel = new VBox();
  private final VBox overviewTrend = new VBox();
  private final Label chartNotice = label("", "muted");
  private Totals lastStock;
  private PopularView popularView;
  private final BookSearch homeSearch =
      new BookSearch(this::loadSearch, this::scheduleSearch, this::openBook);
  private final BookSearch catalogSearch =
      new BookSearch(this::loadSearch, this::scheduleSearch, this::openBook);
  private final Deque<Book> recent = new ArrayDeque<>();
  private final ConnectionMonitor connection;
  private WorkspaceShell shell;

  private final Map<Page, Button> navigation = new LinkedHashMap<>();
  private Page page = Page.HOME;
  private Page detailOrigin = Page.HOME;

  private record NavigationState(
      Page page,
      Page detailOrigin,
      long detailId,
      long detailCopyId,
      long readerId,
      DateRangePicker.Range readerPeriod,
      DateRangePicker.Range analyticsRange,
      TableState table,
      HistoryFilter filter,
      DateRangePicker.Range historyDates) {}

  private record ColumnSort(int index, TableColumn.SortType direction) {}

  private record TableState(int page, int size, String query, java.util.List<ColumnSort> sorting) {
    static TableState capture(PaginationBar.Model pager, String query, TableView<?> table) {
      return new TableState(
          Math.max(1, pager.page()),
          pager.size(),
          query,
          table.getSortOrder().stream()
              .map(c -> new ColumnSort(table.getColumns().indexOf(c), c.getSortType()))
              .toList());
    }

    PaginationBar.Model pager() {
      var model = new PaginationBar.Model(page, size);
      model.commit(); // Clamp to the last existing page once the refreshed count arrives.
      return model;
    }

    <T> void restoreSort(TableView<T> table) {
      for (var sort : sorting) {
        if (sort.index() < 0 || sort.index() >= table.getColumns().size()) continue;
        var column = table.getColumns().get(sort.index());
        column.setSortType(sort.direction());
        table.getSortOrder().add(column);
      }
    }
  }

  private NavigationState returning;
  private PaginationBar.Model readerPager;
  private TableView<ReaderSummary> readerTable;

  private final Deque<NavigationState> backStack = new ArrayDeque<>();
  private Book activeBook;
  private HistoryFilter historyFilter = HistoryFilter.ALL;
  private long detailId;
  private long detailCopyId;
  private int historyPage = 1;
  private int historyPageSize = 50;
  private String historyQuery = "";
  private DateRangePicker.Range historyRange;
  private DateRangePicker.Range range = DateRangePicker.Range.last(7);
  private DateRangePicker analyticsPeriod;
  private long readerId;
  private DateRangePicker.Range readerPeriod = DateRangePicker.Range.last(30);
  private String readerQuery = "";
  private int readersPage = 1;
  private int readersPageSize = 50;
  private TextField activeSearch;
  private HistoryView historyView;
  private Runnable refreshReaderDirectory;
  private Runnable refreshDetail;
  private boolean writing;
  private final javafx.beans.property.BooleanProperty writeLock =
      new javafx.beans.property.SimpleBooleanProperty(false);
  private boolean pageLoading;
  private boolean searchLoading;
  private Future<?> pageTask;
  private Future<?> searchTask;
  private long pageRevision;
  private long searchRevision;
  private Stage stage;
  private String lastGreeting;

  public Desk() {
    this(new LibraryData());
  }

  Desk(LibraryBackend data) {
    this.data = Objects.requireNonNull(data);
    this.connection = new ConnectionMonitor(data, this::onConnectionChange);
  }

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
            });
    addNavigation("", Page.HOME);
    addNavigation("Работа с фондом", Page.CATALOG, Page.HISTORY, Page.READERS);
    addNavigation("Аналитика", Page.STATS);
    shell.group("Действия");
    shell.addLink(
        "Добавить книгу",
        "navAddBook",
        Icons.ADD,
        () -> {
          if (writing) return;
          go(Page.CATALOG);
          editBook(null);
        });
    var deleteLink =
        shell.addLink(
            "Удалить книгу",
            "navDeleteBook",
            Icons.DELETE,
            () -> {
              if (writing) return;
              if (page == Page.DETAIL && activeBook != null && !activeBook.archived()) {
                removeBook(activeBook);
              } else {
                go(Page.CATALOG);
                showNotice("Откройте карточку книги, которую хотите удалить из каталога.", false);
              }
            });
    deleteLink.getStyleClass().add("danger-link");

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
    scene.addEventHandler(
        javafx.scene.input.KeyEvent.KEY_PRESSED,
        event -> {
          if (event.getCode() != KeyCode.ESCAPE || event.isConsumed()) return;
          var popup =
              javafx.stage.Window.getWindows().stream()
                  .filter(w -> w instanceof javafx.stage.PopupWindow && w.isShowing())
                  .map(w -> (javafx.stage.PopupWindow) w)
                  .toList();
          if (!popup.isEmpty()) popup.getLast().hide();
          else if (!CursorHint.hideActive()) goBack();
          event.consume();
        });
    window.setTitle("Библиотека · Рабочее место библиотекаря");
    for (int size : new int[] {16, 24, 32, 48, 64, 128, 256}) {
      var logo = new SVGPath();
      logo.setContent(Icons.BRAND);
      logo.setFill(javafx.scene.paint.Color.web("#f48120"));
      var snapshot = new javafx.scene.SnapshotParameters();
      snapshot.setFill(javafx.scene.paint.Color.TRANSPARENT);
      double scale = size / 20.0;
      snapshot.setTransform(javafx.scene.transform.Transform.scale(scale, scale));
      snapshot.setViewport(new javafx.geometry.Rectangle2D(0, 0, size, size));
      window
          .getIcons()
          .add(logo.snapshot(snapshot, new javafx.scene.image.WritableImage(size, size)));
    }
    window.setMinWidth(650);
    window.setMinHeight(550);
    window.setScene(scene);
    debounce.setOnFinished(e -> loadSearch());
    window.show();
    render();
    connection.start();
  }

  private void addNavigation(String group, Page... pages) {
    if (!group.isEmpty()) shell.group(group);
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
    searchView().loading(true);
    refreshStatus();
    debounce.playFromStart();
  }

  private void focusSearch() {
    if (activeSearch != null) {
      activeSearch.requestFocus();
      activeSearch.selectAll();
      return;
    }
    if (page != Page.HOME && page != Page.CATALOG) go(Page.HOME);
    searchView().focus();
  }

  private BookSearch searchView() {
    return page == Page.CATALOG ? catalogSearch : homeSearch;
  }

  private void go(Page destination) {
    if (page == destination) return;
    rememberNavigation();
    if (destination == Page.HISTORY) resetHistory();
    page = destination;
    render();
  }

  private void openBook(long bookId) {
    if (page == Page.DETAIL && detailId == bookId) return;
    rememberNavigation();
    if (page != Page.DETAIL) detailOrigin = page;
    if (page != Page.DETAIL || detailId != bookId) detailCopyId = 0;
    detailId = bookId;
    page = Page.DETAIL;
    render();
  }

  private void rememberNavigation() {
    TableState table =
        historyView != null
            ? TableState.capture(
                historyView.pager, historyView.highlightQuery.get(), historyView.table)
            : popularView != null
                ? TableState.capture(
                    popularView.pager, popularView.search.getText(), popularView.table)
                : readerPager != null
                    ? TableState.capture(readerPager, readerQuery, readerTable)
                    : null;
    backStack.addLast(
        new NavigationState(
            page,
            detailOrigin,
            detailId,
            detailCopyId,
            readerId,
            readerPeriod,
            range,
            table,
            historyView == null ? HistoryFilter.ALL : historyView.filter,
            historyView == null ? null : historyView.selectedRange));
    returning = null;
    if (backStack.size() > 80) backStack.removeFirst();
  }

  private void goBack() {
    var previous = backStack.pollLast();
    if (previous == null) return;
    page = previous.page();
    detailOrigin = previous.detailOrigin();
    detailId = previous.detailId();
    detailCopyId = previous.detailCopyId();
    readerId = previous.readerId();
    readerPeriod = previous.readerPeriod();
    range = previous.analyticsRange();
    returning = previous;
    render();
  }

  private void render() {
    CursorHint.hideActive();
    pageScroll.stop();
    content.setOpacity(1);
    homeSearch.dismiss();
    catalogSearch.dismiss();
    debounce.stop();
    cancelSearch();
    cancelPage();
    activeSearch = null;
    popularView = null;
    historyView = null;
    readerPager = null;
    readerTable = null;
    refreshReaderDirectory = null;
    refreshDetail = null;
    content.getChildren().clear();
    scroll.setFitToHeight(
        page != Page.HOME
            && page != Page.STATS
            && page != Page.DETAIL
            && page != Page.READER_DETAIL);
    shell.home(page == Page.HOME);
    activeBook = null;
    scroll.setVvalue(0);
    navigation.forEach(
        (destination, button) ->
            button.pseudoClassStateChanged(
                javafx.css.PseudoClass.getPseudoClass("current"),
                destination
                    == (page == Page.READER_DETAIL
                            || (page == Page.DETAIL && detailOrigin == Page.READER_DETAIL)
                        ? Page.READERS
                        : page == Page.DETAIL ? detailOrigin : page)));
    shell.location(
        page == Page.DETAIL
            ? detailOrigin.title + "  /  Карточка"
            : page == Page.HOME ? "" : page.title);
    showNotice("", false);
    switch (page) {
      case HOME, CATALOG -> renderSearchPage();
      case STATS -> renderStatisticsPage();
      case HISTORY -> renderHistoryPage();
      case DETAIL -> renderDetailPage();
      case READERS -> renderReadersPage();
      case READER_DETAIL -> renderReaderDetail();
    }
    content.requestFocus();
  }

  private void renderSearchPage() {
    boolean home = page == Page.HOME;
    if (home) {
      lastGreeting = HomeGreeting.next(java.time.LocalTime.now(), lastGreeting);
      var greeting = label(lastGreeting, "hero-title");
      greeting.setId("homeGreeting");
      var hero = new VBox(greeting);
      hero.getStyleClass().add("search-hero");
      hero.setAlignment(Pos.CENTER);
      content.getChildren().add(hero);
      revealHome(greeting, 40, 650, 6);
    } else {
      content
          .getChildren()
          .add(
              pageHeader(
                  "Каталог книг",
                  "Управляйте изданиями и проверяйте наличие экземпляров.",
                  writeButton("Добавить книгу", "newBook", () -> editBook(null), true)));
    }
    content.getChildren().addAll(notice, searchView().view(!home));
    if (home) {
      charts.getChildren().clear();
      overviewTrend.getChildren().clear();
      var plate = card(analyticsHeader("Статистика фонда", true), chartNotice, overviewTrend);
      plate.getStyleClass().add("overview-statistics-plate");
      plate.setId("overviewStatisticsPlate");
      content.getChildren().addAll(homeShortcuts(), new VBox(12, plate, charts));
      loadAnalytics();
    }
    loadSearch();
  }

  private Node homeShortcuts() {
    var catalog =
        shortcutColumn("Каталог", "Перейти в каталог", Icons.CATALOG, () -> go(Page.CATALOG));
    var circulation =
        shortcutColumn("Выдачи", "История выдач", Page.HISTORY.icon, () -> go(Page.HISTORY));
    var add =
        shortcut(
            "Добавить книгу",
            "homeAddBook",
            Icons.ADD,
            () -> {
              if (writing) return;
              go(Page.CATALOG);
              editBook(null);
            });
    catalog.getChildren().add(add);
    var group = new VBox(0, label("Недавно открытые", "shortcut-heading"));
    group.getStyleClass().add("shortcut-column");
    for (var book : recent) {
      var title = LibraryData.editionTitle(Map.of(book.id(), book), book.id());
      group
          .getChildren()
          .add(shortcut(title, "recentBook" + book.id(), Icons.BOOK, () -> openBook(book.id())));
    }
    if (!recent.isEmpty()) {
      var clear =
          button(
              "Очистить список",
              "clearRecentBooks",
              () -> {
                recent.clear();
                group.getChildren().remove(1, group.getChildren().size());
                var empty = label("Недавних книг пока нет", "shortcut-empty");
                empty.setMaxWidth(Double.MAX_VALUE);
                empty.setAlignment(Pos.CENTER);
                group.getChildren().add(empty);
              });
      clear.getStyleClass().add("history-clear-link");
      VBox.setMargin(clear, new javafx.geometry.Insets(3, 0, 0, 0));
      group.getChildren().add(clear);
    }
    if (recent.isEmpty()) {
      var empty = label("Недавних книг пока нет", "shortcut-empty");
      empty.setMaxWidth(Double.MAX_VALUE);
      empty.setAlignment(Pos.CENTER);
      group.getChildren().add(empty);
    }
    var columns = new HBox(24, catalog, circulation, group);
    columns.getStyleClass().add("home-shortcuts");
    for (var column : new VBox[] {catalog, circulation, group}) {
      HBox.setHgrow(column, Priority.ALWAYS);
      column.setMaxWidth(Double.MAX_VALUE);
      column.setMinWidth(0);
      column.setPrefWidth(0);
      for (int i = 1; i < column.getChildren().size(); i++)
        revealHome(column.getChildren().get(i), 100 + (i - 1) * 95, 475, 5);
    }
    return columns;
  }

  private static void revealHome(Node node, int delay, int duration, double offset) {
    node.setOpacity(0);
    node.setTranslateY(-offset);
    var fade = new FadeTransition(Duration.millis(duration), node);
    fade.setToValue(1);
    fade.setInterpolator(Interpolator.SPLINE(.25, .1, .25, 1));
    var movement = new TranslateTransition(Duration.millis(duration), node);
    movement.setToY(0);
    movement.setInterpolator(Interpolator.SPLINE(.25, .1, .25, 1));
    var reveal = new ParallelTransition(fade, movement);
    reveal.setDelay(Duration.millis(delay));
    reveal.play();
  }

  private VBox shortcutColumn(String title, String action, String path, Runnable open) {
    var group =
        new VBox(0, label(title + "  ›", "shortcut-heading"), shortcut(action, "", path, open));
    group.getStyleClass().add("shortcut-column");
    return group;
  }

  private Button shortcut(String title, String id, String path, Runnable open) {
    var link = button("", id, open);
    var name = label(title, "shortcut-text");
    name.setMinWidth(0);
    var row = new HBox(9, icon(path), name, spacer(), label("›", "row-arrow"));
    row.setAlignment(Pos.CENTER_LEFT);
    HBox.setHgrow(name, Priority.ALWAYS);
    row.setMaxWidth(Double.MAX_VALUE);
    link.setGraphic(row);
    link.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
    link.getStyleClass().add("shortcut-link");
    link.setMaxWidth(Double.MAX_VALUE);
    link.setAccessibleText(title);
    return link;
  }

  private static VBox pageHeader(String title, String subtitle, Node... actions) {
    var heading = label(title, "page-title");
    heading.setWrapText(true);
    var description = label(subtitle, "page-description");
    description.setWrapText(true);
    var text = new VBox(7, heading, description);
    text.setMinWidth(0);
    HBox.setHgrow(text, Priority.ALWAYS);
    var row = new HBox(9, text, spacer());
    row.getChildren().addAll(actions);
    row.setAlignment(Pos.CENTER_LEFT);
    var header = new VBox(row);
    header.getStyleClass().add("page-heading");
    return header;
  }

  private void loadSearch() {
    debounce.stop();
    if (page != Page.HOME && page != Page.CATALOG) return;
    cancelSearch();
    long revision = searchRevision;
    var view = searchView();
    var criteria = view.criteria();
    searchLoading = true;
    view.loading(false);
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
                      view.display(result);
                      refreshStatus();
                    });
              } catch (Exception ex) {
                Platform.runLater(
                    () -> {
                      if (revision != searchRevision) return;
                      searchLoading = false;
                      view.failure(message(ex));
                      refreshStatus();
                    });
              }
            });
  }

  private HBox analyticsHeader(String title, boolean overview) {
    var titleLabel = label(title, "section-title");
    titleLabel.setMinWidth(0);
    var heading = new HBox(12, titleLabel, spacer());
    heading.setMinWidth(0);
    var period =
        new DateRangePicker(
            range,
            value -> {
              range = value;
              loadAnalytics();
            });
    analyticsPeriod = period;
    heading.getChildren().add(period);
    if (overview) heading.getChildren().add(button("Подробнее", "allStats", () -> go(Page.STATS)));
    heading
        .getChildren()
        .add(
            WorkspaceShell.toolbarButton(
                "Обновить статистику",
                "refreshStats",
                "M16 8 A6 6 0 1 0 15 14 M16 3 V9 H10",
                this::loadAnalytics));
    heading.setAlignment(Pos.CENTER_LEFT);
    return heading;
  }

  private void renderStatisticsPage() {
    charts.getChildren().clear();
    stockPanel
        .getChildren()
        .setAll(
            lastStock == null
                ? card(label("Наличие экземпляров", "section-title"), LoadingViews.bars())
                : DashboardCharts.stock(lastStock));
    popularView = new PopularView();
    content
        .getChildren()
        .addAll(
            pageHeader("Статистика", "Отслеживайте движение фонда и использование экземпляров."),
            notice,
            stockPanel,
            analyticsHeader("Активность за период", false),
            chartNotice,
            charts,
            popularView.panel);
    loadAnalytics();
  }

  private void loadAnalytics() {
    boolean complete = page == Page.STATS;
    var period = range;
    chartStatus("");
    if (complete) charts.getChildren().setAll(DashboardCharts.loading(true));
    else showOverview(DashboardCharts.loadingOverview());
    read(
        () -> data.statistics(period, complete),
        result -> {
          chartStatus(result.warning());
          var stats = result.statistics();
          if (complete) {
            if (!Objects.equals(lastStock, stats.stock())) {
              stockPanel.getChildren().setAll(DashboardCharts.stock(stats.stock()));
            }
            var chartGrid =
                new ResponsiveColumns(
                    DashboardCharts.trend(stats.days(), this::zoomAnalytics),
                    DashboardCharts.cumulative(stats.days(), this::zoomAnalytics),
                    50,
                    710);
            chartGrid.setId("chartGrid");
            var breakdown =
                new ResponsiveColumns(
                    DashboardCharts.weekdayActivity(stats.days()),
                    DashboardCharts.genres(stats.popular(), result.books()),
                    50,
                    710);
            charts.getChildren().setAll(chartGrid, breakdown);
            if (popularView != null) popularView.display(stats.popular(), result.books());
          } else {
            showOverview(
                DashboardCharts.overviewParts(stats.days(), stats.stock(), this::zoomAnalytics));
          }
          lastStock = stats.stock();
        },
        error -> {
          charts.getChildren().clear();
          if (!complete) overviewTrend.getChildren().clear();
          else if (popularView != null) {
            popularView.loaded = false;
            popularView.rows = java.util.List.of();
            TableStyle.unavailable(popularView.table, "Статистика недоступна");
            if (lastStock == null)
              stockPanel
                  .getChildren()
                  .setAll(
                      card(
                          label("Наличие экземпляров", "section-title"),
                          label("Данные недоступны", "muted")));
          }
          chartStatus(error);
        });
  }

  private record PopularRow(Popular activity, Book book) {
    String title() {
      return book == null ? "Книга № " + activity.bookId() : book.title();
    }

    String author() {
      return book == null ? "—" : book.author();
    }

    String year() {
      return book == null ? "—" : Objects.toString(book.publicationYear(), "—");
    }

    String genre() {
      return book == null ? "—" : book.genre();
    }
  }

  private final class PopularView {
    final TableView<PopularRow> table = TableStyle.configure(new TableView<>(), "Нет данных", 42);
    final TextField search = new TextField();
    final PaginationBar.Model pager;
    final VBox panel;
    java.util.List<PopularRow> rows = java.util.List.of();
    boolean loaded;
    int displayedPage;

    PopularView() {
      var saved = returning == null ? null : returning.table();
      returning = null;
      pager = saved == null ? new PaginationBar.Model(1, 50) : saved.pager();
      if (saved != null) search.setText(saved.query());
      table.setId("popularBooks");
      search.setId("popularSearch");
      search.setPromptText("Поиск по названию, автору, жанру или году");
      activeSearch = search;
      var title = TableStyle.<PopularRow>column("Название", PopularRow::title, 240);
      var author = TableStyle.<PopularRow>column("Автор", PopularRow::author, 200);
      var year = TableStyle.<PopularRow>column("Год издания", PopularRow::year, 115);
      year.setComparator(
          java.util.Comparator.comparingInt(
              value -> value.equals("—") ? 0 : Integer.parseInt(value)));
      var genre = TableStyle.<PopularRow>column("Жанр", PopularRow::genre, 180);
      var issued =
          TableStyle.<PopularRow>column(
              "Выдачи", row -> Long.toString(row.activity().issued()), 95);
      issued.setComparator(java.util.Comparator.comparingLong(Long::parseLong));
      issued.setCellFactory(
          ignored ->
              new TableCell<>() {
                @Override
                protected void updateItem(String value, boolean empty) {
                  super.updateItem(value, empty);
                  setText(empty ? null : value);
                  if (!getStyleClass().contains("popular-count-value"))
                    getStyleClass().add("popular-count-value");
                }
              });
      table.getColumns().addAll(title, author, year, genre, issued);
      if (saved != null) saved.restoreSort(table);
      for (var column : java.util.List.of(title, author, year, genre))
        TableStyle.highlight(column, search.textProperty(), "table-text");
      table.setRowFactory(
          ignored ->
              new TableRow<>() {
                @Override
                protected void updateItem(PopularRow item, boolean empty) {
                  super.updateItem(item, empty);
                  setTooltip(
                      empty || item == null
                          ? null
                          : new Tooltip("Выдач за выбранный период: " + item.activity().issued()));
                }

                {
                  setOnMouseClicked(
                      e -> {
                        if (!isEmpty() && e.getClickCount() == 2)
                          openBook(getItem().activity().bookId());
                      });
                }
              });
      var field =
          SearchField.create(search, "popularSearchButton", "popularClearQuery", this::update);
      search
          .textProperty()
          .addListener(
              (o, a, b) -> {
                pager.reset();
                update();
              });
      search.setOnAction(e -> update());
      pager.onChange(this::update);
      table.setSortPolicy(
          ignored -> {
            if (!loaded) return true;
            pager.reset();
            update();
            return true;
          });
      panel =
          new VBox(
              8,
              label("Чаще всего выдавали", "section-title"),
              field,
              new PaginationBar(pager, "popular", "top"),
              table,
              new PaginationBar(pager, "popular", "bottom"));
      panel.setMinWidth(0);
      bindTableViewport(table, .65);
      LoadingViews.loadTable(table, 5);
    }

    void display(java.util.List<Popular> popular, Map<Long, Book> books) {
      rows =
          popular.stream()
              .sorted(
                  java.util.Comparator.comparingLong(Popular::issued)
                      .reversed()
                      .thenComparingLong(Popular::bookId))
              .map(item -> new PopularRow(item, books.get(item.bookId())))
              .toList();
      if (loaded) pager.reset();
      loaded = true;
      update();
    }

    void update() {
      if (!loaded) return;
      var matches = new java.util.ArrayList<PopularRow>();
      for (var row : rows)
        if (UniversalSearch.matches(
            search.getText(), row.title(), row.author(), row.year(), row.genre())) matches.add(row);
      if (table.getComparator() != null) matches.sort(table.getComparator());
      pager.setCount(matches.size());
      int start = pager.outOfRange() ? 0 : (pager.page() - 1) * pager.size();
      table.setPlaceholder(label("Нет данных", "chart-empty"));
      TableStyle.updateRows(
          table,
          pager.outOfRange()
              ? java.util.List.of()
              : matches.subList(start, Math.min(start + pager.size(), matches.size())));
      if (displayedPage != pager.page()) table.scrollTo(0);
      displayedPage = pager.page();
    }
  }

  private void bindTableViewport(TableView<?> table, double fraction) {
    table
        .prefHeightProperty()
        .bind(
            javafx.beans.binding.Bindings.createDoubleBinding(
                () ->
                    Math.clamp(
                        scroll.getViewportBounds().getHeight() * fraction,
                        table.getMinHeight(),
                        table.getMaxHeight()),
                scroll.viewportBoundsProperty(),
                table.minHeightProperty(),
                table.maxHeightProperty()));
  }

  private void showOverview(DashboardCharts.Overview overview) {
    overviewTrend.getChildren().setAll(overview.trend());
    charts.getChildren().setAll(overview.inventory());
  }

  private void chartStatus(String message) {
    chartNotice.setText(message);
    chartNotice.setWrapText(true);
    chartNotice.setVisible(!message.isEmpty());
    chartNotice.setManaged(!message.isEmpty());
  }

  private void zoomAnalytics(DateRangePicker.Range selected) {
    range = selected;
    if (analyticsPeriod != null) analyticsPeriod.setRange(selected);
    loadAnalytics();
  }

  private void renderDetailPage() {
    var back = button("‹  " + detailOrigin.title, "closeBook", this::goBack);
    back.getStyleClass().add("back-link");
    var panel =
        new VBox(16, card(LoadingViews.bars()), LoadingViews.table("Инвентарный номер", "Статус"));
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
    panel.getChildren().setAll(detailHeader(book));
    if (!info.warning().isEmpty()) {
      showNotice(info.warning(), true);
      return;
    }
    var copies =
        TableStyle.configure(
            new TableView<Copy>(FXCollections.observableArrayList(info.copies())),
            "Экземпляров пока нет",
            42);
    copies.setId("copies");
    TableStyle.rowFill(copies, copy -> copyOverdue(copy) ? "overdue" : null);
    bindTableViewport(copies, .39);
    copies.getColumns().add(TableStyle.<Copy>column("Инвентарный номер", Copy::inventory, 145));
    var stateColumn = TableStyle.<Copy>column("Статус", Desk::copyStatus, 185);
    stateColumn.setCellFactory(
        ignored ->
            new TableCell<>() {
              @Override
              protected void updateItem(String text, boolean empty) {
                super.updateItem(text, empty);
                setText(null);
                if (empty || text == null) {
                  setGraphic(null);
                  return;
                }
                if (text.equals("Доступен")) setGraphic(label(text, "availability-chip"));
                else {
                  var chip = new HBox(label(text, "loan-chip-text"));
                  chip.getStyleClass()
                      .addAll(
                          "loan-chip", text.startsWith("Просрочен") ? "loan-overdue" : "loan-open");
                  chip.setAlignment(Pos.CENTER);
                  chip.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
                  setGraphic(chip);
                }
              }
            });
    copies.getColumns().add(stateColumn);
    var archived = new javafx.beans.property.SimpleBooleanProperty(book.archived());
    copies.setRowFactory(
        ignored ->
            new TableRow<>() {
              @Override
              protected void updateItem(Copy copy, boolean empty) {
                super.updateItem(copy, empty);
                getStyleClass().remove("loan-overdue-row");
                if (!empty && copy != null && copyOverdue(copy))
                  getStyleClass().add("loan-overdue-row");
              }
            });
    var actions = new TableColumn<Copy, Copy>("");
    actions.setPrefWidth(220);
    actions.setMinWidth(220);
    actions.setSortable(false);
    actions.setCellValueFactory(
        e -> new javafx.beans.property.ReadOnlyObjectWrapper<>(e.getValue()));
    actions.setCellFactory(
        ignored ->
            new TableCell<>() {
              private final Button action =
                  button(
                      "",
                      "",
                      () -> {
                        var copy = getItem();
                        if (copy == null || writing) return;
                        detailCopyId = copy.id();
                        copies.getSelectionModel().select(copy);
                        if (copy.free()) {
                          if (!activeBook.archived()) issue(copy);
                        } else receive(copy);
                      });
              private final Button remove =
                  button(
                      "",
                      "",
                      () -> {
                        var copy = getItem();
                        if (copy == null || writing) return;
                        if (!copy.free()) {
                          showNotice("Сначала примите возврат экземпляра.", true);
                          return;
                        }
                        if (confirm(
                            "Удалить экземпляр?",
                            "Экземпляр "
                                + copy.inventory()
                                + " будет списан из фонда. История его выдач сохранится."))
                          write(
                              () -> data.archiveCopy(copy),
                              ignored -> reload(),
                              "Экземпляр удалён");
                      });
              private final HBox buttons = new HBox(8, action, remove);

              {
                setAlignment(Pos.CENTER_RIGHT);
                getStyleClass().add("copy-action-cell");
                setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
                action.getStyleClass().add("copy-row-action");
                remove.getStyleClass().add("copy-delete-action");
                remove.setGraphic(icon(Icons.DELETE));
                remove.setAccessibleText("Удалить экземпляр");
                CursorHint.install(
                    remove, "Удалить экземпляр. Выданный экземпляр сначала нужно вернуть.");
                remove.disableProperty().bind(writeLock.or(itemProperty().isNull()));
                buttons.setAlignment(Pos.CENTER_RIGHT);
                action
                    .disableProperty()
                    .bind(
                        javafx.beans.binding.Bindings.createBooleanBinding(
                            () ->
                                writeLock.get()
                                    || getItem() == null
                                    || (getItem().free() && archived.get()),
                            writeLock,
                            itemProperty(),
                            archived));
              }

              @Override
              protected void updateItem(Copy copy, boolean empty) {
                super.updateItem(copy, empty);
                setGraphic(empty || copy == null ? null : buttons);
                if (!empty && copy != null) {
                  action.setText(copy.free() ? "Выдать" : "Принять возврат");
                  action.setId((copy.free() ? "issue-" : "receive-") + copy.id());
                  remove.setId("removeCopy-" + copy.id());
                }
              }
            });
    copies.getColumns().add(actions);
    var register =
        writeButton("Добавить экземпляр", "newCopy", () -> registerCopy(activeBook), false);
    register.setDisable(book.archived() || writing);
    copies
        .getSelectionModel()
        .selectedItemProperty()
        .addListener(
            (o, a, b) -> {
              detailCopyId = b == null ? 0 : b.id();
            });
    var rememberedCopy = info.copies().stream().filter(c -> c.id() == detailCopyId).findFirst();
    if (rememberedCopy.isPresent()) copies.getSelectionModel().select(rememberedCopy.get());
    else {
      detailCopyId = 0;
      copies.getSelectionModel().clearSelection();
      copies.getFocusModel().focus(-1);
    }
    long free = info.copies().stream().filter(Copy::free).count();
    var stockCaption = label("Доступно " + free + " из " + info.copies().size(), "mint");
    var inventoryHeader =
        new HBox(12, label("Экземпляры", "section-title"), spacer(), stockCaption, register);
    inventoryHeader.setAlignment(Pos.CENTER_LEFT);
    var inventory = new VBox(10, inventoryHeader, copies);
    var view = new HistoryView(book.id(), 0);
    historyView = view;
    var historyHeader =
        new HBox(10, label("История выдач", "section-title"), spacer(), view.filters());
    historyHeader.setAlignment(Pos.CENTER_LEFT);
    var history = new VBox(10, historyHeader, view.toolbar(), view.panel);
    history.disableProperty().bind(writeLock);
    bindTableViewport(view.table, .64);
    panel.getChildren().addAll(inventory, history);
    refreshDetail =
        () ->
            read(
                () -> data.detail(book.id()),
                updated -> {
                  if (!updated.warning().isEmpty()) {
                    showNotice(updated.warning(), true);
                    setWritesDisabled(false);
                    register.setDisable(activeBook.archived());
                    return;
                  }
                  boolean changedBook = !updated.book().equals(activeBook);
                  activeBook = updated.book();
                  archived.set(activeBook.archived());
                  if (changedBook) {
                    panel.getChildren().set(0, detailHeader(activeBook));
                    shell.location(detailOrigin.title + "  /  " + activeBook.title());
                    recent.removeIf(item -> item.id() == activeBook.id());
                    recent.addFirst(activeBook);
                    if (recent.size() > 5) recent.removeLast();
                  }
                  var selectedId = detailCopyId;
                  TableStyle.updateRows(copies, updated.copies());
                  updated.copies().stream()
                      .filter(c -> c.id() == selectedId)
                      .findFirst()
                      .ifPresentOrElse(
                          copies.getSelectionModel()::select,
                          () -> {
                            detailCopyId = 0;
                            copies.getSelectionModel().clearSelection();
                            copies.getFocusModel().focus(-1);
                          });
                  stockCaption.setText(
                      "Доступно "
                          + updated.copies().stream().filter(Copy::free).count()
                          + " из "
                          + updated.copies().size());
                  setWritesDisabled(false);
                  register.setDisable(activeBook.archived());
                  view.load();
                },
                error -> {
                  showNotice(error, true);
                  setWritesDisabled(false);
                  register.setDisable(activeBook.archived());
                });
    view.load();
  }

  private static boolean copyOverdue(Copy copy) {
    return !copy.free()
        && copy.dueOn() != null
        && java.time.LocalDate.parse(copy.dueOn()).isBefore(java.time.LocalDate.now());
  }

  private static String copyStatus(Copy copy) {
    if (copy.free()) return "Доступен";
    return (copyOverdue(copy) ? "Просрочен · до " : "На руках до ") + date(copy.dueOn());
  }

  private Node detailHeader(Book book) {
    return book.archived()
        ? pageHeader(book.title(), book.subtitle(), label("В архиве", "status-chip"))
        : pageHeader(
            book.title(),
            book.subtitle(),
            writeButton("Изменить", "editBook", () -> editBook(activeBook), false),
            writeButton("Удалить из каталога", "archiveBook", () -> removeBook(activeBook), false));
  }

  private void renderHistoryPage() {
    var view = new HistoryView(0, 0);
    historyView = view;
    content
        .getChildren()
        .addAll(
            pageHeader(
                "История выдач",
                "Просматривайте выдачи, сроки возврата и возвращённые экземпляры.",
                view.filters()),
            notice,
            view.toolbar(),
            view.panel);
    view.load();
  }

  private final class HistoryView {
    final long bookScope;
    final long readerScope;
    final PaginationBar.Model pager;
    final TableView<Entry> table =
        TableStyle.configure(new TableView<Entry>(), "Выдач по этим условиям нет", 40);
    final javafx.beans.property.StringProperty highlightQuery =
        new javafx.beans.property.SimpleStringProperty("");
    final PauseTransition searchDelay = new PauseTransition(Duration.millis(200));
    final Map<TableColumn<Entry, ?>, HistoryField> sortFields = new HashMap<>();
    HistoryFilter filter;
    DateRangePicker.Range selectedRange;
    DateRangePicker.Range statisticsLoadedRange;
    VBox readerCharts;
    private DateRangePicker periodPicker;
    final VBox panel;
    Map<Long, Book> books = Map.of();
    boolean loaded;
    boolean failed;
    int displayedPage;

    HistoryView(long bookScope, long readerScope) {
      this.bookScope = bookScope;
      this.readerScope = readerScope;
      boolean main = bookScope == 0 && readerScope == 0;
      var saved = returning;
      returning = null;
      var savedTable = saved == null ? null : saved.table();
      pager =
          savedTable == null
              ? new PaginationBar.Model(main ? historyPage : 1, historyPageSize)
              : savedTable.pager();
      filter = savedTable != null ? saved.filter() : main ? historyFilter : HistoryFilter.ALL;
      selectedRange =
          savedTable != null
              ? saved.historyDates()
              : main ? historyRange : readerScope != 0 ? readerPeriod : null;
      highlightQuery.set(savedTable != null ? savedTable.query() : main ? historyQuery : "");
      if (main()) {
        historyFilter = filter;
        historyRange = selectedRange;
        historyQuery = highlightQuery.get();
      }
      table.setId("loanHistory");
      TableStyle.rowFill(table, entry -> entry.state().startsWith("Просроч") ? "overdue" : null);
      if (bookScope == 0)
        addColumn(
            HistoryField.BOOK,
            historyColumn("Книга", entry -> LibraryData.editionTitle(books, entry.bookId()), 160));
      addColumn(HistoryField.INVENTORY, historyColumn("Экземпляр", Entry::inventory, 70));
      addColumn(HistoryField.READER, historyColumn("Читатель", Entry::readerLabel, 122));
      addColumn(HistoryField.ISSUED, dateColumn("Выдача", Entry::issuedOn, 79));
      addColumn(HistoryField.DUE, dateColumn("Вернуть до", Entry::dueOn, 79));
      addColumn(HistoryField.RETURNED, dateColumn("Возврат", Entry::returnedOn, 79));
      for (var column : table.getColumns()) {
        @SuppressWarnings("unchecked")
        var textColumn = (TableColumn<Entry, String>) column;
        TableStyle.highlight(textColumn, highlightQuery, "table-text");
      }
      var status = new TableColumn<Entry, Entry>("Статус");
      status.setPrefWidth(140);
      status.setMinWidth(116);
      status.setCellValueFactory(
          e -> new javafx.beans.property.ReadOnlyObjectWrapper<>(e.getValue()));
      status.setComparator(java.util.Comparator.comparing(Entry::state));
      status.setCellFactory(
          ignored ->
              new TableCell<>() {
                private final javafx.beans.value.ChangeListener<String> changed =
                    (o, a, b) -> showChip();

                {
                  highlightQuery.addListener(new javafx.beans.value.WeakChangeListener<>(changed));
                  setAlignment(Pos.CENTER_LEFT);
                  setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
                }

                @Override
                protected void updateItem(Entry value, boolean empty) {
                  super.updateItem(value, empty);
                  showChip();
                }

                private void showChip() {
                  Entry entry = getItem();
                  if (isEmpty() || entry == null) {
                    setGraphic(null);
                    return;
                  }
                  String value = entry.state();
                  long delay = entry.returnDelayDays();
                  var chip =
                      new HBox(
                          UniversalSearch.highlight(value, highlightQuery.get(), "loan-chip-text"));
                  chip.setAlignment(Pos.CENTER);
                  chip.setFillHeight(false);
                  chip.setMaxWidth(Region.USE_PREF_SIZE);
                  chip.setMaxHeight(Region.USE_PREF_SIZE);
                  chip.getStyleClass()
                      .addAll(
                          "loan-chip",
                          value.startsWith("Просроч")
                              ? "loan-overdue"
                              : value.startsWith("Возвращ") && delay == 0
                                  ? "loan-returned"
                                  : "loan-open");
                  if (delay > 0) {
                    var info = icon(Icons.INFO);
                    info.setScaleX(.7);
                    info.setScaleY(.7);
                    chip.setSpacing(3);
                    chip.getChildren().add(info);
                    chip.getStyleClass().addAll("expected-return", "late-return");
                    CursorHint.install(chip, "Книга возвращена с просрочкой на " + delay + " дн.");
                  }
                  setGraphic(chip);
                }
              });
      addColumn(HistoryField.STATUS, status);
      if (savedTable != null) savedTable.restoreSort(table);
      table.setRowFactory(
          ignored -> {
            var row =
                new TableRow<Entry>() {
                  @Override
                  protected void updateItem(Entry entry, boolean empty) {
                    super.updateItem(entry, empty);
                    getStyleClass().remove("loan-overdue-row");
                    if (!empty && entry != null && entry.state().startsWith("Просроч"))
                      getStyleClass().add("loan-overdue-row");
                  }
                };
            row.setOnMouseClicked(
                e -> {
                  if (e.getClickCount() == 2 && !row.isEmpty()) {
                    if (bookScope == 0) openBook(row.getItem().bookId());
                    else if (row.getItem().readerId() != null) openReader(row.getItem().readerId());
                    else showNotice("У этой выдачи нет связанного читательского билета.", true);
                  }
                });
            return row;
          });
      panel =
          new VBox(
              8,
              new PaginationBar(pager, "history", "top"),
              table,
              new PaginationBar(pager, "history", "bottom"));
      VBox.setVgrow(panel, Priority.ALWAYS);
      pager.onChange(this::load);
      table.setSortPolicy(
          ignored -> {
            if (historyView != this) return true;
            pager.reset();
            load();
            return true;
          });
    }

    private void addColumn(HistoryField field, TableColumn<Entry, ?> column) {
      sortFields.put(column, field);
      table.getColumns().add(column);
    }

    private boolean main() {
      return bookScope == 0 && readerScope == 0;
    }

    ComboBox<HistoryFilter> filters() {
      var filters = new ComboBox<>(FXCollections.observableArrayList(HistoryFilter.values()));
      filters.setId("historyFilter");
      filters.setAccessibleText("Состояние выдачи");
      filters.setValue(filter);
      filters.setOnAction(
          e -> {
            filter = filters.getValue();
            if (main()) historyFilter = filter;
            resetAndLoad();
          });
      return filters;
    }

    private Node[] dateControls() {
      var period =
          new DateRangePicker(
              selectedRange == null ? DateRangePicker.Range.last(30) : selectedRange,
              this::selectRange);
      periodPicker = period;
      period.setId("historyPeriod");
      if (selectedRange == null) period.setText("Все даты");
      var clear =
          button(
              "Сбросить даты",
              "clearHistoryDates",
              () -> {
                selectedRange = readerScope != 0 ? DateRangePicker.Range.last(30) : null;
                if (main()) historyRange = null;
                if (readerScope != 0) readerPeriod = selectedRange;
                period.setRange(DateRangePicker.Range.last(30));
                if (selectedRange == null) period.setText("Все даты");
                resetAndLoad();
              });
      return new Node[] {period, clear};
    }

    private void selectRange(DateRangePicker.Range selected) {
      selectedRange = selected;
      if (main()) historyRange = selected;
      if (readerScope != 0) readerPeriod = selected;
      if (periodPicker != null) periodPicker.setRange(selected);
      resetAndLoad();
    }

    Node readerPeriodControl() {
      var controls = new HBox(10, label("Статистика читателя", "section-title"), spacer());
      controls.getChildren().addAll(dateControls());
      controls.setAlignment(Pos.CENTER_LEFT);
      return controls;
    }

    Node toolbar() {
      var search = new TextField(highlightQuery.get());
      search.setId("historySearch");
      activeSearch = search;
      search.setPromptText(
          bookScope == 0
              ? "Поиск по книге, читателю, экземпляру или дате"
              : "Поиск по читателю, экземпляру или дате");
      Runnable submit =
          () -> {
            searchDelay.stop();
            load();
          };
      var field = SearchField.create(search, "historySearchButton", "historyClearQuery", submit);
      searchDelay.setOnFinished(
          e -> {
            if (historyView == this) load();
          });
      search
          .textProperty()
          .addListener(
              (o, a, b) -> {
                highlightQuery.set(b);
                if (main()) historyQuery = b;
                pager.reset();
                pager.invalidateCount();
                cancelPage();
                searchDelay.playFromStart();
              });
      search.setOnAction(e -> submit.run());
      return SearchField.toolbar(field, readerScope != 0 ? new Node[0] : dateControls());
    }

    void resetAndLoad() {
      pager.reset();
      pager.invalidateCount();
      load();
    }

    void load() {
      if (historyView != this) return;
      if (bookScope != 0 && writeLock.get()) return;
      if (main()) historyPageSize = pager.size();
      int number = pager.page();
      if (main()) historyPage = Math.max(1, number);
      if (pager.outOfRange()) {
        cancelPage();
        TableStyle.updateRows(table, java.util.List.of());
        if (!failed) table.setPlaceholder(label("Нет данных", "chart-empty"));
        refreshStatus();
        return;
      }
      var status = filter.name();
      var dates = selectedRange;
      var query = highlightQuery.get();
      int size = pager.size();
      var sorting =
          table.getSortOrder().stream()
              .map(
                  column ->
                      new HistorySort(
                          sortFields.get(column),
                          column.getSortType() == TableColumn.SortType.ASCENDING))
              .toList();
      if (!loaded && !failed) LoadingViews.loadTable(table, 5);
      boolean loadStats =
          readerScope != 0 && readerCharts != null && !Objects.equals(statisticsLoadedRange, dates);
      if (loadStats)
        readerCharts
            .getChildren()
            .setAll(card(label("Статистика читателя", "metric-label"), LoadingViews.wave(true)));
      record Result(HistoryPage history, ReaderStatistics stats, String statsError) {}
      read(
          () -> {
            var history =
                data.historyPage(
                    bookScope, readerScope, status, dates, query, number, size, sorting);
            if (!loadStats) return new Result(history, null, "");
            try {
              return new Result(history, data.readerStatistics(readerScope, dates), "");
            } catch (java.io.IOException unavailable) {
              return new Result(history, null, message(unavailable));
            }
          },
          response -> {
            if (historyView != this) return;
            if (response.stats() != null) {
              statisticsLoadedRange = dates;
              readerCharts
                  .getChildren()
                  .setAll(DashboardCharts.readerStats(response.stats(), this::selectRange));
            } else if (loadStats) {
              statisticsLoadedRange = dates;
              readerCharts.getChildren().setAll(card(label("Статистика недоступна", "muted")));
            }
            var result = response.history();
            loaded = true;
            failed = false;
            books = result.books();
            pager.setCount(result.total());
            if (pager.page() != number) return;
            table.setPlaceholder(label("Нет данных", "chart-empty"));
            TableStyle.updateRows(
                table, pager.outOfRange() ? java.util.List.of() : result.entries());
            if (displayedPage != number) table.scrollTo(0);
            displayedPage = number;
            String warning =
                response.statsError().isEmpty() ? result.warning() : response.statsError();
            showNotice(warning, !warning.isEmpty());
          },
          error -> {
            failed = true;
            if (loadStats)
              readerCharts.getChildren().setAll(card(label("Статистика недоступна", "muted")));
            TableStyle.unavailable(table, "История недоступна");
            showNotice(error, true);
          });
    }
  }

  private static TableColumn<Entry, String> historyColumn(
      String name, java.util.function.Function<Entry, String> value, double width) {
    return TableStyle.column(name, value, width);
  }

  private static TableColumn<Entry, String> dateColumn(
      String name, java.util.function.Function<Entry, String> value, double width) {
    var column = TableStyle.<Entry>column(name, entry -> date(value.apply(entry)), width);
    column.setComparator(Desk::compareDates);
    return column;
  }

  private static int compareDates(String a, String b) {
    if (a.equals("—")) return b.equals("—") ? 0 : -1;
    if (b.equals("—")) return 1;
    var format = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy");
    return java.time.LocalDate.parse(a, format).compareTo(java.time.LocalDate.parse(b, format));
  }

  private void resetHistory() {
    historyPage = 1;
    historyQuery = "";
    historyRange = null;
    historyFilter = HistoryFilter.ALL;
  }

  private void renderReadersPage() {
    var saved = returning == null ? null : returning.table();
    returning = null;
    if (saved != null) readerQuery = saved.query();
    var search = new TextField(readerQuery);
    search.setId("readerSearch");
    activeSearch = search;
    search.setPromptText("ФИО или номер билета");
    var table = TableStyle.configure(new TableView<ReaderSummary>(), "Читатели не найдены", 42);
    table.setId("readersTable");
    table.setPlaceholder(label("Читатели не найдены", "chart-empty"));
    table.setFixedCellSize(42);
    var number = readerColumn("№ билета", reader -> Long.toString(reader.id()), 85);
    number.setComparator(java.util.Comparator.comparingLong(Long::parseLong));
    table.getColumns().add(number);
    table.getColumns().add(readerColumn("ФИО", ReaderSummary::fullName, 240));
    var birth = readerColumn("Дата рождения", reader -> date(reader.birthDate()), 130);
    birth.setComparator(Desk::compareDates);
    var registered = readerColumn("Регистрация", reader -> date(reader.registeredOn()), 130);
    registered.setComparator(Desk::compareDates);
    var issued = readerColumn("Взято книг", reader -> Long.toString(reader.issued()), 106);
    var returned = readerColumn("Возвраты", reader -> Long.toString(reader.returned()), 98);
    var overdue = readerColumn("Просрочки", reader -> Long.toString(reader.overdue()), 104);
    for (var column : java.util.List.of(issued, returned, overdue))
      column.setComparator(java.util.Comparator.comparingLong(Long::parseLong));
    table.getColumns().addAll(birth, issued, returned, overdue, registered);
    for (var column : table.getColumns()) {
      @SuppressWarnings("unchecked")
      var textColumn = (TableColumn<ReaderSummary, String>) column;
      TableStyle.highlight(textColumn, search.textProperty(), "table-text");
    }
    var open =
        button(
            "Открыть билет",
            "openReader",
            () -> {
              var selected = table.getSelectionModel().getSelectedItem();
              if (selected != null) openReader(selected.id());
            });
    open.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
    table.setRowFactory(
        ignored -> {
          var row = new TableRow<ReaderSummary>();
          row.setOnMouseClicked(
              e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) openReader(row.getItem().id());
              });
          return row;
        });
    var pager =
        saved == null ? new PaginationBar.Model(readersPage, readersPageSize) : saved.pager();
    if (saved != null) saved.restoreSort(table);
    readerPager = pager;
    readerTable = table;
    var panel =
        new VBox(
            8,
            new PaginationBar(pager, "reader", "top"),
            table,
            new PaginationBar(pager, "reader", "bottom"));
    VBox.setVgrow(panel, Priority.ALWAYS);
    class Directory {
      private final java.util.List<ReaderSummary> readers = new java.util.ArrayList<>();
      private boolean loaded;
      private boolean failed;
      private int displayed;

      void display() {
        if (activeSearch != search || !loaded || failed) return;
        readersPage = Math.max(1, pager.page());
        readersPageSize = pager.size();
        var sorted = new java.util.ArrayList<ReaderSummary>();
        for (var reader : readers)
          if (UniversalSearch.matches(
              search.getText(),
              reader.fullName(),
              Long.toString(reader.id()),
              date(reader.birthDate()),
              Long.toString(reader.issued()),
              Long.toString(reader.returned()),
              Long.toString(reader.overdue()),
              date(reader.registeredOn()))) sorted.add(reader);
        if (table.getComparator() != null) sorted.sort(table.getComparator());
        pager.setCount(sorted.size());
        int start = pager.outOfRange() ? 0 : (pager.page() - 1) * pager.size();
        var rows =
            pager.outOfRange()
                ? java.util.List.<ReaderSummary>of()
                : sorted.subList(start, Math.min(start + pager.size(), sorted.size()));
        table.setPlaceholder(label("Читатели не найдены", "chart-empty"));
        TableStyle.updateRows(table, rows);
        if (displayed != pager.page()) table.scrollTo(0);
        displayed = pager.page();
      }

      void load() {
        if (activeSearch != search) return;
        if (!loaded && !failed) LoadingViews.loadTable(table, 5);
        read(
            () -> data.readerDirectory(""),
            result -> {
              readers.clear();
              readers.addAll(result);
              loaded = true;
              failed = false;
              display();
            },
            error -> {
              failed = true;
              TableStyle.unavailable(table, "Читатели недоступны");
              showNotice(error, true);
            });
      }
    }
    var directory = new Directory();
    pager.onChange(directory::display);
    refreshReaderDirectory = directory::load;
    var field =
        SearchField.create(search, "readerSearchButton", "readerClearQuery", directory::display);
    var toolbar = SearchField.toolbar(field, open);
    table.setSortPolicy(
        ignored -> {
          if (!directory.loaded) return true;
          pager.reset();
          directory.display();
          return true;
        });
    content
        .getChildren()
        .addAll(
            pageHeader(
                "Читательские билеты",
                "Регистрация читателей и история пользования библиотекой.",
                writeButton("Зарегистрировать читателя", "newReader", this::registerReader, true)),
            notice,
            toolbar,
            panel);
    search
        .textProperty()
        .addListener(
            (o, a, b) -> {
              readerQuery = b;
              pager.reset();
              directory.display();
            });
    search.setOnAction(e -> directory.display());
    directory.load();
  }

  private static TableColumn<ReaderSummary, String> readerColumn(
      String title, java.util.function.Function<ReaderSummary, String> value, double width) {
    return TableStyle.column(title, value, width);
  }

  private void registerReader() {
    ReaderForms.register(stage)
        .ifPresent(
            registration ->
                write(
                    () -> data.registerReader(registration),
                    reader -> openReader(reader.id()),
                    "Читательский билет зарегистрирован"));
  }

  private void openReader(long id) {
    if (page == Page.READER_DETAIL && readerId == id) return;
    rememberNavigation();
    readerId = id;
    readerPeriod = DateRangePicker.Range.last(30);
    page = Page.READER_DETAIL;
    render();
  }

  private void renderReaderDetail() {
    var previous = backStack.peekLast();
    var back =
        button(
            "‹  "
                + (previous != null && previous.page() == Page.DETAIL
                    ? "Карточка книги"
                    : "Читательские билеты"),
            "closeReader",
            this::goBack);
    back.getStyleClass().add("back-link");
    var panel =
        new VBox(
            16,
            card(LoadingViews.bars()),
            LoadingViews.table("Книга", "Экземпляр", "Выдача", "Статус"));
    content.getChildren().addAll(back, notice, panel);
    VBox.setVgrow(panel, Priority.ALWAYS);
    long id = readerId;
    read(
        () -> data.reader(id),
        reader -> {
          shell.location("Читатели / № " + reader.id());
          var title =
              reader.archived()
                  ? pageHeader(
                      reader.fullName(),
                      "Читательский билет № " + reader.id(),
                      label("Билет удалён", "unavailable-chip"))
                  : pageHeader(
                      reader.fullName(),
                      "Читательский билет № " + reader.id(),
                      writeButton(
                          "Удалить билет", "archiveReader", () -> removeReader(reader), false),
                      writeButton("Изменить данные", "editReader", () -> editReader(reader), true));
          var detailsRows =
              new VBox(
                  0,
                  privateReaderInfo("Дата рождения", date(reader.birthDate())),
                  privateReaderInfo(
                      "Паспорт РФ", reader.passportSeries() + " " + reader.passportNumber()),
                  privateReaderInfo("Телефон", ReaderForms.formatPhone(reader.phone())),
                  readerInfo("Дата регистрации", date(reader.registeredOn())));
          detailsRows.getStyleClass().add("reader-details-card");
          detailsRows.getChildren().getLast().getStyleClass().add("reader-info-last");
          var details = new VBox(9, label("Данные читателя", "section-title"), detailsRows);
          var view = new HistoryView(0, id);
          historyView = view;
          view.readerCharts = new VBox();
          var historyTitle =
              new HBox(10, label("История книг", "section-title"), spacer(), view.filters());
          historyTitle.setAlignment(Pos.CENTER_LEFT);
          bindTableViewport(view.table, .64);
          panel
              .getChildren()
              .setAll(
                  title,
                  details,
                  view.readerPeriodControl(),
                  view.readerCharts,
                  historyTitle,
                  view.toolbar(),
                  view.panel);
          view.load();
        },
        error -> {
          panel.getChildren().clear();
          showNotice(error, true);
        });
  }

  private void removeReader(Reader reader) {
    if (confirm(
        "Удалить читательский билет?",
        "Билет № "
            + reader.id()
            + " будет отключён. История выдач и действующие возвраты сохранятся."))
      write(
          () -> data.archiveReader(reader.id()),
          ignored -> go(Page.READERS),
          "Читательский билет удалён");
  }

  private void editReader(Reader reader) {
    ReaderForms.edit(stage, reader)
        .ifPresent(
            update ->
                write(
                    () -> data.updateReader(reader.id(), update),
                    saved -> render(),
                    "Данные читателя сохранены"));
  }

  private static HBox readerInfo(String key, String value) {
    var row = new HBox(14, label(key, "item-title"), spacer(), label(value, "reader-info-value"));
    row.setAlignment(Pos.CENTER_LEFT);
    row.getStyleClass().add("reader-info");
    return row;
  }

  private static HBox privateReaderInfo(String key, String value) {
    var revealed = new javafx.beans.property.SimpleBooleanProperty(false);
    var control = button("Показать", "", () -> revealed.set(!revealed.get()));
    control.getStyleClass().add("reader-info-reveal");
    Runnable update =
        () -> {
          control.setText(revealed.get() ? value : "Показать");
          control.setGraphic(icon(revealed.get() ? Icons.EYE_OFF : Icons.EYE));
          control.setAccessibleText((revealed.get() ? "Скрыть: " : "Показать: ") + key);
        };
    revealed.addListener((o, a, b) -> update.run());
    update.run();
    var row = new HBox(14, label(key, "item-title"), spacer(), control);
    row.setAlignment(Pos.CENTER_LEFT);
    row.getStyleClass().addAll("reader-info", "reader-info-private");
    row.setOnMouseClicked(
        event -> {
          if (event.getTarget() instanceof Node node) {
            while (node != null && node != row) {
              if (node == control) return;
              node = node.getParent();
            }
          }
          control.fire();
        });
    return row;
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
                  saved -> {
                    if (book != null && page == Page.DETAIL && refreshDetail != null) reload();
                    else openBook(saved.id());
                  },
                  "Карточка сохранена");
            });
  }

  private void removeBook(Book book) {
    if (confirm(
        "Удалить книгу из каталога?",
        "«" + book.title() + "» будет перемещена в архив. Экземпляры и история выдач сохранятся."))
      write(() -> data.archive(book), ignored -> reload(), "Карточка перемещена в архив");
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
                    ignored -> reload(),
                    "Экземпляр добавлен"));
  }

  private void issue(Copy copy) {
    ReaderForms.issue(stage, copy, data, io)
        .ifPresent(
            fields ->
                write(() -> data.issue(copy, fields), ignored -> reload(), "Выдача оформлена"));
  }

  private void receive(Copy copy) {
    if (confirm("Принять возврат?", copy.inventory() + "  ·  " + copy.readerLabel()))
      write(() -> data.receive(copy), ignored -> reload(), "Возврат зарегистрирован");
  }

  private boolean confirm(String title, String message) {
    return Forms.confirm(stage, title, message);
  }

  private void reload() {
    if (page == Page.HOME || page == Page.CATALOG) {
      loadSearch();
      if (page == Page.HOME) loadAnalytics();
    } else if (refreshDetail != null) refreshDetail.run();
    else if (historyView != null) {
      historyView.statisticsLoadedRange = null;
      historyView.load();
    } else if (refreshReaderDirectory != null) refreshReaderDirectory.run();
    else render();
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
                  if (page != Page.DETAIL || refreshDetail == null) setWritesDisabled(false);
                  if (page == origin && (page != Page.DETAIL || detailId == bookId))
                    success.accept(result);
                  else reload();
                  showNotice(completion, false);
                });
          } catch (Exception ex) {
            Platform.runLater(
                () -> {
                  writing = false;
                  if (page != Page.DETAIL || refreshDetail == null) setWritesDisabled(false);
                  reload();
                  showNotice(message(ex) + " Проверьте обновлённые данные перед повтором.", true);
                });
          }
        });
  }

  private void setWritesDisabled(boolean disabled) {
    writeLock.set(disabled);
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
    if (id.equals("archiveBook") || id.equals("archiveReader"))
      button.getStyleClass().add("danger");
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
    icon.setScaleX(1.05);
    icon.setScaleY(1.05);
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
