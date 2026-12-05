package ru.library.desktop;

import static ru.library.desktop.LibraryData.*;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleLongProperty;
import javafx.geometry.Pos;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;
import javafx.util.Duration;

/** Analytics tiles with data-driven canvas charts, hover values and selectable series. */
final class DashboardCharts {
  private static final Color BLUE = Color.web("#3383e9");
  private static final Color GREEN = Color.web("#15977c");
  private static final Color RED = Color.web("#c94a45");
  private static final Color GRID = Color.web("#e7e7e7");
  private static final Color MUTED = Color.web("#8a8a8a");
  private static final DateTimeFormatter TICK_DATE = DateTimeFormatter.ofPattern("dd.MM");
  private static final Duration STOCK_ANIMATION_DURATION = Duration.millis(480);

  private DashboardCharts() {}

  record Overview(ResponsiveColumns trend, ResponsiveColumns inventory) {}

  static VBox loading(boolean complete) {
    if (complete) {
      var grid =
          new ResponsiveColumns(
              loadingTile("Движение фонда", false),
              loadingTile("Накопительное движение", false),
              50,
              710);
      var activity =
          new ResponsiveColumns(
              loadingTile("Активность по дням недели", false),
              loadingTile("Популярные жанры", false),
              50,
              710);
      return new VBox(12, grid, activity);
    }
    var overview = loadingOverview();
    return new VBox(12, overview.trend(), overview.inventory());
  }

  static Overview loadingOverview() {
    var charts =
        new ResponsiveColumns(
            loadingTile("Выдано экземпляров", false),
            loadingTile("Возвращено экземпляров", false),
            50,
            710);
    var inventory =
        new ResponsiveColumns(
            new ResponsiveColumns(
                loadingTile("Всего экземпляров", true), loadingTile("В наличии", true), 50, 320),
            new ResponsiveColumns(
                loadingTile("На руках", true), loadingTile("Просрочено", true), 50, 320),
            50,
            744);
    return new Overview(charts, inventory);
  }

  private static VBox loadingTile(String title, boolean stock) {
    var plot = new StackPane(LoadingViews.wave(true));
    var tile = Desk.card(Desk.label(title, "metric-label"), LoadingViews.bars(), plot);
    tile.getStyleClass().addAll(stock ? "stock-metric-card" : "metric-card", "loading-chart");
    VBox.setVgrow(plot, Priority.ALWAYS);
    return tile;
  }

  private static VBox emptyTile(String title, long value, boolean stock) {
    var plot = LoadingViews.emptyChart();
    var tile =
        Desk.card(
            Desk.label(title, "metric-label"),
            Desk.label(Long.toString(value), "metric-value"),
            plot);
    tile.getStyleClass().add(stock ? "stock-metric-card" : "metric-card");
    VBox.setVgrow(plot, Priority.ALWAYS);
    return tile;
  }

  static VBox overview(List<Day> days, Totals stock, Consumer<DateRangePicker.Range> range) {
    var overview = overviewParts(days, stock, range);
    return new VBox(12, overview.trend(), overview.inventory());
  }

  static Overview overviewParts(
      List<Day> days, Totals stock, Consumer<DateRangePicker.Range> range) {
    var issued = seriesTile("Выдано экземпляров", days, false, range);
    issued.setId("trendChart");
    var returned = seriesTile("Возвращено экземпляров", days, true, range);
    var charts = new ResponsiveColumns(issued, returned, 50, 710);
    charts.setId("chartGrid");
    var available = stockTile("В наличии", stock.available(), stock.total(), "segment-free");
    available.setId("stockChart");
    var total = totalStockTile(stock.total());
    var borrowed =
        stockTile("На руках", stock.total() - stock.available(), stock.total(), "segment-out");
    var overdue = stockTile("Просрочено", stock.overdue(), stock.total(), "segment-late");
    var inventory =
        new ResponsiveColumns(
            new ResponsiveColumns(total, available, 50, 320),
            new ResponsiveColumns(borrowed, overdue, 50, 320),
            50,
            744);
    return new Overview(charts, inventory);
  }

  private static VBox seriesTile(
      String title, List<Day> days, boolean returned, Consumer<DateRangePicker.Range> range) {
    long count = days.stream().mapToLong(d -> returned ? d.returned() : d.issued()).sum();
    if (count == 0) return emptyTile(title, 0, false);
    var chart = new Trend(days, range);
    chart.singleSeries = true;
    chart.showSeries(!returned, returned);
    var plot = new StackPane(chart);
    var tile =
        Desk.card(
            Desk.label(title, "metric-label"),
            Desk.label(Long.toString(count), "metric-value"),
            plot);
    tile.getStyleClass().add("metric-card");
    VBox.setVgrow(plot, Priority.ALWAYS);
    return tile;
  }

  private static VBox stockTile(String title, long count, long total, String color) {
    if (total == 0) return emptyTile(title, 0, true);
    var ring = new javafx.scene.shape.Circle(64, 64, 54);
    ring.setFill(Color.TRANSPARENT);
    ring.setStroke(Color.web("#e9edf2"));
    ring.setStrokeWidth(10);
    var progress = new javafx.scene.shape.Arc(64, 64, 54, 54, 90, 0);
    progress.setType(javafx.scene.shape.ArcType.OPEN);
    progress.setFill(Color.TRANSPARENT);
    progress.setStrokeWidth(10);
    progress.setStrokeLineCap(javafx.scene.shape.StrokeLineCap.ROUND);
    progress.setStroke(
        switch (color) {
          case "segment-free" -> Color.web("#15977c");
          case "segment-late" -> Color.web("#dc752d");
          default -> Color.web("#3383e9");
        });
    progress.setVisible(count > 0 && total > 0);
    var number = Desk.label(Long.toString(count), "ring-value");
    // The animation must never change the layout bounds used to center the ring.
    ring.setManaged(false);
    progress.setManaged(false);
    var fixedRing = new Pane(ring, progress);
    fixedRing.setMinSize(128, 128);
    fixedRing.setPrefSize(128, 128);
    fixedRing.setMaxSize(128, 128);
    fixedRing.getStyleClass().add("fixed-stock-ring");
    var plot = new StackPane(fixedRing, number);
    plot.setMinHeight(144);
    plot.setPrefHeight(144);
    plot.setMaxHeight(144);
    var animation =
        new Timeline(
            new KeyFrame(Duration.ZERO, new KeyValue(progress.lengthProperty(), 0)),
            new KeyFrame(
                STOCK_ANIMATION_DURATION,
                new KeyValue(
                    progress.lengthProperty(),
                    total == 0 ? 0 : -360 * Math.clamp((double) count / total, 0, 1),
                    Interpolator.EASE_OUT)));
    animation.play();
    var caption = Desk.label(total == 0 ? "Нет данных" : count + " из " + total, "muted");
    caption.setMaxWidth(Double.MAX_VALUE);
    caption.setAlignment(Pos.CENTER);
    var tile = Desk.card(Desk.label(title, "metric-label"), plot, caption);
    tile.getStyleClass().add("stock-metric-card");
    return tile;
  }

  private static VBox totalStockTile(long count) {
    var symbol = Desk.icon(Icons.CATALOG);
    var mark = new StackPane(symbol);
    mark.getStyleClass().add("stock-total-icon");
    mark.setMaxSize(42, 42);
    mark.setPrefSize(42, 42);
    var number = Desk.label("0", "stock-total-value");
    var animatedCount = new SimpleLongProperty(0);
    animatedCount.addListener((o, a, b) -> number.setText(Long.toString(b.longValue())));
    new Timeline(
            new KeyFrame(Duration.ZERO, new KeyValue(animatedCount, 0L)),
            new KeyFrame(
                STOCK_ANIMATION_DURATION,
                new KeyValue(animatedCount, count, Interpolator.EASE_OUT)))
        .play();
    var plot = new VBox(10, mark, number);
    plot.setAlignment(Pos.CENTER);
    plot.setMinHeight(144);
    plot.setPrefHeight(144);
    plot.setMaxHeight(144);
    var caption = Desk.label("Экземпляров в фонде", "muted");
    caption.setMaxWidth(Double.MAX_VALUE);
    caption.setAlignment(Pos.CENTER);
    var tile = Desk.card(Desk.label("Всего экземпляров", "metric-label"), plot, caption);
    tile.getStyleClass().add("stock-metric-card");
    return tile;
  }

  static VBox trend(List<Day> days, Consumer<DateRangePicker.Range> range) {
    long issued = days.stream().mapToLong(Day::issued).sum();
    long returned = days.stream().mapToLong(Day::returned).sum();
    if (issued + returned == 0) {
      var empty = emptyTile("Движение фонда", 0, false);
      empty.setId("trendChart");
      return empty;
    }
    var chart = new Trend(days, range);
    var issuedLegend = legend("Выдано " + issued, "legend-blue");
    var returnedLegend = legend("Возвращено " + returned, "legend-green");
    issuedLegend
        .selectedProperty()
        .addListener((o, a, b) -> chart.showSeries(b, returnedLegend.isSelected()));
    returnedLegend
        .selectedProperty()
        .addListener((o, a, b) -> chart.showSeries(issuedLegend.isSelected(), b));
    var legends = new HBox(10, issuedLegend, returnedLegend);
    legends.getStyleClass().add("metric-legend");
    var plot = new StackPane(chart);
    var tile =
        Desk.card(
            Desk.label("Движение фонда", "metric-label"),
            Desk.label(Long.toString(issued + returned), "metric-value"),
            legends,
            plot);
    tile.getStyleClass().add("metric-card");
    tile.setId("trendChart");
    VBox.setVgrow(plot, Priority.ALWAYS);
    return tile;
  }

  static VBox readerStats(ReaderStatistics stats, Consumer<DateRangePicker.Range> range) {
    var days =
        stats.days().stream()
            .map(day -> new Day(day.day(), day.overdue(), day.returned(), false))
            .toList();
    var chart = new Trend(days, range);
    chart.firstTitle = "Просрочки";
    chart.secondTitle = "Возвраты";
    chart.firstColor = RED;
    chart.setAccessibleText("График возвратов и просрочек читателя за выбранный период.");
    var late = legend("Просрочки " + stats.overdue(), "legend-red");
    var returned = legend("Возвраты " + stats.returned(), "legend-green");
    late.selectedProperty().addListener((o, a, b) -> chart.showSeries(b, returned.isSelected()));
    returned.selectedProperty().addListener((o, a, b) -> chart.showSeries(late.isSelected(), b));
    var graph =
        Desk.card(
            Desk.label("Возвраты и просрочки", "metric-label"),
            new HBox(12, late, returned),
            chart);
    graph.getStyleClass().add("metric-card");
    graph.setId("readerTrend");
    String percent =
        stats.due() == 0
            ? "—"
            : String.format(
                Locale.forLanguageTag("ru"), "%.1f%%", stats.overdue() * 100.0 / stats.due());
    var metrics =
        new ResponsiveColumns(
            new ResponsiveColumns(
                readerMetric("Взято книг", Long.toString(stats.issued())),
                readerMetric("Возвраты", Long.toString(stats.returned())),
                50,
                300),
            new ResponsiveColumns(
                readerMetric("Просрочки", Long.toString(stats.overdue())),
                readerMetric("Процент задержек", percent),
                50,
                300),
            50,
            620);
    return new VBox(12, metrics, graph);
  }

  private static VBox readerMetric(String title, String value) {
    var tile = Desk.card(Desk.label(title, "metric-label"), Desk.label(value, "metric-value"));
    tile.getStyleClass().add("reader-metric");
    if (title.equals("Процент задержек"))
      CursorHint.install(
          tile,
          "Доля просроченных выдач среди экземпляров, срок возврата которых истёк в выбранном периоде.");
    return tile;
  }

  static VBox stock(Totals stock) {
    long borrowed = Math.max(0, stock.total() - stock.available());
    long onLoan = Math.max(0, borrowed - stock.overdue());
    var track = new HBox();
    track.getStyleClass().add("stock-track");
    RoundedCorners.clip(track, 6);
    if (stock.total() > 0) {
      addSegment(track, stock.available(), stock.total(), "segment-free", "В наличии");
      addSegment(track, onLoan, stock.total(), "segment-out", "На руках");
      addSegment(track, stock.overdue(), stock.total(), "segment-late", "Просрочено");
    }
    track.setAccessibleText("Доступно " + stock.available() + " из " + stock.total());
    var title =
        new HBox(
            10,
            Desk.label("Наличие экземпляров", "section-title"),
            Desk.spacer(),
            Desk.label("Всего: " + stock.total(), "muted"));
    title.setAlignment(Pos.CENTER_LEFT);
    var legends =
        new FlowPane(
            22,
            6,
            stockLegend("В наличии", stock.available(), "#15977c"),
            stockLegend("На руках в срок", onLoan, "#3383e9"),
            stockLegend("Просрочено", stock.overdue(), "#e27e35"));
    var tile = Desk.card(title, track, legends);
    tile.getStyleClass().add("stock-summary-card");
    tile.setId("stockChart");
    return tile;
  }

  private static HBox stockLegend(String title, long count, String color) {
    var dot = new javafx.scene.shape.Circle(4.5, Color.web(color));
    var legend =
        new HBox(7, dot, Desk.label(title, "muted"), Desk.label(Long.toString(count), "strong"));
    legend.setAlignment(Pos.CENTER_LEFT);
    return legend;
  }

  static VBox cumulative(List<Day> days, Consumer<DateRangePicker.Range> range) {
    var values = new ArrayList<Day>();
    long issued = 0, returned = 0;
    for (var day : days) {
      issued += day.issued();
      returned += day.returned();
      values.add(new Day(day.day(), issued, returned, day.hourly()));
    }
    if (issued + returned == 0) return emptyTile("Накопительное движение", 0, false);
    var plot = new Trend(values, range);
    var tile =
        Desk.card(
            Desk.label("Накопительное движение", "metric-label"),
            Desk.label(issued + "  /  " + returned, "metric-value"),
            new HBox(
                18,
                stockLegend("Выдано", issued, "#3383e9"),
                stockLegend("Возвращено", returned, "#15977c")),
            plot);
    tile.getStyleClass().add("metric-card");
    VBox.setVgrow(plot, Priority.ALWAYS);
    return tile;
  }

  private record Bar(String label, long issued, long returned) {}

  static VBox weekdayActivity(List<Day> days) {
    var issued = new long[7];
    var returned = new long[7];
    for (var day : days) {
      int i = day.time().getDayOfWeek().getValue() - 1;
      issued[i] += day.issued();
      returned[i] += day.returned();
    }
    var labels = new String[] {"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"};
    var bars = new ArrayList<Bar>();
    for (int i = 0; i < 7; i++) bars.add(new Bar(labels[i], issued[i], returned[i]));
    return bars("Активность по дням недели", bars, true);
  }

  static VBox genres(List<Popular> popular, Map<Long, Book> books) {
    var counts = new LinkedHashMap<String, Long>();
    for (var item : popular) {
      var book = books.get(item.bookId());
      var genre =
          book == null || book.genre() == null || book.genre().isBlank()
              ? "Жанр не указан"
              : book.genre();
      counts.merge(genre, item.issued(), Long::sum);
    }
    var ordered =
        counts.entrySet().stream()
            .sorted(
                Map.Entry.<String, Long>comparingByValue()
                    .reversed()
                    .thenComparing(Map.Entry::getKey))
            .toList();
    var bars = new ArrayList<Bar>();
    for (var item : ordered.stream().limit(6).toList())
      bars.add(new Bar(item.getKey(), item.getValue(), 0));
    long other = ordered.stream().skip(6).mapToLong(Map.Entry::getValue).sum();
    if (other > 0) bars.add(new Bar("Другие жанры", other, 0));
    return bars("Популярные жанры", bars, false);
  }

  private static VBox bars(String title, List<Bar> bars, boolean twoSeries) {
    long max = bars.stream().mapToLong(b -> b.issued() + b.returned()).max().orElse(0);
    if (max == 0) return emptyTile(title, 0, false);
    var tile = Desk.card(Desk.label(title, "metric-label"));
    tile.getStyleClass().add("metric-card");
    if (twoSeries)
      tile.getChildren()
          .add(
              new HBox(
                  18,
                  stockLegend("Выдано", bars.stream().mapToLong(Bar::issued).sum(), "#3383e9"),
                  stockLegend(
                      "Возвращено", bars.stream().mapToLong(Bar::returned).sum(), "#15977c")));
    else tile.getChildren().add(Desk.label("Выдачи за выбранный период", "muted"));
    var rows = new VBox(9);
    for (var item : bars) {
      var label = Desk.label(item.label(), "muted");
      label.setMinWidth(twoSeries ? 28 : 126);
      label.setPrefWidth(twoSeries ? 28 : 126);
      label.setMaxWidth(twoSeries ? 28 : 126);
      Tooltip.install(label, new Tooltip(item.label()));
      var track = new HBox();
      track.getStyleClass().add("analytics-bar-track");
      RoundedCorners.clip(track, 4);
      addSegment(track, item.issued(), max, "segment-out", "Выдано", false);
      addSegment(track, item.returned(), max, "segment-free", "Возвращено", false);
      HBox.setHgrow(track, Priority.ALWAYS);
      var total = Desk.label(Long.toString(item.issued() + item.returned()), "strong");
      total.setMinWidth(42);
      total.setAlignment(Pos.CENTER_RIGHT);
      var row = new HBox(10, label, track, total);
      row.setAlignment(Pos.CENTER_LEFT);
      rows.getChildren().add(row);
    }
    tile.getChildren().add(rows);
    return tile;
  }

  static HBox keyValue(String key, long value, String style) {
    var row =
        new HBox(
            10, Desk.label(key, style), Desk.spacer(), Desk.label(Long.toString(value), "strong"));
    row.setAlignment(Pos.CENTER_LEFT);
    row.getStyleClass().add("metric-row");
    return row;
  }

  private static ToggleButton legend(String text, String style) {
    var toggle = new ToggleButton(text);
    toggle.setSelected(true);
    toggle.getStyleClass().addAll("legend-toggle", style);
    return toggle;
  }

  private static void addSegment(HBox track, long value, long total, String style, String label) {
    addSegment(track, value, total, style, label, true);
  }

  private static void addSegment(
      HBox track, long value, long total, String style, String label, boolean showTotal) {
    if (value <= 0) return;
    var segment = new Region();
    segment.getStyleClass().add(style);
    segment.prefWidthProperty().bind(track.widthProperty().multiply((double) value / total));
    segment.setMaxWidth(Double.MAX_VALUE);
    Tooltip.install(segment, new Tooltip(label + ": " + value + (showTotal ? " из " + total : "")));
    track.getChildren().add(segment);
  }

  private static final class Trend extends Region {
    private static final double LEFT = 3;
    private static final double RIGHT = 31;
    private static final double TOP = 12;
    private static final double BOTTOM = 22;
    private final Canvas canvas = new Canvas();
    private final VBox tooltip = new VBox(5);
    private final CursorHint hint = new CursorHint(tooltip);
    private final Label tooltipDate = Desk.label("", "chart-tooltip-date");
    private final Label issuedValue = Desk.label("", "chart-tooltip-value");
    private final Label returnedValue = Desk.label("", "chart-tooltip-value");
    private final List<Day> days;
    private final Consumer<DateRangePicker.Range> range;
    private final SimpleDoubleProperty progress = new SimpleDoubleProperty(0);
    private boolean issued = true;
    private boolean returned = true;
    private boolean singleSeries;
    private String firstTitle = "Выдано";
    private String secondTitle = "Возвращено";
    private Color firstColor = BLUE;
    private int hovered = -1;
    private int selectionStart = -1;
    private int selectionEnd = -1;

    Trend(List<Day> days, Consumer<DateRangePicker.Range> range) {
      this.days = days;
      this.range = range;
      canvas.getStyleClass().add("trend-plot");
      tooltip.getStyleClass().addAll("chart-tooltip-content", "chart-hover-card");
      tooltip.setPrefWidth(196);
      tooltip.setMinWidth(196);
      tooltip.setMaxWidth(196);
      getChildren().add(canvas);
      sceneProperty()
          .addListener(
              (o, a, b) -> {
                if (b == null) hint.hide();
              });
      setMinHeight(144);
      setPrefHeight(148);
      setAccessibleText(
          "График выдач и возвратов по дням. "
              + String.join(
                  ", ",
                  days.stream()
                      .filter(d -> d.issued() + d.returned() > 0)
                      .map(Trend::description)
                      .toList()));
      canvas.setOnMouseMoved(
          event -> {
            if (days.isEmpty()
                || event.getX() < LEFT
                || event.getX() > getWidth() - RIGHT
                || event.getY() < TOP
                || event.getY() > getHeight() - BOTTOM) {
              clearHover();
              return;
            }
            int current = index(event.getX());
            if (hovered != current || !hint.showing()) {
              hovered = current;
              var day = days.get(hovered);
              tooltipDate.setText(descriptionDate(day));
              issuedValue.setText(Long.toString(day.issued()));
              returnedValue.setText(Long.toString(day.returned()));
              if (tooltip.getChildren().isEmpty()) {
                tooltip.getChildren().add(tooltipDate);
                if (issued)
                  tooltip.getChildren().add(tooltipSeries(firstTitle, issuedValue, firstColor));
                if (returned)
                  tooltip
                      .getChildren()
                      .add(tooltipSeries(secondTitle, returnedValue, returnedColor()));
              }
              draw();
            }
            hint.show(canvas, event.getScreenX(), event.getScreenY());
          });
      canvas.setOnMouseExited(e -> clearHover());
      canvas.setOnMousePressed(
          e -> {
            if (days.isEmpty() || e.getY() < TOP || e.getY() > getHeight() - BOTTOM) return;
            selectionStart = index(e.getX());
            selectionEnd = selectionStart;
            clearHover();
          });
      canvas.setOnMouseDragged(
          e -> {
            if (selectionStart < 0) return;
            selectionEnd = index(e.getX());
            draw();
          });
      canvas.setOnMouseReleased(
          e -> {
            if (selectionStart < 0) return;
            int first = Math.min(selectionStart, selectionEnd);
            int last = Math.max(selectionStart, selectionEnd);
            selectionStart = selectionEnd = -1;
            draw();
            if (last > first) {
              var start = days.get(first);
              var end = days.get(last);
              range.accept(
                  start.hourly()
                      ? new DateRangePicker.Range(start.time(), end.time().plusMinutes(59))
                      : new DateRangePicker.Range(
                          start.time().toLocalDate(), end.time().toLocalDate()));
            }
          });
      progress.addListener((o, a, b) -> draw());
      var reveal =
          new Timeline(
              new KeyFrame(Duration.ZERO, new KeyValue(progress, 0)),
              new KeyFrame(Duration.millis(380), new KeyValue(progress, 1, Interpolator.EASE_OUT)));
      reveal.play();
    }

    private int index(double x) {
      return Math.clamp(
          (int) Math.round((x - LEFT) * (days.size() - 1) / plotWidth()), 0, days.size() - 1);
    }

    void showSeries(boolean issued, boolean returned) {
      this.issued = issued;
      this.returned = returned;
      tooltip.getChildren().clear();
      clearHover();
    }

    private void clearHover() {
      hovered = -1;
      hint.hide();
      draw();
    }

    private static String description(Day day) {
      return descriptionDate(day) + "\nВыдано: " + day.issued() + "\nВозвращено: " + day.returned();
    }

    private static String descriptionDate(Day day) {
      return day.time()
          .format(
              DateTimeFormatter.ofPattern(
                  day.hourly() ? "d MMMM, HH:mm:ss" : "d MMMM yyyy", Locale.forLanguageTag("ru")));
    }

    private static HBox tooltipSeries(String title, Label value, Color color) {
      var circle = new javafx.scene.shape.Circle(5.5, color);
      var row = new HBox(7, circle, Desk.label(title, "chart-tooltip-label"), Desk.spacer(), value);
      row.setAlignment(Pos.CENTER_LEFT);
      row.setMinWidth(134);
      return row;
    }

    private Color returnedColor() {
      return singleSeries ? BLUE : GREEN;
    }

    @Override
    protected void layoutChildren() {
      canvas.setWidth(getWidth());
      canvas.setHeight(getHeight());
      draw();
    }

    private long peak() {
      return days.stream()
          .mapToLong(d -> Math.max(issued ? d.issued() : 0, returned ? d.returned() : 0))
          .max()
          .orElse(0);
    }

    private void draw() {
      var g = canvas.getGraphicsContext2D();
      g.clearRect(0, 0, getWidth(), getHeight());
      if (getWidth() < 90 || getHeight() < 45) return;
      if (days.isEmpty()) return;
      long peak = Math.max(1, peak());
      long step = Math.max(1, (long) Math.ceil((double) peak / 4));
      int ticks = Math.max(1, (int) Math.ceil((double) peak / step));
      double scale = step * ticks;
      g.setFont(Font.font("Segoe UI", 12));
      g.setLineWidth(1);
      g.setStroke(GRID);
      g.setFill(MUTED);
      g.setTextAlign(TextAlignment.LEFT);
      for (int i = 0; i <= ticks; i++) {
        double y = y(i * step, scale);
        g.strokeLine(LEFT, y, getWidth() - RIGHT, y);
        g.fillText(Long.toString(i * step), getWidth() - RIGHT + 7, y + 4, RIGHT - 9);
      }
      boolean longLabels =
          days.getFirst().hourly()
              && !days.getFirst().time().toLocalDate().equals(days.getLast().time().toLocalDate());
      int intervals =
          Math.min(days.size() - 1, (int) Math.max(1, plotWidth() / (longLabels ? 100 : 75)));
      g.setTextAlign(TextAlignment.CENTER);
      for (int i = 0; i <= intervals; i++) {
        int index =
            intervals == 0 ? 0 : (int) Math.round((double) i * (days.size() - 1) / intervals);
        var point = days.get(index);
        String text =
            point.hourly()
                ? point
                    .time()
                    .format(
                        DateTimeFormatter.ofPattern(
                            days.getFirst()
                                    .time()
                                    .toLocalDate()
                                    .equals(days.getLast().time().toLocalDate())
                                ? "HH:mm"
                                : "dd.MM HH:mm"))
                : point.time().format(TICK_DATE);
        g.fillText(
            text,
            Math.clamp(x(index), longLabels ? 38 : 18, getWidth() - (longLabels ? 38 : RIGHT + 12)),
            getHeight() - 5);
      }
      if (issued) line(false, firstColor, scale);
      if (returned) line(true, returnedColor(), scale);
      if (selectionStart >= 0 && selectionEnd >= 0) {
        double left = x(Math.min(selectionStart, selectionEnd));
        double right = x(Math.max(selectionStart, selectionEnd));
        g.setFill(Color.web("#0069e9", .12));
        g.fillRect(left, TOP, Math.max(1, right - left), getHeight() - BOTTOM - TOP);
        g.setStroke(Color.web("#0069e9", .55));
        g.strokeLine(left, TOP, left, getHeight() - BOTTOM);
        g.strokeLine(right, TOP, right, getHeight() - BOTTOM);
      }
      if (hovered >= 0) {
        double x = x(hovered);
        g.setStroke(Color.web("#a8a8a8"));
        g.setLineWidth(1);
        g.setLineDashes(3, 3);
        g.strokeLine(x, TOP, x, getHeight() - BOTTOM);
        g.setLineDashes();
        if (issued) dot(x, y(days.get(hovered).issued(), scale), firstColor);
        if (returned) dot(x, y(days.get(hovered).returned(), scale), returnedColor());
      }
    }

    private void line(boolean returnedSeries, Color color, double scale) {
      var g = canvas.getGraphicsContext2D();
      g.setStroke(color);
      g.setLineWidth(1.5);
      g.setFill(Color.color(color.getRed(), color.getGreen(), color.getBlue(), .08));
      g.beginPath();
      for (int i = 0; i < days.size(); i++) {
        double x = x(i);
        double y =
            y(
                (returnedSeries ? days.get(i).returned() : days.get(i).issued()) * progress.get(),
                scale);
        if (i == 0) g.moveTo(x, y);
        else g.lineTo(x, y);
      }
      g.stroke();
      if (days.size() == 1) {
        dot(
            x(0),
            y(
                (returnedSeries ? days.getFirst().returned() : days.getFirst().issued())
                    * progress.get(),
                scale),
            color);
      }
      g.lineTo(x(days.size() - 1), getHeight() - BOTTOM);
      g.lineTo(x(0), getHeight() - BOTTOM);
      g.closePath();
      g.fill();
    }

    private void dot(double x, double y, Color color) {
      var g = canvas.getGraphicsContext2D();
      g.setFill(Color.WHITE);
      g.fillOval(x - 4, y - 4, 8, 8);
      g.setStroke(color);
      g.setLineWidth(2);
      g.strokeOval(x - 4, y - 4, 8, 8);
    }

    private double plotWidth() {
      return Math.max(1, getWidth() - LEFT - RIGHT);
    }

    private double x(int index) {
      return LEFT + plotWidth() * (days.size() == 1 ? .5 : (double) index / (days.size() - 1));
    }

    private double y(double value, double maximum) {
      return getHeight() - BOTTOM - (getHeight() - BOTTOM - TOP) * value / maximum;
    }
  }
}
