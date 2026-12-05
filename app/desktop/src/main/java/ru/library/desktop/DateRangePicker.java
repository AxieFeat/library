package ru.library.desktop;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.function.Consumer;
import javafx.animation.*;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.shape.Rectangle;
import javafx.stage.Popup;
import javafx.stage.PopupWindow;
import javafx.util.Duration;

/** Single-month calendar with quick periods and local date/time boundaries. */
final class DateRangePicker extends Button {
  enum Preset {
    MINUTES_30("Последние 30 минут", "minutes30", 30, 0),
    HOUR_1("Последний час", "minutes60", 60, 0),
    HOURS_6("Последние 6 часов", "minutes360", 360, 0),
    HOURS_12("Последние 12 часов", "minutes720", 720, 0),
    HOURS_24("Последние 24 часа", "minutes1440", 1440, 0),
    DAYS_7("Последние 7 дней", "last7", 0, 7),
    DAYS_30("Последние 30 дней", "last30", 0, 30),
    DAYS_90("Последние 90 дней", "last90", 0, 90);

    final String title;
    final String id;
    final int minutes;
    final int days;

    Preset(String title, String id, int minutes, int days) {
      this.title = title;
      this.id = id;
      this.minutes = minutes;
      this.days = days;
    }

    Range range() {
      if (days > 0) {
        var today = LocalDate.now();
        return new Range(today.minusDays(days - 1).atStartOfDay(), today.atTime(23, 59), this);
      }
      var now = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES);
      return new Range(now.minusMinutes(minutes), now, this);
    }
  }

  record Range(LocalDateTime start, LocalDateTime end, Preset preset) {
    Range(LocalDateTime start, LocalDateTime end) {
      this(start, end, null);
    }

    Range(LocalDate from, LocalDate to) {
      this(from == null ? null : from.atStartOfDay(), to == null ? null : to.atTime(23, 59));
    }

    static Range last(int days) {
      for (var preset : Preset.values()) if (preset.days == days && days > 0) return preset.range();
      var today = LocalDate.now();
      return new Range(today.minusDays(days - 1), today);
    }

    LocalDate from() {
      return start == null ? null : start.toLocalDate();
    }

    LocalDate to() {
      return end == null ? null : end.toLocalDate();
    }

    boolean valid() {
      return start != null
          && end != null
          && !start.isAfter(end)
          && !to().isAfter(LocalDate.now())
          && !from().plusDays(365).isBefore(to());
    }

    boolean hourly() {
      return java.time.Duration.between(start, end).toMinutes() <= 7 * 24 * 60;
    }
  }

  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT);
  private static final DateTimeFormatter DATE_TIME =
      DateTimeFormatter.ofPattern("dd.MM.uuuu HH:mm").withResolverStyle(ResolverStyle.STRICT);
  private static final DateTimeFormatter MONTH =
      DateTimeFormatter.ofPattern("LLLL yyyy", Locale.forLanguageTag("ru"));
  private final Consumer<Range> changed;
  private Range range;
  private final Popup popup = new Popup();

  DateRangePicker(Range range, Consumer<Range> changed) {
    this.range = range;
    this.changed = changed;
    setId("period");
    getStyleClass().add("period-picker");
    updateTitle();
    popup.setAutoHide(true);
    popup.setAnchorLocation(PopupWindow.AnchorLocation.CONTENT_TOP_LEFT);
    popup.setConsumeAutoHidingEvents(false);
    popup.setHideOnEscape(true);
    setOnAction(
        e -> {
          if (popup.isShowing()) popup.hide();
          else showPicker();
        });
  }

  private void updateTitle() {
    setText(formatRange(range, LocalDate.now()));
    setGraphic(Desk.icon(Icons.CALENDAR));
  }

  void setRange(Range value) {
    range = value;
    updateTitle();
  }

  static String formatRange(Range range, LocalDate today) {
    if (range.preset() != null) return range.preset().title;
    String from = formatBoundary(range.start(), false, today);
    String to = formatBoundary(range.end(), true, today);
    return from.equals(to) ? from : from + " — " + to;
  }

  private static String formatBoundary(LocalDateTime value, boolean end, LocalDate today) {
    var monthNames =
        new String[] {
          "янв", "фев", "мар", "апр", "мая", "июн", "июл", "авг", "сен", "окт", "ноя", "дек"
        };
    var date = value.toLocalDate();
    String result =
        date.equals(today)
            ? "Сегодня"
            : date.getDayOfMonth() + " " + monthNames[date.getMonthValue() - 1];
    if (date.getYear() != today.getYear()) result += ", " + date.getYear();
    if (!value.toLocalTime().equals(end ? LocalTime.of(23, 59) : LocalTime.MIDNIGHT))
      result += ", " + value.format(DateTimeFormatter.ofPattern("HH:mm"));
    return result;
  }

  private void showPicker() {
    var calendar = new CalendarPanel(range);
    popup.getContent().setAll(calendar);
    popup.setOnHidden(e -> calendar.stopFlip());
    var bounds = localToScreen(getBoundsInLocal());
    if (bounds == null) return;
    popup.getScene().getStylesheets().setAll(getScene().getStylesheets());
    popup.show(this, bounds.getMaxX() - 526, bounds.getMaxY() + 6);
    var fade = new FadeTransition(Duration.millis(120), calendar);
    fade.setFromValue(0);
    fade.setToValue(1);
    fade.play();
  }

  private void choose(Range value) {
    if (!value.valid()) return;
    range = value;
    updateTitle();
    popup.hide();
    changed.accept(range);
  }

  static LocalDateTime parse(String text, boolean end) {
    var value = text.strip();
    return value.length() == 10
        ? LocalDate.parse(value, DATE).atTime(end ? LocalTime.of(23, 59) : LocalTime.MIDNIGHT)
        : LocalDateTime.parse(value, DATE_TIME);
  }

  private final class CalendarPanel extends VBox {
    private final TextField from = new TextField();
    private final TextField to = new TextField();
    private final Pane monthViewport = new Pane();
    private final StackPane titleViewport = new StackPane();
    private final Button apply = Desk.button("Применить", "applyRange", () -> choose(selected()));
    private final Label validation = Desk.label("", "form-error");
    private final VBox shortcuts = new VBox(1);
    private YearMonth visibleMonth;
    private LocalDate lastClickedDay;
    private boolean updating;
    private Preset selectedPreset;
    private ParallelTransition flip;
    private static final double MONTH_WIDTH = 266;
    private static final double MONTH_HEIGHT = 216;

    CalendarPanel(Range initial) {
      super(0);
      setPrefWidth(526);
      getStyleClass().add("date-popover");
      visibleMonth = YearMonth.from(initial.to());
      selectedPreset = initial.preset();
      from.setId("rangeFrom");
      to.setId("rangeTo");
      from.setPromptText("дд.мм.гггг чч:мм");
      to.setPromptText("дд.мм.гггг чч:мм");
      setFields(initial);
      var back = Desk.button("", "previousMonth", () -> changeMonth(-1));
      back.setGraphic(Desk.icon("M12 5 L7 10 L12 15"));
      var next = Desk.button("", "nextMonth", () -> changeMonth(1));
      next.setGraphic(Desk.icon("M8 5 L13 10 L8 15"));
      for (var button : new Button[] {back, next}) button.getStyleClass().add("calendar-nav");
      titleViewport.setAlignment(Pos.CENTER_LEFT);
      titleViewport.setMinSize(194, 32);
      titleViewport.setPrefSize(194, 32);
      titleViewport.setMaxSize(194, 32);
      HBox.setHgrow(titleViewport, Priority.ALWAYS);
      var header = new HBox(4, titleViewport, back, next);
      header.setAlignment(Pos.CENTER_LEFT);
      var week = new HBox(0);
      for (var day : new String[] {"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"}) {
        var label = Desk.label(day, "calendar-weekday");
        label.setMinWidth(38);
        label.setPrefWidth(38);
        label.setAlignment(Pos.CENTER);
        week.getChildren().add(label);
      }
      var clip = new Rectangle();
      clip.widthProperty().bind(monthViewport.widthProperty());
      clip.heightProperty().bind(monthViewport.heightProperty());
      monthViewport.setClip(clip);
      monthViewport.setMinSize(MONTH_WIDTH, MONTH_HEIGHT);
      monthViewport.setPrefSize(MONTH_WIDTH, MONTH_HEIGHT);
      monthViewport.setMaxSize(MONTH_WIDTH, MONTH_HEIGHT);
      var calendar = new VBox(8, header, week, monthViewport);
      calendar.getStyleClass().add("calendar-month-panel");
      for (var preset : Preset.values()) shortcut(preset);
      shortcuts.getStyleClass().add("calendar-shortcuts");
      shortcuts.setPrefWidth(210);
      var body = new HBox(calendar, shortcuts);
      body.getStyleClass().add("calendar-body");
      HBox.setHgrow(shortcuts, Priority.ALWAYS);
      var dates = new HBox(10, dateField("Начало", from), dateField("Конец", to));
      dates.getStyleClass().add("calendar-fields");
      for (var field : dates.getChildren()) HBox.setHgrow(field, Priority.ALWAYS);
      apply.getStyleClass().add("primary");
      validation.setWrapText(true);
      validation.setVisible(false);
      validation.managedProperty().bind(validation.visibleProperty());
      var cancel = Desk.button("Отмена", "cancelRange", popup::hide);
      cancel.getStyleClass().add("dialog-cancel");
      var actions = new HBox(8, cancel, validation, Desk.spacer(), apply);
      actions.setAlignment(Pos.CENTER_RIGHT);
      actions.getStyleClass().add("calendar-actions");
      var card = new VBox(0, body, dates);
      card.getStyleClass().add("calendar-card");
      getChildren().addAll(card, actions);
      from.textProperty().addListener((o, a, b) -> edited());
      to.textProperty().addListener((o, a, b) -> edited());
      redraw();
    }

    private VBox dateField(String name, TextField input) {
      var field = new HBox(7, Desk.icon(Icons.CALENDAR), input);
      field.getStyleClass().add("calendar-input");
      field.setAlignment(Pos.CENTER_LEFT);
      HBox.setHgrow(input, Priority.ALWAYS);
      input.setMinWidth(0);
      return new VBox(3, Desk.label(name, "muted"), field);
    }

    private void shortcut(Preset preset) {
      var button =
          Desk.button(
              preset.title,
              preset.id,
              () -> {
                var selected = preset.range();
                selectedPreset = preset;
                lastClickedDay = null;
                setFields(selected);
                visibleMonth = YearMonth.from(selected.to());
                shortcuts.getChildren().forEach(n -> n.getStyleClass().remove("range-current"));
                shortcuts.getChildren().stream()
                    .filter(n -> preset.id.equals(n.getId()))
                    .forEach(n -> n.getStyleClass().add("range-current"));
                redraw();
              });
      button.getStyleClass().add("range-option");
      if (selectedPreset == preset) button.getStyleClass().add("range-current");
      button.setMaxWidth(Double.MAX_VALUE);
      shortcuts.getChildren().add(button);
    }

    private void setFields(Range selected) {
      updating = true;
      from.setText(DATE_TIME.format(selected.start()));
      to.setText(DATE_TIME.format(selected.end()));
      updating = false;
    }

    private void edited() {
      if (updating) return;
      lastClickedDay = null;
      selectedPreset = null;
      shortcuts.getChildren().forEach(n -> n.getStyleClass().remove("range-current"));
      redraw();
    }

    private Range selected() {
      try {
        return new Range(parse(from.getText(), false), parse(to.getText(), true), selectedPreset);
      } catch (RuntimeException invalid) {
        return new Range((LocalDateTime) null, null);
      }
    }

    private void validateRange() {
      boolean valid = selected().valid();
      apply.setDisable(!valid);
      validation.setText(valid ? "" : "Проверьте даты и время.");
      validation.setVisible(!valid);
    }

    private void click(LocalDate day) {
      selectedPreset = null;
      shortcuts.getChildren().forEach(n -> n.getStyleClass().remove("range-current"));
      var previous = selected();
      if (day.equals(lastClickedDay) || !previous.valid()) {
        setFields(new Range(day, day));
      } else {
        // Outside the selection extend the corresponding edge; inside it move
        // the nearer edge. Keep the time of both boundaries.
        boolean moveStart =
            day.isBefore(previous.from())
                || (!day.isAfter(previous.to())
                    && ChronoUnit.DAYS.between(previous.from(), day)
                        <= ChronoUnit.DAYS.between(day, previous.to()));
        var start = moveStart ? day.atTime(previous.start().toLocalTime()) : previous.start();
        var end = moveStart ? previous.end() : day.atTime(previous.end().toLocalTime());
        if (start.isAfter(end)) setFields(new Range(day, day));
        else setFields(new Range(start, end));
      }
      lastClickedDay = day;
      redraw();
    }

    private Label monthTitle() {
      var text = MONTH.format(visibleMonth);
      return Desk.label(
          Character.toUpperCase(text.charAt(0)) + text.substring(1), "calendar-month");
    }

    private void redraw() {
      stopFlip();
      titleViewport.getChildren().setAll(monthTitle());
      monthViewport.getChildren().setAll(month(visibleMonth));
      validateRange();
    }

    private void stopFlip() {
      if (flip != null) flip.stop();
      flip = null;
    }

    private void changeMonth(int delta) {
      var target = visibleMonth.plusMonths(delta);
      if (target.isAfter(YearMonth.now())) return;
      if (flip != null) {
        // Each click changes the destination immediately. Never play queued
        // animations after the user stops interacting.
        stopFlip();
        var current = monthViewport.getChildren().getLast();
        current.setTranslateX(0);
        monthViewport.getChildren().setAll(current);
        var title = titleViewport.getChildren().getLast();
        title.setOpacity(1);
        titleViewport.getChildren().setAll(title);
      }
      var old = monthViewport.getChildren().getFirst();
      old.setMouseTransparent(true);
      var oldTitle = titleViewport.getChildren().getFirst();
      visibleMonth = target;
      var fresh = month(visibleMonth);
      var freshTitle = monthTitle();
      fresh.setTranslateX(delta * MONTH_WIDTH);
      freshTitle.setOpacity(0);
      monthViewport.getChildren().add(fresh);
      titleViewport.getChildren().add(freshTitle);
      monthViewport.applyCss();
      fresh.layout();
      titleViewport.applyCss();
      titleViewport.layout();
      var duration = Duration.millis(220);
      var easing = Interpolator.SPLINE(.22, .61, .36, 1);
      var outgoing = new TranslateTransition(duration, old);
      outgoing.setToX(-delta * MONTH_WIDTH);
      outgoing.setInterpolator(easing);
      var incoming = new TranslateTransition(duration, fresh);
      incoming.setFromX(delta * MONTH_WIDTH);
      incoming.setToX(0);
      incoming.setInterpolator(easing);
      var hideTitle = new FadeTransition(duration, oldTitle);
      hideTitle.setToValue(0);
      hideTitle.setInterpolator(easing);
      var showTitle = new FadeTransition(duration, freshTitle);
      showTitle.setFromValue(0);
      showTitle.setToValue(1);
      showTitle.setInterpolator(easing);
      flip = new ParallelTransition(outgoing, incoming, hideTitle, showTitle);
      flip.setOnFinished(
          e -> {
            monthViewport.getChildren().setAll(fresh);
            titleViewport.getChildren().setAll(freshTitle);
            flip = null;
          });
      flip.play();
    }

    private GridPane month(YearMonth month) {
      var grid = new GridPane();
      grid.setManaged(false);
      grid.resizeRelocate(0, 0, MONTH_WIDTH, MONTH_HEIGHT);
      grid.setVgap(2);
      var start = month.atDay(1);
      int offset = start.getDayOfWeek().getValue() - 1;
      var selection = selected();
      for (int i = 0; i < 42; i++) {
        var day = start.plusDays(i - offset);
        var button =
            Desk.button(Integer.toString(day.getDayOfMonth()), "date-" + day, () -> click(day));
        button.getStyleClass().add("calendar-day");
        boolean inside = YearMonth.from(day).equals(month);
        button.setDisable(day.isAfter(LocalDate.now()));
        if (!inside) button.getStyleClass().add("calendar-outside");
        if (selection.valid()) {
          if (day.equals(selection.from()) || day.equals(selection.to())) {
            button.getStyleClass().add("calendar-edge");
            if (!selection.from().equals(selection.to()))
              button
                  .getStyleClass()
                  .add(day.equals(selection.from()) ? "calendar-start" : "calendar-end");
          } else if (day.isAfter(selection.from()) && day.isBefore(selection.to()))
            button.getStyleClass().add("calendar-in-range");
        }
        grid.add(button, i % 7, i / 7);
      }
      return grid;
    }
  }
}
