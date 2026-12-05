package ru.library.desktop;

import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.stage.Popup;
import javafx.stage.PopupWindow;
import javafx.stage.Screen;

/** Pointer-tracking hint on the window overlay, or a popup for an already open search popup. */
final class CursorHint {
  private static final double OFFSET = 16;
  private static CursorHint active;
  private final Popup popup = new Popup();
  private final Region content;
  private Pane layer;

  CursorHint(Region content) {
    this.content = content;
    content.setMouseTransparent(true);
    popup.setAutoFix(false);
    popup.setAutoHide(false);
    popup.setHideOnEscape(true);
    popup.setOnHidden(
        e -> {
          if (active == this) active = null;
        });
    popup.setAnchorLocation(PopupWindow.AnchorLocation.CONTENT_TOP_LEFT);
  }

  void show(Node owner, double x, double y) {
    if (owner.getScene() == null
        || owner.getScene().getWindow() == null
        || !owner.getScene().getWindow().isShowing()) return;
    if (active != null && active != this) active.hide();
    active = this;
    if (owner.getScene().getRoot() instanceof WorkspaceShell shell) {
      if (layer != shell) {
        popup.hide();
        popup.getContent().clear();
        layer = shell;
        content.setManaged(false);
        layer.getChildren().add(content);
        content.applyCss();
        content.autosize();
        content.layout();
      }
      var point = shell.screenToLocal(x, y);
      if (point == null) return;
      double width = content.getWidth(), height = content.getHeight();
      content.relocate(
          point.getX() + OFFSET + width <= shell.getWidth()
              ? point.getX() + OFFSET
              : point.getX() - OFFSET - width,
          point.getY() + OFFSET + height <= shell.getHeight()
              ? point.getY() + OFFSET
              : point.getY() - OFFSET - height);
      return;
    }
    if (!popup.isShowing()) {
      content.setManaged(true);
      popup.getContent().setAll(content);
      popup.getScene().getStylesheets().setAll(owner.getScene().getStylesheets());
      popup.show(owner, x + OFFSET, y + OFFSET);
      content.applyCss();
      content.autosize();
      content.layout();
    }
    double width = content.getWidth(), height = content.getHeight();
    var screens = Screen.getScreensForRectangle(new Rectangle2D(x, y, 1, 1));
    var bounds = (screens.isEmpty() ? Screen.getPrimary() : screens.getFirst()).getVisualBounds();
    // Only the physical screen edge may change the side. Never clamp to a chart/card.
    popup.setAnchorX(x + OFFSET + width <= bounds.getMaxX() ? x + OFFSET : x - OFFSET - width);
    popup.setAnchorY(y + OFFSET + height <= bounds.getMaxY() ? y + OFFSET : y - OFFSET - height);
  }

  void hide() {
    if (layer != null) {
      layer.getChildren().remove(content);
      layer = null;
    }
    popup.hide();
    if (active == this) active = null;
  }

  static boolean hideActive() {
    if (active == null) return false;
    active.hide();
    return true;
  }

  boolean showing() {
    return layer != null || popup.isShowing();
  }

  static void install(Node owner, String message) {
    var label = new Label(message);
    label.setWrapText(true);
    label.setMaxWidth(340);
    label.getStyleClass().add("cursor-hint");
    var hint = new CursorHint(label);
    owner.addEventHandler(
        javafx.scene.input.MouseEvent.MOUSE_ENTERED,
        e -> hint.show(owner, e.getScreenX(), e.getScreenY()));
    owner.addEventHandler(
        javafx.scene.input.MouseEvent.MOUSE_MOVED,
        e -> hint.show(owner, e.getScreenX(), e.getScreenY()));
    owner.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_EXITED, e -> hint.hide());
    owner
        .sceneProperty()
        .addListener(
            (o, a, b) -> {
              if (b == null) hint.hide();
            });
  }
}
