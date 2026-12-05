package ru.library.desktop;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.beans.InvalidationListener;
import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.beans.value.WeakChangeListener;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.control.*;
import javafx.scene.control.skin.NestedTableColumnHeader;
import javafx.scene.control.skin.TableHeaderRow;
import javafx.scene.control.skin.TableViewSkin;
import javafx.scene.control.skin.TableViewSkinBase;
import javafx.scene.control.skin.VirtualFlow;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.SVGPath;
import javafx.util.Duration;

/** Common sizing, column behavior and cell rendering for all dashboard tables. */
final class TableStyle {
  private static final double HEADER_HEIGHT = 44;
  private static final double TABLE_CHROME = HEADER_HEIGHT + 7;
  private static final double VERTICAL_BAR_WIDTH = 13;
  private static final double HORIZONTAL_BAR_THICKNESS = 13;
  private static final double HORIZONTAL_BAR_HEIGHT = 15;
  private static final PseudoClass ACTIVE = PseudoClass.getPseudoClass("active");
  private static final PseudoClass VERTICAL_SCROLLBAR =
      PseudoClass.getPseudoClass("vertical-scrollbar");
  private static final PseudoClass HORIZONTAL_SCROLLBAR =
      PseudoClass.getPseudoClass("horizontal-scrollbar");
  private static final PseudoClass LAST_DATA_ROW = PseudoClass.getPseudoClass("last-data-row");
  private static final PseudoClass PAINTED = PseudoClass.getPseudoClass("painted");
  private static final PseudoClass PAINT_START = PseudoClass.getPseudoClass("paint-start");
  private static final PseudoClass PAINT_END = PseudoClass.getPseudoClass("paint-end");
  private static final String ROW_FILL = "dashboard-row-fill";

  private TableStyle() {}

  static <T> TableView<T> configure(TableView<T> table, String empty, double rowHeight) {
    table.getStyleClass().add("dashboard-table");
    table.setMinWidth(0);
    RoundedCorners.clip(table, 9);
    new SmoothListScroll(table);
    // Fit the initial columns to the viewport, but keep the skin's horizontal scrollbar enabled.
    // Once a column is manually resized, never compensate by changing its neighbours.
    table.setColumnResizePolicy(new IndependentColumnResize());
    table.setFixedCellSize(rowHeight);
    table.setPlaceholder(Desk.label(empty, "chart-empty"));
    VBox.setVgrow(table, Priority.ALWAYS);
    table.getColumns().forEach(column -> prepareColumn(table, column));
    table
        .getColumns()
        .addListener(
            (javafx.collections.ListChangeListener<TableColumn<T, ?>>)
                change -> {
                  while (change.next()) {
                    for (var column : change.getAddedSubList()) prepareColumn(table, column);
                  }
                });
    table
        .getSortOrder()
        .addListener(
            (InvalidationListener)
                observable -> {
                  for (var column : table.getColumns()) {
                    if (column.getGraphic() instanceof SortIndicator indicator) indicator.update();
                  }
                });
    fit(table);
    table.setSkin(new DashboardTableSkin<>(table));
    return table;
  }

  static void fit(TableView<?> table) {
    double rows = table.getItems().isEmpty() ? 68 : rowsHeight(table);
    double chrome =
        TABLE_CHROME
            + (table.getPseudoClassStates().contains(HORIZONTAL_SCROLLBAR)
                ? HORIZONTAL_BAR_HEIGHT
                : 0);
    double full = chrome + rows;
    table.setMinHeight(Math.min(full, chrome + rowHeight(table) * 3));
    if (!table.prefHeightProperty().isBound())
      table.setPrefHeight(Math.min(full, chrome + rowHeight(table) * 6));
    table.setMaxHeight(full);
  }

  private static final String ROW_HEIGHT = "dashboard-row-height";
  private static final String ROW_SIZING = "dashboard-row-sizing";

  static <T> void variableRows(
      TableView<T> table, double normalHeight, java.util.function.ToDoubleFunction<T> heights) {
    table.getProperties().put(ROW_HEIGHT, normalHeight);
    table.getProperties().put(ROW_SIZING, heights);
    table.setFixedCellSize(-1);
    fit(table);
  }

  /** Equal non-null keys form a continuous colored group, independent of virtualization. */
  static <T> void rowFill(TableView<T> table, Function<T, String> fill) {
    table.getProperties().put(ROW_FILL, fill);
    table.requestLayout();
  }

  static double rowHeight(TableView<?> table) {
    return table.getFixedCellSize() > 0
        ? table.getFixedCellSize()
        : (double) table.getProperties().getOrDefault(ROW_HEIGHT, 40.0);
  }

  @SuppressWarnings("unchecked")
  private static <T> double rowsHeight(TableView<T> table) {
    var sizing = (java.util.function.ToDoubleFunction<T>) table.getProperties().get(ROW_SIZING);
    return sizing == null
        ? table.getItems().size() * rowHeight(table)
        : table.getItems().stream().mapToDouble(sizing).sum();
  }

  static void unavailable(TableView<?> table, String message) {
    table.getItems().clear();
    if (!(table.getPlaceholder() instanceof Label label) || !message.equals(label.getText()))
      table.setPlaceholder(Desk.label(message, "muted"));
    fit(table);
  }

  private static final class IndependentColumnResize
      implements javafx.util.Callback<TableView.ResizeFeatures, Boolean> {
    private boolean manuallySized;

    @SuppressWarnings({"rawtypes", "unchecked"})
    void fitToWidth(TableView<?> table, double width) {
      if (manuallySized || width <= 0 || table.getVisibleLeafColumns().isEmpty()) return;
      var columns = table.getVisibleLeafColumns();
      double minimum = columns.stream().mapToDouble(c -> Math.ceil(c.getMinWidth())).sum();
      double total = Math.max(minimum, Math.floor(width));
      double current = columns.stream().mapToDouble(TableColumn::getWidth).sum();
      if (Math.abs(current - total) <= .25) return;
      double extra = total - minimum;
      double weight =
          columns.stream().mapToDouble(c -> Math.max(1, c.getPrefWidth() - c.getMinWidth())).sum();
      var features = new TableView.ResizeFeatures(table, null, 0.0);
      double assigned = 0;
      for (int i = 0; i < columns.size(); i++) {
        var column = columns.get(i);
        double target =
            i == columns.size() - 1
                ? total - assigned
                : Math.ceil(column.getMinWidth())
                    + Math.floor(
                        extra * Math.max(1, column.getPrefWidth() - column.getMinWidth()) / weight);
        features.setColumnWidth(column, target);
        assigned += column.getWidth();
      }
    }

    @Override
    public Boolean call(TableView.ResizeFeatures features) {
      if (features.getColumn() != null) {
        manuallySized = true;
        boolean resized = TableView.UNCONSTRAINED_RESIZE_POLICY.call(features);
        TableView<?> table = features.getTable();
        double width =
            table.getVisibleLeafColumns().stream().mapToDouble(TableColumn::getWidth).sum();
        if (features.getContentWidth() > 0
            && width > features.getContentWidth() + .5
            && !table.getPseudoClassStates().contains(HORIZONTAL_SCROLLBAR)) {
          // Reserve the bar before the next layout; otherwise a short table can
          // temporarily lose a row and acquire an unnecessary vertical scrollbar.
          table.pseudoClassStateChanged(HORIZONTAL_SCROLLBAR, true);
          fit(table);
        }
        return resized;
      }
      if (!manuallySized && features.getContentWidth() > 0) {
        fitToWidth(features.getTable(), features.getContentWidth());
        return true;
      }
      return true;
    }

    @Override
    public String toString() {
      return "independent-resize";
    }
  }

  /** Exposes layout state without replacing row factories or the native column drag handlers. */
  private static final class DashboardTableSkin<T> extends TableViewSkin<T> {
    DashboardTableSkin(TableView<T> table) {
      super(table);
      var flow = (DashboardFlow<T>) getVirtualFlow();
      flow.table = table;
      var verticalVisible = flow.verticalBar().visibleProperty().and(flow.suppressVertical.not());
      verticalVisible.addListener(
          (o, a, b) -> table.pseudoClassStateChanged(VERTICAL_SCROLLBAR, b));
      // Retain the binding for the lifetime of the skin.
      flow.verticalVisible = verticalVisible;
      var horizontalVisible =
          flow.horizontalBar().visibleProperty().and(flow.suppressHorizontal.not());
      flow.horizontalVisible = horizontalVisible;
      horizontalVisible.addListener(
          (o, a, b) -> {
            table.pseudoClassStateChanged(HORIZONTAL_SCROLLBAR, b);
            // Bar visibility can change during a layout pass. Defer the preferred-height
            // adjustment so the enclosing VBox does not discard the new layout request.
            javafx.application.Platform.runLater(() -> fit(table));
          });
      table.pseudoClassStateChanged(VERTICAL_SCROLLBAR, verticalVisible.get());
      table.pseudoClassStateChanged(HORIZONTAL_SCROLLBAR, horizontalVisible.get());
      fit(table);
    }

    @Override
    protected VirtualFlow<TableRow<T>> createVirtualFlow() {
      return new DashboardFlow<>();
    }

    @Override
    protected TableHeaderRow createTableHeaderRow() {
      return new DashboardHeaderRow(this);
    }
  }

  /** Draws the divider independently of the native resize hitbox. */
  private static final class DashboardHeaderRow extends TableHeaderRow {
    private final TableView<?> table;
    private final Button settings;
    private final Region settingsBackdrop = new Region();
    private final ContextMenu menu = new ContextMenu();

    DashboardHeaderRow(TableViewSkinBase<?, ?, ?, ?, ?> skin) {
      super(skin);
      table = (TableView<?>) skin.getSkinnable();
      ((DashboardRootHeader) getRootHeader()).attach(table);
      settings =
          Desk.button(
              "",
              "",
              () -> {
                if (menu.isShowing()) menu.hide();
                else openSettings();
              });
      settings.getStyleClass().add("table-settings-button");
      settings.setGraphic(Desk.icon(Icons.GEAR));
      settings.setAccessibleText("Настройки столбцов");
      settings.setManaged(false);
      settingsBackdrop.setManaged(false);
      settingsBackdrop.setMouseTransparent(true);
      settingsBackdrop.getStyleClass().add("table-settings-backdrop");
      menu.getStyleClass().add("column-settings-menu");
      getChildren().addAll(settingsBackdrop, settings);
    }

    @Override
    protected void layoutChildren() {
      super.layoutChildren();
      if (settings == null) return;
      settingsBackdrop.toFront();
      settings.toFront();
      double backdropWidth = Math.min(60, getWidth());
      settingsBackdrop.resizeRelocate(
          getWidth() - backdropWidth, 0, backdropWidth, Math.max(0, getHeight() - 1));
      settings.resizeRelocate(Math.max(0, getWidth() - 34), (getHeight() - 28) / 2, 28, 28);
    }

    private void openSettings() {
      menu.getItems().clear();
      var checks = new java.util.LinkedHashMap<TableColumn<?, ?>, CheckBox>();
      Runnable update =
          () -> {
            long visible = table.getColumns().stream().filter(TableColumn::isVisible).count();
            checks.forEach(
                (column, check) -> {
                  check.setSelected(column.isVisible());
                  check.setDisable(visible == 1 && column.isVisible());
                });
          };
      for (var column : table.getColumns()) {
        var check = new CheckBox(column.getText().isBlank() ? "Действия" : column.getText());
        check.getStyleClass().add("column-settings-check");
        check.setMaxWidth(Double.MAX_VALUE);
        checks.put(column, check);
        var item = new CustomMenuItem(check, false);
        item.getStyleClass().add("column-settings-item");
        menu.getItems().add(item);
        check.setOnAction(
            e -> {
              if (check.isSelected()
                  || table.getColumns().stream().filter(TableColumn::isVisible).count() > 1) {
                column.setVisible(check.isSelected());
                if (!check.isSelected()) table.getSortOrder().remove(column);
                table.requestLayout();
              }
              update.run();
            });
      }
      update.run();
      var bounds = settings.localToScreen(settings.getBoundsInLocal());
      if (bounds == null) return;
      menu.getScene().getStylesheets().setAll(table.getScene().getStylesheets());
      menu.show(settings, bounds.getMinX(), bounds.getMaxY() + 4);
      menu.setX(bounds.getMaxX() - menu.getWidth());
    }

    @Override
    protected NestedTableColumnHeader createRootHeader() {
      return new DashboardRootHeader();
    }
  }

  /** The overlay lives inside the scrolling root header, not the fixed viewport. */
  private static final class DashboardRootHeader extends NestedTableColumnHeader {
    private final Group dividers = new Group();
    private final Map<Rectangle, AnimatedDivider> handles = new LinkedHashMap<>();
    private TableView<?> table;

    DashboardRootHeader() {
      super(null);
      dividers.setManaged(false);
      dividers.setMouseTransparent(true);
    }

    void attach(TableView<?> table) {
      this.table = table;
      syncDividers();
    }

    @Override
    protected void layoutChildren() {
      super.layoutChildren();
      if (table == null) return;
      syncDividers();
      if (getChildren().getLast() != dividers) dividers.toFront();
    }

    private void syncDividers() {
      var current =
          getChildrenUnmodifiable().stream()
              .filter(node -> node instanceof Rectangle)
              .map(node -> (Rectangle) node)
              .toList();
      handles
          .entrySet()
          .removeIf(
              entry -> {
                if (current.contains(entry.getKey())) return false;
                entry.getValue().dispose();
                return true;
              });
      for (var handle : current)
        handles.computeIfAbsent(handle, rectangle -> new AnimatedDivider(rectangle, table));
      var lines = handles.values().stream().map(divider -> divider.line).toList();
      if (!dividers.getChildren().equals(lines)) dividers.getChildren().setAll(lines);
      if (!getChildren().contains(dividers)) getChildren().add(dividers);
    }
  }

  private static final class AnimatedDivider {
    private static final Color REST = Color.web("#dedede");
    private static final Color HIGHLIGHT = Color.web("#0069e9");
    private static final double REST_HEIGHT = 21;
    private static final double DURATION_MS = 150;
    private final Rectangle line = new Rectangle();
    private final SimpleDoubleProperty progress = new SimpleDoubleProperty();
    private final Timeline animation = new Timeline();
    private boolean hovered;
    private boolean dragging;
    private double target;

    AnimatedDivider(Rectangle handle, TableView<?> table) {
      handle.getStyleClass().add("column-width-handle");
      line.getStyleClass().add("column-divider-line");
      line.getProperties().put("TableColumn", handle.getProperties().get("TableColumn"));
      line.setMouseTransparent(true);
      line.widthProperty().bind(progress.add(1));
      line.heightProperty()
          .bind(
              Bindings.createDoubleBinding(
                  () -> {
                    double full = handle.getHeight();
                    double rest = Math.min(REST_HEIGHT, full);
                    return rest + (full - rest) * progress.get();
                  },
                  handle.heightProperty(),
                  progress));
      line.xProperty()
          .bind(
              handle
                  .layoutXProperty()
                  .add(handle.xProperty())
                  .add(handle.widthProperty().divide(2))
                  .subtract(1));
      line.yProperty()
          .bind(
              handle
                  .layoutYProperty()
                  .add(handle.yProperty())
                  .add(handle.heightProperty().divide(2))
                  .subtract(line.heightProperty().divide(2)));
      line.fillProperty()
          .bind(
              Bindings.createObjectBinding(
                  () -> REST.interpolate(HIGHLIGHT, progress.get()), progress));
      line.visibleProperty().bind(handle.visibleProperty());
      line.opacityProperty()
          .bind(
              Bindings.createDoubleBinding(
                  () -> {
                    var columns = table.getVisibleLeafColumns();
                    return !columns.isEmpty()
                            && columns.getLast() == line.getProperties().get("TableColumn")
                        ? progress.get()
                        : 1;
                  },
                  table.getVisibleLeafColumns(),
                  progress));

      handle
          .hoverProperty()
          .addListener(
              (o, a, b) -> {
                hovered = b;
                animate();
              });
      // Do not replace or consume the native JavaFX drag handlers.
      handle.addEventFilter(
          MouseEvent.MOUSE_ENTERED,
          e -> {
            hovered = true;
            animate();
          });
      handle.addEventFilter(
          MouseEvent.MOUSE_EXITED,
          e -> {
            hovered = false;
            animate();
          });
      handle.addEventFilter(
          MouseEvent.MOUSE_PRESSED,
          e -> {
            dragging = true;
            animate();
          });
      handle.addEventFilter(
          MouseEvent.MOUSE_RELEASED,
          e -> {
            dragging = false;
            animate();
          });
      hovered = handle.isHover();
      animate();
    }

    private void animate() {
      double next = hovered || dragging ? 1 : 0;
      if (target == next) return;
      target = next;
      animation.stop();
      animation
          .getKeyFrames()
          .setAll(
              new KeyFrame(
                  Duration.millis(Math.max(1, DURATION_MS * Math.abs(next - progress.get()))),
                  new KeyValue(progress, next, Interpolator.EASE_BOTH)));
      animation.playFromStart();
    }

    void dispose() {
      animation.stop();
      line.xProperty().unbind();
      line.yProperty().unbind();
      line.widthProperty().unbind();
      line.heightProperty().unbind();
      line.fillProperty().unbind();
      line.visibleProperty().unbind();
      line.opacityProperty().unbind();
    }
  }

  private static final class DashboardFlow<T> extends VirtualFlow<TableRow<T>> {
    private final SimpleBooleanProperty suppressVertical = new SimpleBooleanProperty();
    private final SimpleBooleanProperty suppressHorizontal = new SimpleBooleanProperty();
    private javafx.beans.binding.BooleanBinding verticalVisible;
    private javafx.beans.binding.BooleanBinding horizontalVisible;
    private TableView<T> table;

    DashboardFlow() {
      // JavaFX can report a vertical scrollbar even if all fixed-height rows fit
      // when a horizontal bar is present. Eliminate its gutter, not just its paint.
      var width = Bindings.when(suppressVertical).then(0.0).otherwise(VERTICAL_BAR_WIDTH);
      verticalBar().minWidthProperty().bind(width);
      verticalBar().prefWidthProperty().bind(width);
      verticalBar().maxWidthProperty().bind(width);
      verticalBar()
          .opacityProperty()
          .bind(Bindings.when(suppressVertical).then(0.0).otherwise(1.0));
      verticalBar().mouseTransparentProperty().bind(suppressVertical);

      // The native flow may retain its previous maximum row breadth while the window
      // is being maximized. Use the actual column widths to suppress a stale bar.
      var height = Bindings.when(suppressHorizontal).then(0.0).otherwise(HORIZONTAL_BAR_THICKNESS);
      horizontalBar().minHeightProperty().bind(height);
      horizontalBar().prefHeightProperty().bind(height);
      horizontalBar().maxHeightProperty().bind(height);
      horizontalBar()
          .opacityProperty()
          .bind(Bindings.when(suppressHorizontal).then(0.0).otherwise(1.0));
      horizontalBar().mouseTransparentProperty().bind(suppressHorizontal);
    }

    ScrollBar verticalBar() {
      return getVbar();
    }

    ScrollBar horizontalBar() {
      return getHbar();
    }

    @Override
    protected void setCellIndex(TableRow<T> row, int index) {
      super.setCellIndex(row, index);
      markLast(row);
    }

    @Override
    protected void layoutChildren() {
      updateScrollbarSpace();
      if (suppressVertical.get() && getPosition() > 0) setPosition(0);
      if (suppressHorizontal.get() && horizontalBar().getValue() != horizontalBar().getMin())
        horizontalBar().setValue(horizontalBar().getMin());
      super.layoutChildren();
      if (updateScrollbarSpace()) {
        javafx.application.Platform.runLater(this::requestLayout);
      }
      if (suppressHorizontal.get() && horizontalBar().getValue() != horizontalBar().getMin())
        horizontalBar().setValue(horizontalBar().getMin());
      for (var row : getCells()) markLast(row);
    }

    private boolean updateScrollbarSpace() {
      if (table == null || getWidth() <= 0 || getHeight() <= 0) return false;
      double columns =
          table.getVisibleLeafColumns().stream().mapToDouble(TableColumn::getWidth).sum();
      double rows = rowsHeight(table);
      // Solve both axes from scratch. A previously-visible scrollbar must not
      // reduce the available space and keep the other scrollbar alive.
      boolean vertical = rows > getHeight();
      if (table.getColumnResizePolicy() instanceof IndependentColumnResize policy
          && !policy.manuallySized) {
        policy.fitToWidth(table, getWidth() - (vertical ? VERTICAL_BAR_WIDTH : 0));
        columns = table.getVisibleLeafColumns().stream().mapToDouble(TableColumn::getWidth).sum();
      }
      boolean horizontal = columns > getWidth() - (vertical ? VERTICAL_BAR_WIDTH : 0) + .5;
      if (horizontal && rows > getHeight() - HORIZONTAL_BAR_THICKNESS) vertical = true;
      horizontal = columns > getWidth() - (vertical ? VERTICAL_BAR_WIDTH : 0) + .5;
      boolean hideVertical = !vertical;
      boolean hideHorizontal = !horizontal;
      boolean changed =
          suppressVertical.get() != hideVertical || suppressHorizontal.get() != hideHorizontal;
      suppressVertical.set(hideVertical);
      suppressHorizontal.set(hideHorizontal);
      return changed;
    }

    @SuppressWarnings("unchecked")
    private void markLast(TableRow<T> row) {
      row.pseudoClassStateChanged(
          LAST_DATA_ROW,
          !row.isEmpty() && row.getIndex() >= 0 && row.getIndex() == getCellCount() - 1);
      var fill = table == null ? null : (Function<T, String>) table.getProperties().get(ROW_FILL);
      int index = row.getIndex();
      boolean dataRow =
          table != null && !row.isEmpty() && index >= 0 && index < table.getItems().size();
      String color = dataRow && fill != null ? fill.apply(table.getItems().get(index)) : null;
      boolean previous =
          color != null && index > 0 && color.equals(fill.apply(table.getItems().get(index - 1)));
      boolean next =
          color != null
              && index + 1 < table.getItems().size()
              && color.equals(fill.apply(table.getItems().get(index + 1)));
      row.pseudoClassStateChanged(PAINTED, color != null);
      row.pseudoClassStateChanged(PAINT_START, color != null && !previous);
      row.pseudoClassStateChanged(PAINT_END, color != null && !next);
    }
  }

  static <T> TableColumn<T, String> column(String title, Function<T, String> value, double width) {
    var column = new TableColumn<T, String>(title);
    column.setPrefWidth(width);
    column.setMinWidth(Math.max(width * .68, title.length() * 7.2 + 48));
    column.setReorderable(false);
    column.setCellValueFactory(e -> new ReadOnlyStringWrapper(value.apply(e.getValue())));
    column.setCellFactory(
        ignored ->
            new TableCell<>() {
              @Override
              protected void updateItem(String text, boolean empty) {
                super.updateItem(text, empty);
                setAlignment(Pos.CENTER_LEFT);
                setText(empty ? null : text);
              }
            });
    return column;
  }

  static <T> void highlight(
      TableColumn<T, String> column, ObservableValue<String> query, String style) {
    column.setCellFactory(
        ignored ->
            new TableCell<>() {
              private final ChangeListener<String> changed = (o, a, b) -> updateGraphic();

              {
                query.addListener(new WeakChangeListener<>(changed));
                setAlignment(Pos.CENTER_LEFT);
                setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
              }

              @Override
              protected void updateItem(String text, boolean empty) {
                super.updateItem(text, empty);
                updateGraphic();
              }

              private void updateGraphic() {
                setText(null);
                setGraphic(
                    isEmpty() || getItem() == null
                        ? null
                        : UniversalSearch.highlight(getItem(), query.getValue(), style));
              }
            });
  }

  static <T> void updateRows(TableView<T> table, java.util.List<T> rows) {
    var items = table.getItems();
    if (!items.equals(rows)) {
      int prefix = 0, suffix = 0;
      while (prefix < Math.min(items.size(), rows.size())
          && java.util.Objects.equals(items.get(prefix), rows.get(prefix))) prefix++;
      while (suffix < Math.min(items.size(), rows.size()) - prefix
          && java.util.Objects.equals(
              items.get(items.size() - 1 - suffix), rows.get(rows.size() - 1 - suffix))) suffix++;
      if (prefix == 0 && suffix == 0) items.setAll(rows);
      else {
        items.remove(prefix, items.size() - suffix);
        items.addAll(prefix, rows.subList(prefix, rows.size() - suffix));
      }
    }
    fit(table);
  }

  private static void prepareColumn(TableView<?> table, TableColumn<?, ?> column) {
    column.setReorderable(false);
    if (column.getGraphic() instanceof SortIndicator) return;

    var indicator = new SortIndicator(table, column);
    column.setGraphic(column.isSortable() ? indicator : null);
    column.sortableProperty().addListener((o, a, b) -> column.setGraphic(b ? indicator : null));
    column.sortTypeProperty().addListener((o, a, b) -> indicator.update());

    // The persistent pair beside the title replaces the skin's separate active sort arrow.
    var hiddenSortNode = new Region();
    hiddenSortNode.setMinSize(0, 0);
    hiddenSortNode.setPrefSize(0, 0);
    hiddenSortNode.setMaxSize(0, 0);
    hiddenSortNode.setMouseTransparent(true);
    column.setSortNode(hiddenSortNode);
    indicator.update();
  }

  private static final class SortIndicator extends Group {
    private final TableView<?> table;
    private final TableColumn<?, ?> column;
    private final SVGPath up = chevron("M0 3 L2.5 0.5 L5 3");
    private final SVGPath down = chevron("M0 6 L2.5 8.5 L5 6");

    SortIndicator(TableView<?> table, TableColumn<?, ?> column) {
      this.table = table;
      this.column = column;
      getStyleClass().add("column-sort-indicator");
      getChildren().addAll(up, down);
      setMouseTransparent(true);
    }

    void update() {
      boolean sorted = table.getSortOrder().contains(column);
      up.pseudoClassStateChanged(
          ACTIVE, sorted && column.getSortType() == TableColumn.SortType.ASCENDING);
      down.pseudoClassStateChanged(
          ACTIVE, sorted && column.getSortType() == TableColumn.SortType.DESCENDING);
    }

    private static SVGPath chevron(String path) {
      var shape = new SVGPath();
      shape.setContent(path);
      shape.getStyleClass().add("column-sort-chevron");
      return shape;
    }
  }
}
