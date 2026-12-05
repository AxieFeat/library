package ru.library.desktop;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;
import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.ScaleTransition;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.stage.Window;
import javafx.util.Callback;
import javafx.util.Duration;
import javafx.util.StringConverter;

/** Reusable dashboard modal with a heading, field labels and explicit actions. */
final class Forms {
  private Forms() {}

  static Optional<Map<String, String>> fields(
      Window owner,
      String title,
      String action,
      Map<String, String> labels,
      Map<String, String> initial,
      Map<String, Integer> limits,
      boolean withDate) {
    var dialog = new DashboardDialog<Map<String, String>>(owner, title);
    var ok = new ButtonType(action, ButtonBar.ButtonData.OK_DONE);
    var pane = dialog.getDialogPane();
    pane.getButtonTypes().addAll(ok, ButtonType.CANCEL);
    var submit = (Button) pane.lookupButton(ok);
    submit.setId("confirm");
    ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("Отмена");

    var form = new VBox(16);
    form.getStyleClass().add("dialog-fields");
    Map<String, TextField> fields = new LinkedHashMap<>();
    for (var entry : labels.entrySet()) {
      var field = new TextField(initial.getOrDefault(entry.getKey(), ""));
      field.setId(entry.getKey());
      field.setMaxWidth(Double.MAX_VALUE);
      field.setAccessibleText(entry.getValue());
      var label = Desk.label(entry.getValue(), "form-label");
      label.setLabelFor(field);
      form.getChildren().add(new VBox(7, label, field));
      fields.put(entry.getKey(), field);
    }

    var date = new DatePicker(LocalDate.now().plusDays(14));
    date.setId("dueOn");
    date.setEditable(false);
    date.setConverter(
        new StringConverter<>() {
          private final DateTimeFormatter format = DateTimeFormatter.ofPattern("dd.MM.yyyy");

          @Override
          public String toString(LocalDate value) {
            return value == null ? "" : format.format(value);
          }

          @Override
          public LocalDate fromString(String value) {
            return LocalDate.parse(value, format);
          }
        });
    date.setMaxWidth(Double.MAX_VALUE);
    if (withDate) {
      var label = Desk.label("Вернуть до", "form-label");
      label.setLabelFor(date);
      form.getChildren().add(new VBox(7, label, date));
    }
    var hint = Desk.label("", "form-error");
    hint.setWrapText(true);
    hint.managedProperty().bind(hint.visibleProperty());
    form.getChildren().add(hint);

    Runnable validate =
        () -> {
          String message = "";
          for (var entry : fields.entrySet()) {
            int max = limits.get(entry.getKey());
            int length = entry.getValue().getText().strip().length();
            if (entry.getKey().equals("publicationYear")) {
              String year = entry.getValue().getText().strip();
              if (!year.isEmpty() && (!year.matches("[0-9]{1,4}") || Integer.parseInt(year) == 0)) {
                message = "Укажите год от 1 до 9999 или оставьте поле пустым.";
                break;
              }
            } else if (length == 0 || length > max) {
              message = labels.get(entry.getKey()) + " — от 1 до " + max + " знаков.";
              break;
            }
          }
          if (withDate && (date.getValue() == null || date.getValue().isBefore(LocalDate.now())))
            message = "Выберите сегодняшнюю или более позднюю дату.";
          hint.setText(message);
          hint.setVisible(!message.isEmpty());
          submit.setDisable(!message.isEmpty());
        };
    fields.values().forEach(field -> field.textProperty().addListener((o, a, b) -> validate.run()));
    date.valueProperty().addListener((o, a, b) -> validate.run());
    validate.run();
    if (initial.isEmpty()) hint.setVisible(false);
    dialog.setContent(form);
    dialog.setResultConverter(
        button -> {
          if (button != ok) return null;
          Map<String, String> values = new LinkedHashMap<>();
          fields.forEach((key, field) -> values.put(key, field.getText().strip()));
          if (withDate) values.put("dueOn", date.getValue().toString());
          return values;
        });
    return dialog.showAndWait();
  }

  static boolean confirm(Window owner, String title, String message) {
    var dialog = new DashboardDialog<ButtonType>(owner, title);
    var pane = dialog.getDialogPane();
    pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
    ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("Отмена");
    ((Button) pane.lookupButton(ButtonType.OK)).setText("Подтвердить");
    if (title.startsWith("Удалить")) {
      var confirm = (Button) pane.lookupButton(ButtonType.OK);
      confirm.setText("Удалить");
      confirm.getStyleClass().add("danger");
    }
    var description = Desk.label(message, "page-description");
    description.getStyleClass().add("dialog-fields");
    description.setWrapText(true);
    dialog.setContent(description);
    dialog.setResultConverter(button -> button);
    return dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
  }

  /** An owned transparent window covering the application, with a centered modal card. */
  static final class DashboardDialog<R> {
    private static final Duration TRANSITION_TIME = Duration.millis(145);
    private final Stage stage = new Stage(StageStyle.TRANSPARENT);
    private final DashboardDialogPane pane = new DashboardDialogPane(this::finish);
    private final Region backdrop = new Region();
    private final StackPane overlay = new StackPane(backdrop, pane);
    private Callback<ButtonType, R> converter;
    private R result;
    private ParallelTransition animation;
    private boolean closing;

    DashboardDialog(Window owner, String title) {
      var ownerScene = owner.getScene();
      // The window bounds include the native title bar and invisible resize borders.
      // Only cover the actual client area, in the same logical coordinates as JavaFX.
      double clientWidth = ownerScene.getWidth();
      double clientHeight = ownerScene.getHeight();
      stage.initOwner(owner);
      stage.initModality(Modality.WINDOW_MODAL);
      stage.setTitle(title);
      stage.setResizable(false);
      overlay.setId("dialogOverlay");
      overlay.getStyleClass().add("dialog-overlay");
      backdrop.setId("dialogBackdrop");
      backdrop.getStyleClass().add("modal-veil");
      backdrop.setOnMousePressed(
          e -> {
            e.consume();
            close();
          });
      pane.setId("dialogCard");
      pane.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
      double width = Math.min(680, Math.max(0, clientWidth - 72));
      if (ownerScene.lookup("#dialogCard") instanceof DialogPane parent) {
        width = Math.min(clientWidth - 24, Math.max(width, parent.getWidth() + 32));
        pane.setMinHeight(parent.getHeight() + 24);
        pane.setPrefHeight(Region.USE_COMPUTED_SIZE);
      }
      pane.setPrefWidth(width);
      pane.setTitle(title);
      var scene = new Scene(overlay, clientWidth, clientHeight, Color.TRANSPARENT);
      scene.getStylesheets().setAll(ownerScene.getStylesheets());
      scene.addEventHandler(
          KeyEvent.KEY_PRESSED,
          e -> {
            if (e.getCode() == KeyCode.ESCAPE && !e.isConsumed()) {
              e.consume();
              close();
            }
          });
      stage.setScene(scene);
      var clientOrigin = ownerScene.getRoot().localToScreen(0, 0);
      stage.setX(clientOrigin.getX());
      stage.setY(clientOrigin.getY());
      stage.setWidth(clientWidth);
      stage.setHeight(clientHeight);
      stage.setOnCloseRequest(
          e -> {
            e.consume();
            close();
          });
      stage.setOnShown(
          e -> {
            pane.setFocusTraversable(true);
            Platform.runLater(pane::requestFocus);
            animate(true);
          });
      overlay.setOpacity(0);
      pane.setScaleX(.98);
      pane.setScaleY(.98);
    }

    DialogPane getDialogPane() {
      return pane;
    }

    void setContent(Node content) {
      pane.setFormContent(content);
    }

    boolean isShowing() {
      return stage.isShowing() && !closing;
    }

    void setResultConverter(Callback<ButtonType, R> converter) {
      this.converter = converter;
    }

    Optional<R> showAndWait() {
      stage.showAndWait();
      return Optional.ofNullable(result);
    }

    void close() {
      finish(ButtonType.CANCEL);
    }

    private void finish(ButtonType button) {
      if (closing || !stage.isShowing()) return;
      closing = true;
      result = converter == null ? null : converter.call(button);
      pane.setMouseTransparent(true);
      animate(false);
    }

    private void animate(boolean showing) {
      if (animation != null) animation.stop();
      var fade = new FadeTransition(TRANSITION_TIME, overlay);
      fade.setToValue(showing ? 1 : 0);
      var scale = new ScaleTransition(TRANSITION_TIME, pane);
      scale.setToX(showing ? 1 : .98);
      scale.setToY(showing ? 1 : .98);
      animation = new ParallelTransition(fade, scale);
      if (!showing) animation.setOnFinished(e -> stage.hide());
      animation.play();
    }
  }

  /**
   * Framed body and separated actions, retaining DialogPane's button types and keyboard behavior.
   */
  private static final class DashboardDialogPane extends DialogPane {
    private final Consumer<ButtonType> finish;
    private final VBox body = new VBox(16);
    private final Label title = Desk.label("", "dialog-title");

    DashboardDialogPane(Consumer<ButtonType> finish) {
      this.finish = finish;
      body.getStyleClass().add("dialog-body");
      title.setWrapText(true);
      body.getChildren().add(title);
      setContent(body);
    }

    void setTitle(String value) {
      title.setText(value);
    }

    void setFormContent(Node content) {
      body.getChildren().setAll(title, content);
    }

    @Override
    protected Node createButton(ButtonType type) {
      var button = (Button) super.createButton(type);
      button
          .getStyleClass()
          .add(type.getButtonData().isCancelButton() ? "dialog-cancel" : "dialog-confirm");
      button.setOnAction(e -> finish.accept(type));
      return button;
    }

    @Override
    protected Node createButtonBar() {
      var actions = new HBox(8);
      actions.setAlignment(Pos.CENTER_LEFT);
      actions.getStyleClass().add("dialog-actions");
      Runnable update =
          () -> {
            var buttons = new ArrayList<Node>();
            getButtonTypes().stream()
                .filter(type -> type.getButtonData().isCancelButton())
                .map(this::lookupButton)
                .forEach(buttons::add);
            buttons.add(Desk.spacer());
            getButtonTypes().stream()
                .filter(type -> !type.getButtonData().isCancelButton())
                .map(this::lookupButton)
                .forEach(buttons::add);
            actions.getChildren().setAll(buttons);
          };
      getButtonTypes().addListener((ListChangeListener<ButtonType>) change -> update.run());
      update.run();
      return actions;
    }
  }
}
