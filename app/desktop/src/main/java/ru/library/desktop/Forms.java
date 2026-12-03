package ru.library.desktop;

import java.time.LocalDate;
import java.util.*;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.GridPane;
import javafx.stage.Window;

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
    Dialog<Map<String, String>> dialog = new Dialog<>();
    dialog.initOwner(owner);
    dialog.setTitle(title);
    style(dialog.getDialogPane(), owner);
    var ok = new ButtonType(action, ButtonBar.ButtonData.OK_DONE);
    dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
    ((Button) dialog.getDialogPane().lookupButton(ButtonType.CANCEL)).setText("Отмена");
    var submit = (Button) dialog.getDialogPane().lookupButton(ok);
    submit.setId("confirm");
    var grid = new GridPane();
    grid.setPadding(new Insets(14));
    grid.setHgap(12);
    grid.setVgap(12);
    Map<String, TextField> fields = new LinkedHashMap<>();
    labels.forEach(
        (key, label) -> {
          var field = new TextField(initial.getOrDefault(key, ""));
          field.setPrefColumnCount(28);
          field.setId(key);
          grid.addRow(fields.size(), new Label(label), field);
          fields.put(key, field);
        });
    var date = new DatePicker(LocalDate.now().plusDays(14));
    date.setId("dueOn");
    date.setEditable(false);
    if (withDate) grid.addRow(fields.size(), new Label("Вернуть до"), date);
    var hint = new Label();
    hint.setWrapText(true);
    grid.add(hint, 0, fields.size() + 1, 2, 1);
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
          submit.setDisable(!message.isEmpty());
        };
    fields.values().forEach(field -> field.textProperty().addListener((o, a, b) -> validate.run()));
    date.valueProperty().addListener((o, a, b) -> validate.run());
    validate.run();
    dialog.getDialogPane().setContent(grid);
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

  static void style(DialogPane pane, Window owner) {
    pane.getStylesheets().addAll(owner.getScene().getStylesheets());
  }
}
