package ru.library.desktop;

import javafx.animation.AnimationTimer;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.ScrollEvent;

/** Pixel wheel easing for the page; nested scrollable tables keep ownership of their wheel. */
final class SmoothPageScroll {
  private final ScrollPane pane;
  private double remaining;
  private long lastFrame;
  private final AnimationTimer timer =
      new AnimationTimer() {
        @Override
        public void handle(long now) {
          if (Math.abs(remaining) < .5 || pane.getScene() == null) {
            stop();
            return;
          }
          double elapsed = lastFrame == 0 ? 16.7 : Math.min(50, (now - lastFrame) / 1_000_000.0);
          lastFrame = now;
          double delta = remaining * (1 - Math.exp(-elapsed / 45));
          remaining -= delta;
          if (!move(delta)) stop();
        }
      };

  SmoothPageScroll(ScrollPane pane) {
    this.pane = pane;
    pane.addEventFilter(
        ScrollEvent.SCROLL,
        event -> {
          if (event.getDeltaY() == 0 || distance() <= 0) return;
          CursorHint.hideActive();
          if (event.getTarget() instanceof Node node) {
            for (var test = node; test != null && test != pane; test = test.getParent()) {
              if ((test instanceof TableView<?> || test instanceof ListView<?>)
                  && test.lookupAll(".scroll-bar").stream()
                      .anyMatch(
                          n ->
                              n instanceof ScrollBar b
                                  && b.getOrientation() == Orientation.VERTICAL
                                  && b.isVisible()
                                  && b.getOpacity() > 0
                                  && (event.getDeltaY() < 0
                                      ? b.getValue() < b.getMax() - .0001
                                      : b.getValue() > b.getMin() + .0001))) return;
            }
          }
          if (event.isDirect() || event.isInertia()) {
            stop();
            move(-event.getDeltaY());
          } else {
            remaining += -event.getDeltaY();
            timer.start();
          }
          event.consume();
        });
    pane.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, event -> stop());
  }

  private double distance() {
    return pane.getContent() == null
        ? 0
        : pane.getContent().getLayoutBounds().getHeight() - pane.getViewportBounds().getHeight();
  }

  private boolean move(double pixels) {
    double length = distance();
    if (length <= 0) return false;
    double old = pane.getVvalue();
    pane.setVvalue(
        Math.clamp(
            old + pixels / length * (pane.getVmax() - pane.getVmin()),
            pane.getVmin(),
            pane.getVmax()));
    return Math.abs(old - pane.getVvalue()) > .000001;
  }

  void stop() {
    timer.stop();
    remaining = 0;
    lastFrame = 0;
  }
}
