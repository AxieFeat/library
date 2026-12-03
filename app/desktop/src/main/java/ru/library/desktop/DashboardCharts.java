package ru.library.desktop;

import static ru.library.desktop.LibraryData.*;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import javafx.geometry.Pos;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;

final class DashboardCharts {
  private static final Color MINT = Color.web("#146756");
  private static final Color BLUE = Color.web("#486e9d");
  private static final Color GRID = Color.web("#d7ddd4");
  private static final Color MUTED = Color.web("#59665d");
  private static final DateTimeFormatter TICK_DATE = DateTimeFormatter.ofPattern("dd.MM");

  private DashboardCharts() {}

  static VBox trend(List<Day> days) {
    var chart = new Trend(days);
    long issued = days.stream().mapToLong(Day::issued).sum();
    long returned = days.stream().mapToLong(Day::returned).sum();
    var card =
        Desk.card(
            Desk.label("Движение фонда", "section-title"),
            new HBox(
                18,
                Desk.label("●  Выдано  " + issued, "mint"),
                Desk.label("●  Возвращено  " + returned, "blue")));
    var noEvents = issued + returned == 0;
    if (noEvents)
      card.getChildren()
          .add(
              new javafx.scene.layout.StackPane(
                  chart, Desk.label("За этот период операций не было", "chart-empty")));
    else card.getChildren().add(chart);
    card.setId("trendChart");
    return card;
  }

  static VBox stock(Totals stock) {
    var track = new HBox();
    track.getStyleClass().add("stock-track");
    long borrowed = stock.total() - stock.available();
    if (stock.total() > 0) {
      addSegment(track, stock.available(), stock.total(), "segment-free");
      addSegment(track, borrowed - stock.overdue(), stock.total(), "segment-out");
      addSegment(track, stock.overdue(), stock.total(), "segment-late");
    }
    track.setAccessibleText("Доступно " + stock.available() + " из " + stock.total());
    var box =
        Desk.card(
            Desk.label("Наличие экземпляров", "section-title"),
            Desk.label(Long.toString(stock.available()), "reading-large"),
            Desk.label(
                stock.total() == 0
                    ? "Экземпляры ещё не зарегистрированы"
                    : "Доступно для выдачи из " + stock.total(),
                "muted"),
            track,
            keyValue("●  На руках в срок", borrowed - stock.overdue(), "blue"),
            keyValue(
                "●  Срок возврата прошёл",
                stock.overdue(),
                stock.overdue() > 0 ? "warning-text" : "muted"));
    box.setId("stockChart");
    return box;
  }

  static HBox keyValue(String key, long value, String style) {
    var line =
        new HBox(
            10, Desk.label(key, style), Desk.spacer(), Desk.label(Long.toString(value), "strong"));
    line.setAlignment(Pos.CENTER_LEFT);
    return line;
  }

  private static void addSegment(HBox track, long value, long total, String style) {
    if (value == 0) return;
    var band = new Region();
    band.getStyleClass().add(style);
    band.prefWidthProperty().bind(track.widthProperty().multiply((double) value / total));
    HBox.setHgrow(band, Priority.NEVER);
    track.getChildren().add(band);
  }

  private static final class Trend extends Region {
    private static final double LEFT = 33;
    private static final double RIGHT = 13;
    private static final double TOP = 14;
    private static final double BOTTOM = 29;
    private final Canvas canvas = new Canvas();
    private final List<Day> days;

    Trend(List<Day> days) {
      this.days = days;
      getChildren().add(canvas);
      setMinHeight(144);
      setPrefHeight(173);
      setAccessibleText(
          "График выдач и возвратов по дням. "
              + String.join(
                  ", ",
                  days.stream()
                      .filter(d -> d.issued() + d.returned() > 0)
                      .map(Trend::description)
                      .toList()));
      var tooltip = new Tooltip();
      Tooltip.install(canvas, tooltip);
      canvas.setOnMouseMoved(
          event -> {
            int index = (int) Math.round((event.getX() - LEFT) * (days.size() - 1) / plotWidth());
            if (index >= 0 && index < days.size()) tooltip.setText(description(days.get(index)));
          });
    }

    private static String description(Day day) {
      return date(day.day()) + "  ·  Выдано " + day.issued() + "  ·  Возвращено " + day.returned();
    }

    @Override
    protected void layoutChildren() {
      canvas.setWidth(getWidth());
      canvas.setHeight(getHeight());
      var g = canvas.getGraphicsContext2D();
      g.clearRect(0, 0, getWidth(), getHeight());
      if (days.isEmpty() || getWidth() < 90) return;
      long peak = days.stream().mapToLong(d -> Math.max(d.issued(), d.returned())).max().orElse(0);
      long step = Math.max(1, (long) Math.ceil((double) peak / 4));
      int ticks = Math.max(1, (int) Math.ceil((double) peak / step));
      double scale = step * ticks;
      g.setFont(Font.font("Segoe UI", 11));
      g.setLineWidth(1);
      g.setStroke(GRID);
      g.setFill(MUTED);
      for (int i = 0; i <= ticks; i++) {
        double y = y(i * step, scale);
        g.strokeLine(LEFT, y, getWidth() - RIGHT, y);
        g.fillText(Long.toString(i * step), 0, y + 4, LEFT - 5);
      }
      int intervals = Math.min(days.size() - 1, (int) Math.max(1, plotWidth() / 67));
      for (int i = 0; i <= intervals; i++) {
        int index =
            intervals == 0 ? 0 : (int) Math.round((double) i * (days.size() - 1) / intervals);
        String text = LocalDate.parse(days.get(index).day()).format(TICK_DATE);
        g.fillText(text, Math.min(x(index) - 13, getWidth() - 30), getHeight() - 8);
      }
      if (peak == 0) return;
      line(false, MINT, scale);
      line(true, BLUE, scale);
    }

    private void line(boolean returned, Color color, double scale) {
      var g = canvas.getGraphicsContext2D();
      g.setStroke(color);
      g.setFill(color);
      g.setLineWidth(2);
      g.setLineDashes(returned ? new double[] {5, 4} : new double[0]);
      g.beginPath();
      for (int i = 0; i < days.size(); i++) {
        long amount = returned ? days.get(i).returned() : days.get(i).issued();
        double x = x(i), y = y(amount, scale);
        if (i == 0) g.moveTo(x, y);
        else g.lineTo(x, y);
        if (amount > 0) g.fillOval(x - 3, y - 3, 6, 6);
      }
      g.stroke();
      g.setLineDashes();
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
