package ru.library.desktop;

import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

final class SearchField {
  private SearchField() {}

  static HBox create(TextField query, String id, String clearId, Runnable submit) {
    return create(query, id, clearId, submit, () -> {});
  }

  static HBox create(
      TextField query, String id, String clearId, Runnable submit, Runnable cleared) {
    if (query.getTextFormatter() == null)
      query.setTextFormatter(
          new TextFormatter<>(c -> c.getControlNewText().length() <= 240 ? c : null));
    var search =
        WorkspaceShell.toolbarButton(
            "Найти",
            id,
            Icons.SEARCH,
            () -> {
              query.requestFocus();
              submit.run();
            });
    search.setFocusTraversable(false);
    var clear =
        Desk.button(
            "",
            clearId,
            () -> {
              query.clear();
              query.requestFocus();
              cleared.run();
            });
    clear.setGraphic(Desk.icon("M5 5 L15 15 M15 5 L5 15"));
    clear.getStyleClass().add("clear-search");
    clear.setFocusTraversable(false);
    clear.setAccessibleText("Очистить поиск");
    clear.visibleProperty().bind(query.textProperty().isNotEmpty());
    clear.managedProperty().bind(clear.visibleProperty());
    var hint = new HBox(3, Desk.label("Ctrl", "keyboard-key"), Desk.label("K", "keyboard-key"));
    hint.setAlignment(Pos.CENTER);
    var field = new HBox(5, search, query, clear, hint);
    field.setAlignment(Pos.CENTER_LEFT);
    field.getStyleClass().add("search-field");
    var focus = PseudoClass.getPseudoClass("focus-within");
    query.focusedProperty().addListener((o, a, b) -> field.pseudoClassStateChanged(focus, b));
    HBox.setHgrow(query, Priority.ALWAYS);
    HBox.setHgrow(field, Priority.ALWAYS);
    return field;
  }

  /** Shared responsive layout: the search field occupies the same track on every table page. */
  static GridPane toolbar(HBox field, Node... actions) {
    var bar = new GridPane();
    bar.setHgap(10);
    bar.setVgap(8);
    var searchTrack = new ColumnConstraints();
    searchTrack.setHgrow(Priority.ALWAYS);
    var actionTrack = new ColumnConstraints();
    actionTrack.setHgrow(Priority.NEVER);
    actionTrack.setFillWidth(false);
    var buttons = new HBox(10, actions);
    buttons.setAlignment(Pos.CENTER_RIGHT);
    bar.add(field, 0, 0);
    bar.add(buttons, 1, 0);
    bar.getColumnConstraints().addAll(searchTrack, actionTrack);
    Runnable adjust =
        () -> {
          boolean compact = bar.getWidth() < buttons.prefWidth(-1) + 230;
          if (compact == (GridPane.getRowIndex(buttons) == 1)) return;
          GridPane.setColumnIndex(buttons, compact ? 0 : 1);
          GridPane.setRowIndex(buttons, compact ? 1 : 0);
          bar.getColumnConstraints()
              .setAll(
                  compact
                      ? java.util.List.of(searchTrack)
                      : java.util.List.of(searchTrack, actionTrack));
        };
    bar.widthProperty().addListener((o, a, b) -> adjust.run());
    buttons.widthProperty().addListener((o, a, b) -> adjust.run());
    bar.setMinWidth(0);
    return bar;
  }
}
