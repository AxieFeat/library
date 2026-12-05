package ru.library.desktop;

import static ru.library.desktop.LibraryData.*;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicLong;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Window;
import javafx.util.Duration;
import javafx.util.StringConverter;

final class ReaderForms {
  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT);

  private ReaderForms() {}

  static Optional<ReaderRegistration> register(Window owner) {
    return register(owner, "");
  }

  static Optional<ReaderUpdate> edit(Window owner, Reader reader) {
    var dialog = new Forms.DashboardDialog<ReaderUpdate>(owner, "Изменить данные читателя");
    var pane = dialog.getDialogPane();
    var ok = new ButtonType("Сохранить", ButtonBar.ButtonData.OK_DONE);
    pane.getButtonTypes().addAll(ok, ButtonType.CANCEL);
    ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("Отмена");
    var editor = new Editor(reader.fullName());
    editor.birth.setText(date(reader.birthDate()));
    editor.series.setText(reader.passportSeries());
    editor.number.setText(reader.passportNumber());
    editor.phone.setText(formatPhone(reader.phone()));
    var submit = (Button) pane.lookupButton(ok);
    submit.setId("confirmReader");
    editor.onChange(() -> submit.setDisable(editor.value().isEmpty()));
    submit.setDisable(editor.value().isEmpty());
    dialog.setContent(editor);
    dialog.setResultConverter(
        button ->
            button == ok
                ? editor
                    .value()
                    .map(
                        v ->
                            new ReaderUpdate(
                                v.fullName(),
                                v.birthDate(),
                                v.passportSeries(),
                                v.passportNumber(),
                                v.phone()))
                    .orElse(null)
                : null);
    return dialog.showAndWait();
  }

  private static Optional<ReaderRegistration> register(Window owner, String initial) {
    var dialog = new Forms.DashboardDialog<ReaderRegistration>(owner, "Регистрация читателя");
    var pane = dialog.getDialogPane();
    var ok = new ButtonType("Зарегистрировать", ButtonBar.ButtonData.OK_DONE);
    pane.getButtonTypes().addAll(ok, ButtonType.CANCEL);
    ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("Отмена");
    var editor = new Editor(initial);
    var submit = (Button) pane.lookupButton(ok);
    submit.setId("confirmReader");
    editor.onChange(() -> submit.setDisable(editor.value().isEmpty()));
    submit.setDisable(editor.value().isEmpty());
    dialog.setContent(editor);
    dialog.setResultConverter(button -> button == ok ? editor.value().orElse(null) : null);
    return dialog.showAndWait();
  }

  static Optional<Map<String, String>> issue(
      Window owner, Copy copy, LibraryBackend backend, ExecutorService io) {
    var dialog = new Forms.DashboardDialog<Map<String, String>>(owner, "Выдать экземпляр");
    var pane = dialog.getDialogPane();
    var ok = new ButtonType("Выдать", ButtonBar.ButtonData.OK_DONE);
    pane.getButtonTypes().addAll(ok, ButtonType.CANCEL);
    var submit = (Button) pane.lookupButton(ok);
    submit.setId("confirm");
    ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("Отмена");
    var inventory = new TextField(copy.inventory());
    inventory.setEditable(false);
    inventory.setId("inventory");
    var readers = new ComboBox<ReaderSummary>();
    readers.setId("readerResults");
    readers.setEditable(true);
    readers.setMaxWidth(Double.MAX_VALUE);
    readers.setVisibleRowCount(7);
    readers.setPromptText("ФИО или номер читательского билета");
    var query = readers.getEditor();
    query.setId("readerQuery");
    query.setPromptText("ФИО или номер читательского билета");
    readers.setConverter(
        new StringConverter<>() {
          @Override
          public String toString(ReaderSummary value) {
            return value == null ? "" : value.toString();
          }

          @Override
          public ReaderSummary fromString(String value) {
            return readers.getItems().stream()
                .filter(r -> r.toString().equals(value) || r.fullName().equals(value))
                .findFirst()
                .orElse(null);
          }
        });
    readers.setCellFactory(
        view ->
            new ListCell<>() {
              @Override
              protected void updateItem(ReaderSummary item, boolean empty) {
                super.updateItem(item, empty);
                setText(
                    empty || item == null
                        ? null
                        : item.fullName()
                            + "  ·  № "
                            + item.id()
                            + "  ·  "
                            + date(item.birthDate()));
              }
            });
    var choose = new SimpleObjectProperty<ReaderSummary>();
    var due = new DatePicker(LocalDate.now().plusDays(14));
    due.setId("dueOn");
    due.setEditable(false);
    due.setMaxWidth(Double.MAX_VALUE);
    due.setConverter(
        new StringConverter<>() {
          @Override
          public String toString(LocalDate day) {
            return day == null ? "" : DATE.format(day);
          }

          @Override
          public LocalDate fromString(String value) {
            return LocalDate.parse(value, DATE);
          }
        });
    due.setDayCellFactory(
        picker ->
            new DateCell() {
              @Override
              public void updateItem(LocalDate day, boolean empty) {
                super.updateItem(day, empty);
                setDisable(empty || day.isBefore(LocalDate.now()));
              }
            });
    var error = Desk.label("", "form-error");
    error.setWrapText(true);
    error.managedProperty().bind(error.visibleProperty());
    error.setVisible(false);
    var create =
        Desk.button("＋  Зарегистрировать нового читателя", "quickRegisterReader", () -> {});
    create.getStyleClass().add("text-button");
    var revision = new AtomicLong();
    var pending = new PauseTransition(Duration.millis(230));
    boolean[] updating = {false};
    Runnable validation =
        () ->
            submit.setDisable(
                choose.get() == null
                    || due.getValue() == null
                    || due.getValue().isBefore(LocalDate.now())
                    || create.isDisabled());
    Runnable load =
        () -> {
          long token = revision.incrementAndGet();
          var value = query.getText().strip();
          io.submit(
              () -> {
                try {
                  var result = backend.readers(value);
                  Platform.runLater(
                      () -> {
                        if (token != revision.get() || !dialog.isShowing()) return;
                        updating[0] = true;
                        readers.setItems(FXCollections.observableArrayList(result));
                        query.setText(value);
                        query.positionCaret(value.length());
                        if ((readers.isShowing() || readers.isFocused() || query.isFocused())
                            && !result.isEmpty()) readers.show();
                        else readers.hide();
                        updating[0] = false;
                      });
                } catch (Exception ex) {
                  Platform.runLater(
                      () -> {
                        if (token == revision.get() && dialog.isShowing()) {
                          error.setText("Ошибка поиска читателя");
                          error.setVisible(true);
                        }
                      });
                }
              });
        };
    pending.setOnFinished(e -> load.run());
    query
        .textProperty()
        .addListener(
            (o, a, b) -> {
              if (updating[0]) return;
              if (choose.get() != null && b.equals(choose.get().toString())) return;
              revision.incrementAndGet();
              choose.set(null);
              pending.playFromStart();
            });
    readers
        .valueProperty()
        .addListener(
            (o, a, b) -> {
              if (!updating[0] && b != null) {
                choose.set(b);
                pending.stop();
                revision.incrementAndGet();
              }
            });
    readers.setOnShowing(
        e -> {
          if (!updating[0] && choose.get() == null) load.run();
        });
    choose.addListener((o, a, b) -> validation.run());
    due.valueProperty().addListener((o, a, b) -> validation.run());
    create.setOnAction(
        e -> {
          readers.hide();
          pending.stop();
          var registration = register(pane.getScene().getWindow(), query.getText().strip());
          registration.ifPresent(
              value -> {
                create.setDisable(true);
                validation.run();
                io.submit(
                    () -> {
                      try {
                        var registered = backend.registerReader(value);
                        Platform.runLater(
                            () -> {
                              if (!dialog.isShowing()) return;
                              updating[0] = true;
                              var summary = registered.summary();
                              readers.setItems(FXCollections.observableArrayList(summary));
                              readers.setValue(summary);
                              query.setText(summary.toString());
                              choose.set(summary);
                              updating[0] = false;
                              create.setDisable(false);
                              error.setVisible(false);
                              validation.run();
                            });
                      } catch (Exception ex) {
                        Platform.runLater(
                            () -> {
                              if (!dialog.isShowing()) return;
                              create.setDisable(false);
                              error.setText(
                                  ex.getMessage() == null
                                      ? "Не удалось зарегистрировать читателя."
                                      : ex.getMessage());
                              error.setVisible(true);
                              validation.run();
                            });
                      }
                    });
              });
        });
    var form =
        new VBox(
            12,
            field("Инвентарный номер", inventory),
            field("Читательский билет", readers),
            create,
            field("Вернуть до", due),
            error);
    form.getStyleClass().add("dialog-fields");
    dialog.setContent(form);
    validation.run();
    dialog.setResultConverter(
        button ->
            button == ok && choose.get() != null && due.getValue() != null
                ? Map.of(
                    "readerId",
                    Long.toString(choose.get().id()),
                    "dueOn",
                    due.getValue().toString())
                : null);
    var result = dialog.showAndWait();
    pending.stop();
    revision.incrementAndGet();
    return result;
  }

  private static VBox field(String title, javafx.scene.Node node) {
    var label = Desk.label(title, "form-label");
    label.setLabelFor(node);
    return new VBox(7, label, node);
  }

  private static VBox field(String title, TextField input, String hint) {
    var label = Desk.label(title, "form-label");
    label.setLabelFor(input);
    var header = new HBox(6, label, Desk.spacer(), Desk.label(hint, "field-hint"));
    header.setAlignment(Pos.CENTER_LEFT);
    return new VBox(7, header, input);
  }

  private static final class Editor extends VBox {
    private final TextField name = input("Фамилия Имя Отчество", "fullName");
    private final TextField birth = input("ДД.ММ.ГГГГ", "birthDate");
    private final TextField series = input("0000", "passportSeries");
    private final TextField number = input("000000", "passportNumber");
    private final TextField phone = input("+7 (___) ___-__-__", "phone");

    Editor(String initialName) {
      super(12);
      name.setText(initialName);
      series.setTextFormatter(
          new TextFormatter<>(c -> c.getControlNewText().matches("[0-9]{0,4}") ? c : null));
      number.setTextFormatter(
          new TextFormatter<>(c -> c.getControlNewText().matches("[0-9]{0,6}") ? c : null));
      birth.setTextFormatter(
          new TextFormatter<>(c -> c.getControlNewText().matches("[0-9.]{0,10}") ? c : null));
      phone.setTextFormatter(new TextFormatter<>(ReaderForms::phoneChange));
      var passport =
          new HBox(
              10,
              field("Серия паспорта", series, "4 цифры"),
              field("Номер паспорта", number, "6 цифр"));
      passport.setAlignment(Pos.CENTER_LEFT);
      for (var child : passport.getChildren()) HBox.setHgrow(child, Priority.ALWAYS);
      getChildren()
          .addAll(
              field("ФИО", name),
              field("Дата рождения", birth),
              passport,
              field("Контактный телефон", phone));
      validateField(birth, this::validBirth);
      validateField(series, () -> series.getText().matches("[0-9]{4}"));
      validateField(number, () -> number.getText().matches("[0-9]{6}"));
    }

    private static void validateField(TextField field, java.util.function.BooleanSupplier valid) {
      var invalid = javafx.css.PseudoClass.getPseudoClass("invalid");
      field
          .textProperty()
          .addListener(
              (o, a, b) ->
                  field.pseudoClassStateChanged(invalid, !b.isBlank() && !valid.getAsBoolean()));
      field
          .focusedProperty()
          .addListener(
              (o, a, b) -> {
                if (!b) field.pseudoClassStateChanged(invalid, !valid.getAsBoolean());
              });
    }

    private boolean validBirth() {
      try {
        return LocalDate.parse(birth.getText(), DATE).isBefore(LocalDate.now());
      } catch (RuntimeException error) {
        return false;
      }
    }

    void onChange(Runnable change) {
      for (var field : new TextField[] {name, birth, series, number, phone})
        field.textProperty().addListener((o, a, b) -> change.run());
    }

    Optional<ReaderRegistration> value() {
      if (!validBirth()
          || name.getText().isBlank()
          || name.getText().length() > 180
          || !series.getText().matches("[0-9]{4}")
          || !number.getText().matches("[0-9]{6}")
          || digits(phone.getText()).length() != 10) return Optional.empty();
      return Optional.of(
          new ReaderRegistration(
              name.getText().strip(),
              LocalDate.parse(birth.getText(), DATE).toString(),
              series.getText(),
              number.getText(),
              "+7" + digits(phone.getText())));
    }
  }

  private static String digits(String value) {
    var digits = value.replaceAll("[^0-9]", "");
    if (value.startsWith("+7") && !digits.isEmpty()) return digits.substring(1);
    if (digits.length() == 11 && (digits.startsWith("7") || digits.startsWith("8")))
      return digits.substring(1);
    return digits;
  }

  private static TextFormatter.Change phoneChange(TextFormatter.Change change) {
    if (!change.isContentChange()) return change;
    if (!change.getText().matches("[+0-9() .-]*")) return null;
    var value = digits(change.getControlNewText());
    if (value.length() > 10) return null;
    var old = digits(change.getControlText());
    if (change.isDeleted() && value.equals(old) && !value.isEmpty())
      value = value.substring(0, value.length() - 1);
    var formatted = formatDigits(value);
    change.setRange(0, change.getControlText().length());
    change.setText(formatted);
    change.setAnchor(formatted.length());
    change.setCaretPosition(formatted.length());
    return change;
  }

  static String formatPhone(String value) {
    var raw = digits(value);
    return raw.length() == 10 ? formatDigits(raw) : value;
  }

  private static String formatDigits(String value) {
    var formatted = new StringBuilder();
    if (!value.isEmpty()) {
      formatted.append("+7 (").append(value, 0, Math.min(3, value.length()));
      if (value.length() > 3) formatted.append(") ").append(value, 3, Math.min(6, value.length()));
      if (value.length() > 6) formatted.append('-').append(value, 6, Math.min(8, value.length()));
      if (value.length() > 8) formatted.append('-').append(value.substring(8));
    }
    return formatted.toString();
  }

  private static TextField input(String prompt, String id) {
    var field = new TextField();
    field.setPromptText(prompt);
    field.setId(id);
    field.setMaxWidth(Double.MAX_VALUE);
    return field;
  }
}
