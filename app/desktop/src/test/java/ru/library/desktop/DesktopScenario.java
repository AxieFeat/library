package ru.library.desktop;

import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.control.*;
import javafx.scene.image.PixelFormat;
import javafx.stage.*;
import javax.imageio.ImageIO;

public class DesktopScenario {
  public static void main(String[] args) throws Exception {
    var launched = new Thread(() -> Application.launch(Desk.class), "javafx");
    launched.start();
    try {
      await(() -> stage() != null && ready());
      search("Белые ночи");
      await(() -> ready() && listSize("books") == 1 && listSize("copies") == 3);
      search("");
      await(() -> ready() && listSize("books") >= 4);
      var folder = System.getenv("LIBRARY_CAPTURE_DIR");
      if (folder != null)
        fx(
            () -> {
              snapshot(Path.of(folder, "desktop.png"));
              return null;
            });
      int available = fx(DesktopScenario::stock);
      fx(
          () -> {
            button("issue").fire();
            return null;
          },
          false);
      await(() -> dialog() != null && dialog().getScene().lookup("#ticket") != null);
      fx(
          () -> {
            var scene = dialog().getScene();
            ((TextField) scene.lookup("#ticket")).setText("ДЕМО-307");
            ((Button) scene.lookup("#confirm")).fire();
            return null;
          });
      await(() -> ready() && stock() == available - 1 && !button("receive").isDisabled());
      if (folder != null)
        fx(
            () -> {
              snapshot(Path.of(folder, "issued.png"));
              return null;
            });
      fx(
          () -> {
            button("receive").fire();
            return null;
          },
          false);
      await(() -> dialog() != null && dialog().getScene().getRoot() instanceof DialogPane);
      fx(
          () -> {
            var pane = (DialogPane) dialog().getScene().getRoot();
            ((Button) pane.lookupButton(ButtonType.OK)).fire();
            return null;
          });
      await(() -> ready() && stock() == available && !button("issue").isDisabled());
      if (folder != null)
        fx(
            () -> {
              snapshot(Path.of(folder, "returned.png"));
              return null;
            });
      fx(
          () -> {
            stage().setWidth(710);
            stage().setHeight(810);
            return null;
          });
      await(() -> ready() && stage().getScene().getWidth() < 920);
      if (folder != null)
        fx(
            () -> {
              snapshot(Path.of(folder, "narrow.png"));
              return null;
            });
      System.out.println("PASS: каталог, поиск, выдача, остаток, возврат, узкое окно");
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
    return ((ListView<?>) stage().getScene().lookup("#" + id)).getItems().size();
  }

  private static boolean ready() {
    var status = (Label) stage().getScene().lookup("#status");
    return status != null
        && status.getText().contains("На связи")
        && !button("search").isDisabled();
  }

  private static int stock() {
    return Integer.parseInt(((Label) stage().getScene().lookup("#available")).getText());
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
    throw new AssertionError("Не достигнуто ожидаемое состояние JavaFX");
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
