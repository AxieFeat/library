package ru.library.desktop;

import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.image.PixelFormat;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.PickResult;
import javafx.stage.*;
import javax.imageio.ImageIO;

public class DesktopScenario {
  public static void main(String[] args) throws Exception {
    var demo = ServiceScenario.seed();
    var launched = new Thread(() -> Application.launch(Desk.class), "javafx");
    launched.start();
    try {
      await(
          () -> stage() != null && ready() && node("stockChart") != null && node("status") == null);
      fire("toggleNavigation");
      await(() -> button("navHOME").getContentDisplay() == ContentDisplay.GRAPHIC_ONLY);
      fire("toggleNavigation");
      await(() -> button("navHOME").getContentDisplay() == ContentDisplay.LEFT);
      capture("desktop.png");
      search("Достоевский ночи");
      await(
          () ->
              ready()
                  && listSize("books") == 3
                  && textExists("Нет в наличии")
                  && textExists("Возврат по плану " + LibraryData.date(demo.nearestDue())));
      capture("search.png");
      fx(
          () -> {
            ((ComboBox<?>) node("availabilityFilter")).getSelectionModel().select(2);
            return null;
          });
      await(
          () ->
              listSize("books") == 1
                  && textExists("Возврат по плану " + LibraryData.date(demo.nearestDue())));
      fx(
          () -> {
            ((ComboBox<?>) node("availabilityFilter")).getSelectionModel().selectFirst();
            return null;
          });
      await(() -> listSize("books") == 3);
      fx(
          () -> {
            var matches = node("books");
            var cell = matches.lookup(".match-unavailable");
            Event.fireEvent(
                cell,
                new MouseEvent(
                    MouseEvent.MOUSE_CLICKED,
                    1,
                    1,
                    1,
                    1,
                    MouseButton.PRIMARY,
                    1,
                    false,
                    false,
                    false,
                    false,
                    false,
                    false,
                    false,
                    false,
                    false,
                    true,
                    new PickResult(cell, 1, 1)));
            return null;
          });
      await(() -> ready() && listSize("copies") == 2 && enabled("receive"));
      fire("closeBook");
      await(
          () ->
              ready()
                  && listSize("books") == 3
                  && node("recentBook" + demo.unavailableBook()) != null);
      fire("recentBook" + demo.unavailableBook());
      await(() -> ready() && listSize("copies") == 2);
      fire("closeBook");
      await(() -> ready() && enabled("clearQuery"));
      fire("clearQuery");
      await(() -> ready() && node("query") instanceof TextField field && field.getText().isEmpty());
      search("Достоевский 2018");
      await(() -> ready() && listSize("books") == 1 && textExists("В наличии  3 из 3"));
      fx(
          () -> {
            var matches = (ListView<?>) node("books");
            matches.getSelectionModel().selectFirst();
            Event.fireEvent(
                matches,
                new KeyEvent(
                    KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, false, false, false));
            return null;
          });
      await(() -> ready() && listSize("copies") == 3 && enabled("issue"));
      capture("book.png");
      fx(
          () -> {
            ((ListView<?>) node("copies")).getSelectionModel().select(1);
            return null;
          });
      openDialog("issue");
      fillForm(java.util.Map.of("ticket", "ДЕМО-307"));
      await(() -> ready() && enabled("receive") && textExists("Доступно  2 из 3"));
      capture("issued.png");
      openDialog("receive");
      confirmDialog();
      await(() -> ready() && enabled("issue") && textExists("Доступно  3 из 3"));
      capture("returned.png");
      fire("bookHistory");
      await(
          () ->
              ready()
                  && node("loanHistory") instanceof TableView<?> table
                  && table.getItems().size() == 2);
      capture("history.png");
      fire("navSTATS");
      await(() -> ready() && node("trendChart") != null && textExists("Чаще всего выдавали"));
      capture("statistics.png");
      fx(
          () -> {
            stage().setWidth(710);
            stage().setHeight(810);
            return null;
          });
      await(
          () ->
              ready()
                  && node("chartGrid") instanceof ResponsiveColumns grid
                  && !grid.isWide()
                  && node("popularBooks").getBoundsInParent().getMinY()
                      >= grid.getBoundsInParent().getMaxY());
      capture("narrow.png");
      openDialog("navAddBook");
      fillForm(
          java.util.Map.of(
              "title",
              "Учебная карточка",
              "author",
              "Автор для приёмки",
              "publicationYear",
              "2024",
              "genre",
              "Тест"));
      await(() -> ready() && textExists("Учебная карточка") && enabled("archiveBook"));
      openDialog("navDeleteBook");
      confirmDialog();
      await(() -> ready() && textExists("В архиве"));
      System.out.println(
          "PASS: навигация, поиск и очистка, фильтр наличия, ближайший возврат, недавние книги, "
              + "выдача, возврат, история, статистика, узкая компоновка, добавление и архивация");
    } finally {
      Platform.exit();
      launched.join(6000);
    }
  }

  private static void search(String text) throws Exception {
    fx(
        () -> {
          ((TextField) stage().getScene().lookup("#query")).setText(text);
          button("search").fire();
          return null;
        });
  }

  private static void fire(String id) throws Exception {
    fx(
        () -> {
          button(id).fire();
          return null;
        });
  }

  private static void openDialog(String id) throws Exception {
    fx(
        () -> {
          button(id).fire();
          return null;
        },
        false);
    await(() -> dialog() != null && dialog().getScene().getRoot() instanceof DialogPane);
  }

  private static void fillForm(java.util.Map<String, String> values) throws Exception {
    fx(
        () -> {
          var scene = dialog().getScene();
          values.forEach((key, value) -> ((TextField) scene.lookup("#" + key)).setText(value));
          ((Button) scene.lookup("#confirm")).fire();
          return null;
        });
  }

  private static void confirmDialog() throws Exception {
    fx(
        () -> {
          var pane = (DialogPane) dialog().getScene().getRoot();
          ((Button) pane.lookupButton(ButtonType.OK)).fire();
          return null;
        });
  }

  private static void capture(String name) throws Exception {
    var folder = System.getenv("LIBRARY_CAPTURE_DIR");
    if (folder != null)
      fx(
          () -> {
            snapshot(Path.of(folder, name));
            return null;
          });
  }

  private static void snapshot(Path file) throws Exception {
    Files.createDirectories(file.getParent());
    var scene = stage().getScene();
    scene.getRoot().applyCss();
    scene.getRoot().layout();
    var image = scene.snapshot(null);
    int width = (int) image.getWidth(), height = (int) image.getHeight();
    var pixels = new int[width * height];
    image
        .getPixelReader()
        .getPixels(0, 0, width, height, PixelFormat.getIntArgbInstance(), pixels, 0, width);
    var out = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    out.setRGB(0, 0, width, height, pixels, 0, width);
    ImageIO.write(out, "PNG", file.toFile());
  }

  private static int listSize(String id) {
    return node(id) instanceof ListView<?> list ? list.getItems().size() : -1;
  }

  private static boolean ready() {
    var status = node("busy");
    return status != null && !status.isVisible();
  }

  private static boolean textExists(String text) {
    return stage().getScene().getRoot().lookupAll(".label").stream()
        .anyMatch(node -> node instanceof Label label && text.equals(label.getText()));
  }

  private static boolean enabled(String id) {
    return button(id) != null && !button(id).isDisabled();
  }

  private static Node node(String id) {
    return stage().getScene().lookup("#" + id);
  }

  private static Button button(String id) {
    return (Button) stage().getScene().lookup("#" + id);
  }

  private static Stage stage() {
    return Window.getWindows().stream()
        .filter(
            w ->
                w instanceof Stage s
                    && s.getTitle() != null
                    && s.getTitle().startsWith("Библиотека"))
        .map(Stage.class::cast)
        .findFirst()
        .orElse(null);
  }

  private static Window dialog() {
    return Window.getWindows().stream()
        .filter(w -> w instanceof Stage s && s.getOwner() == stage() && w.isShowing())
        .findFirst()
        .orElse(null);
  }

  private static void await(BooleanSupplier predicate) throws Exception {
    long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(18);
    while (System.nanoTime() < end) {
      try {
        if (fx(predicate::getAsBoolean)) return;
      } catch (IllegalStateException ex) {
        /* JavaFX запускается. */
      }
      Thread.sleep(100);
    }
    capture("failed.png");
    String state =
        fx(
            () -> {
              var status = node("status");
              var notice = node("notice");
              return (status instanceof Label label ? label.getText() : "")
                  + " "
                  + (notice instanceof Label label ? label.getText() : "");
            });
    throw new AssertionError("Не достигнуто ожидаемое состояние JavaFX. " + state);
  }

  private static <T> T fx(Callable<T> action) throws Exception {
    return fx(action, true);
  }

  private static <T> T fx(Callable<T> action, boolean wait) throws Exception {
    var task = new FutureTask<T>(action);
    Platform.runLater(task);
    return wait ? task.get(10, TimeUnit.SECONDS) : null;
  }
}
