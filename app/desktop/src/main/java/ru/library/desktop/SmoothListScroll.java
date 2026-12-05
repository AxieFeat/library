package ru.library.desktop;

import javafx.animation.AnimationTimer;
import javafx.geometry.Orientation;
import javafx.scene.control.Control;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.skin.VirtualFlow;
import javafx.scene.input.ScrollEvent;

/** Pixel-based wheel scrolling with a short, interruptible easing tail. */
final class SmoothListScroll {
  private final Control list;
  private double remaining;
  private long lastFrame;
  private final AnimationTimer animation =
      new AnimationTimer() {
        @Override
        public void handle(long now) {
          var flow = flow();
          if (flow == null || Math.abs(remaining) < .5 || list.getScene() == null) {
            SmoothListScroll.this.stop();
            return;
          }
          double elapsed = lastFrame == 0 ? 16.7 : Math.min(50, (now - lastFrame) / 1_000_000.0);
          lastFrame = now;
          double delta = remaining * (1 - Math.exp(-elapsed / 45));
          remaining -= delta;
          double applied = flow.scrollPixels(delta);
          if (Math.abs(applied) < .01) SmoothListScroll.this.stop();
        }
      };

  SmoothListScroll(Control list) {
    this.list = list;
    list.sceneProperty()
        .addListener(
            (o, a, b) -> {
              if (b == null) stop();
            });
    list.addEventFilter(
        ScrollEvent.SCROLL,
        event -> {
          if (event.getDeltaY() == 0 || flow() == null || !hasVerticalScrollbar()) return;
          CursorHint.hideActive();
          if (event.isDirect() || event.isInertia()) {
            stop();
            flow().scrollPixels(-event.getDeltaY());
          } else {
            remaining += -event.getDeltaY();
            animation.start();
          }
          event.consume();
        });
  }

  private VirtualFlow<?> flow() {
    return list.lookup(".virtual-flow") instanceof VirtualFlow<?> flow ? flow : null;
  }

  private boolean hasVerticalScrollbar() {
    return list.lookupAll(".scroll-bar").stream()
        .anyMatch(
            node ->
                node instanceof ScrollBar bar
                    && bar.getOrientation() == Orientation.VERTICAL
                    && bar.isVisible()
                    && bar.getOpacity() > 0);
  }

  void stop() {
    animation.stop();
    remaining = 0;
    lastFrame = 0;
  }
}
