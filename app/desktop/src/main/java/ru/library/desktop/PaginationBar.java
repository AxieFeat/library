package ru.library.desktop;

import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;

/** Two views of one pagination model, so editing either field updates the other immediately. */
final class PaginationBar extends BorderPane {
  static final class Model {
    final StringProperty pageText = new SimpleStringProperty();
    final ObjectProperty<Integer> size = new SimpleObjectProperty<>();
    final LongProperty count = new SimpleLongProperty();
    final IntegerProperty last = new SimpleIntegerProperty(1);
    private Runnable changed = () -> {};
    private boolean quiet;
    private boolean countKnown;
    private boolean commitRequested;

    Model(int page, int pageSize) {
      pageText.set(Integer.toString(page));
      size.set(pageSize);
      pageText.addListener(
          (o, a, b) -> {
            if (!quiet) changed.run();
          });
      size.addListener(
          (o, a, b) -> {
            if (b == null) return;
            reset();
            updateLast();
            changed.run();
          });
    }

    void onChange(Runnable change) {
      changed = change;
    }

    int page() {
      try {
        return Integer.parseInt(pageText.get());
      } catch (NumberFormatException ignored) {
        return 0;
      }
    }

    int size() {
      return size.get();
    }

    boolean outOfRange() {
      return page() < 1 || (countKnown && page() > last.get());
    }

    void setCount(long value) {
      countKnown = true;
      count.set(value);
      updateLast();
      if (commitRequested) {
        commitRequested = false;
        commit();
      }
    }

    void invalidateCount() {
      countKnown = false;
      commitRequested = false;
    }

    private void updateLast() {
      last.set(Math.max(1, (int) Math.min(Integer.MAX_VALUE, (count.get() + size() - 1) / size())));
    }

    void reset() {
      quiet = true;
      pageText.set("1");
      quiet = false;
    }

    void go(int target) {
      pageText.set(Integer.toString(Math.clamp(target, 1, last.get())));
    }

    void commit() {
      if (!countKnown && page() > 0) {
        commitRequested = true;
        return;
      }
      if (outOfRange()) go(page());
      else if (!pageText.get().equals(Integer.toString(page()))) go(page());
    }
  }

  PaginationBar(Model model, String kind, String place) {
    getStyleClass().add("pagination-bar");
    String suffix = Character.toUpperCase(kind.charAt(0)) + kind.substring(1) + place;
    var first =
        arrow(
            "M4 5 L4 15 M14 5 L9 10 L14 15",
            "first" + suffix,
            "Первая страница",
            () -> model.go(1));
    var previous =
        arrow(
            "M12 5 L7 10 L12 15",
            "previous" + suffix,
            "Предыдущая страница",
            () -> model.go(model.page() - 1));
    var next =
        arrow(
            "M8 5 L13 10 L8 15",
            "next" + suffix,
            "Следующая страница",
            () -> model.go(model.page() + 1));
    var end =
        arrow(
            "M16 5 L16 15 M6 5 L11 10 L6 15",
            "last" + suffix,
            "Последняя страница",
            () -> model.go(model.last.get()));
    first
        .disableProperty()
        .bind(Bindings.createBooleanBinding(() -> model.page() <= 1, model.pageText));
    previous.disableProperty().bind(first.disableProperty());
    next.disableProperty()
        .bind(
            Bindings.createBooleanBinding(
                () -> model.page() >= model.last.get(), model.pageText, model.last));
    end.disableProperty().bind(next.disableProperty());

    var number = new TextField();
    number.setId(kind + "Page" + place);
    number.getStyleClass().add("page-number");
    number.setTextFormatter(
        new TextFormatter<>(c -> c.getControlNewText().matches("[0-9]{0,9}") ? c : null));
    number.textProperty().bindBidirectional(model.pageText);
    number.setAccessibleText("Номер страницы");
    number.setOnAction(e -> model.commit());
    number
        .focusedProperty()
        .addListener(
            (o, a, b) -> {
              if (!b) model.commit();
            });
    var total = Desk.label("", "pagination-total");
    total.textProperty().bind(model.last.asString("из %d"));
    var indicator = new HBox(6, number, total);
    indicator.setAlignment(Pos.CENTER);
    indicator.getStyleClass().add("pagination-indicator");
    var controls = new HBox(2, first, previous, indicator, next, end);
    controls.getStyleClass().add("pagination-controls");
    controls.setAlignment(Pos.CENTER);
    controls.setMaxWidth(Region.USE_PREF_SIZE);

    var caption = Desk.label("", "table-count");
    caption.setId(kind + "Count" + place);
    caption
        .textProperty()
        .bind(Bindings.createStringBinding(() -> records(model.count.get()), model.count));
    var left = new HBox(caption);
    left.setAlignment(Pos.CENTER_LEFT);
    var size = new ComboBox<Integer>(FXCollections.observableArrayList(10, 25, 50, 100));
    size.setId(kind + "Size" + place);
    size.getStyleClass().add("page-size");
    size.setAccessibleText("Записей на странице");
    size.valueProperty().bindBidirectional(model.size);
    var sizeCaption = Desk.label("Записей:", "pagination-total");
    sizeCaption.setMinWidth(Region.USE_PREF_SIZE);
    var right = new HBox(6, sizeCaption, size);
    right.setAlignment(Pos.CENTER_RIGHT);
    left.setPrefWidth(148);
    right.setPrefWidth(148);
    sizeCaption.visibleProperty().bind(widthProperty().greaterThan(540));
    sizeCaption.managedProperty().bind(sizeCaption.visibleProperty());
    setLeft(left);
    setCenter(controls);
    setRight(right);
    BorderPane.setAlignment(controls, Pos.CENTER);
  }

  private static Button arrow(String path, String id, String title, Runnable action) {
    var button = Desk.button("", id, action);
    button.setGraphic(Desk.icon(path));
    button.getStyleClass().add("page-control");
    button.setTooltip(new Tooltip(title));
    button.setAccessibleText(title);
    return button;
  }

  private static String records(long count) {
    long last = count % 10, tens = count % 100;
    String noun =
        tens >= 11 && tens <= 14
            ? "записей"
            : last == 1 ? "запись" : last >= 2 && last <= 4 ? "записи" : "записей";
    return count + " " + noun;
  }
}
